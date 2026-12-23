/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

// Contributors:
//     EclipseLink contributors - initial API and implementation
package org.eclipse.persistence.platform.xml.xdk;

import java.io.OutputStream;
import java.io.StringReader;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import javax.xml.transform.stream.StreamSource;

import com.sun.net.httpserver.HttpServer;

import org.eclipse.persistence.platform.xml.XMLPlatformException;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class XDKParserSecureProcessingTest {
    private static final String ENTITY_SECRET = "SECRET-VALUE";
    private static final String DTD_SECRET = "SECRET-DTD";
    private static final String ORACLE_DOCUMENT = "oracle.xml.parser.v2.XMLDocument";

    @Test
    void namespacedDocumentIsAnOracleDocument() throws Exception {
        Document document = new XDKParser().parse(new InputSource(new StringReader(
                "<a xmlns:p='urn:p'><p:b>ok</p:b></a>")));
        Element child = (Element) document.getDocumentElement().getFirstChild();
        assertEquals(ORACLE_DOCUMENT, document.getClass().getName());
        assertEquals("b", child.getLocalName());
        assertEquals("urn:p", child.getNamespaceURI());
        assertEquals("ok", document.getDocumentElement().getTextContent());
    }

    @Test
    void twoInternalEntitiesStillParse() throws Exception {
        Document document = new XDKParser().parse(new InputSource(new StringReader(
                "<!DOCTYPE a [<!ENTITY x 'one'><!ENTITY y 'two'>]><a>&x;&y;</a>")));
        assertEquals("onetwo", document.getDocumentElement().getTextContent());
    }

    @Test
    void threeNestedInternalEntitiesParse() throws Exception {
        Document document = new XDKParser().parse(new InputSource(new StringReader(
                "<!DOCTYPE a [<!ENTITY e0 'ok'><!ENTITY e1 '&e0;'><!ENTITY e2 '&e1;'>]><a>&e2;</a>")));
        assertEquals("ok", document.getDocumentElement().getTextContent());
    }

    @Test
    void entityExpansionPastTheSecureDepthFails() {
        StringBuilder xml = new StringBuilder("<!DOCTYPE a [<!ENTITY e0 'ok'>");
        for (int i = 1; i <= 20; i++) {
            xml.append("<!ENTITY e").append(i).append(" '&e").append(i - 1).append(";'>");
        }
        xml.append("]><a>&e20;</a>");
        XMLPlatformException thrown = assertThrows(XMLPlatformException.class,
                () -> new XDKParser().parse(new InputSource(new StringReader(xml.toString()))));
        assertTrue(textOf(thrown).contains("Entity expansion depth limit reached"));
    }

    @Test
    void externalEntityIsNotFetched() throws Exception {
        try (LocalHttp http = new LocalHttp(ENTITY_SECRET)) {
            String xml = "<!DOCTYPE a [<!ENTITY x SYSTEM \"" + http.url("/entity.txt") + "\">]><a>&x;</a>";
            XMLPlatformException thrown = assertThrows(XMLPlatformException.class,
                    () -> new XDKParser().parse(new InputSource(new StringReader(xml))));
            assertEquals(0, http.requests.get());
            assertFalse(textOf(thrown).contains(ENTITY_SECRET));
            assertFalse(hasCause(thrown, NullPointerException.class));
        }
    }

    @Test
    void externalDtdIsNotFetched() throws Exception {
        try (LocalHttp http = new LocalHttp(DTD_SECRET)) {
            String xml = "<!DOCTYPE a SYSTEM \"" + http.url("/ext.dtd") + "\"><a/>";
            XMLPlatformException thrown = assertThrows(XMLPlatformException.class,
                    () -> new XDKParser().parse(new InputSource(new StringReader(xml))));
            assertEquals(0, http.requests.get());
            assertFalse(textOf(thrown).contains(DTD_SECRET));
        }
    }

    @Test
    void nullResolverDoesNotFetchAndDoesNotThrowNullPointer() throws Exception {
        try (LocalHttp http = new LocalHttp(ENTITY_SECRET)) {
            XDKParser parser = new XDKParser();
            parser.setEntityResolver(null);
            String xml = "<!DOCTYPE a [<!ENTITY x SYSTEM \"" + http.url("/entity.txt") + "\">]><a>&x;</a>";
            XMLPlatformException thrown = assertThrows(XMLPlatformException.class,
                    () -> parser.parse(new InputSource(new StringReader(xml))));
            assertEquals(0, http.requests.get());
            assertFalse(hasCause(thrown, NullPointerException.class));
        }
    }

    @Test
    void inMemoryCatalogSuppliesTheDeclaredEntity() throws Exception {
        XDKParser parser = new XDKParser();
        parser.setEntityResolver((publicId, systemId) -> {
            if (!"urn:local:catalog".equals(systemId)) {
                return null;
            }
            return new InputSource(new StringReader("<!ENTITY x 'local'>"));
        });
        Document document = parser.parse(new InputSource(new StringReader(
                "<!DOCTYPE a SYSTEM 'urn:local:catalog'><a>&x;</a>")));
        assertEquals("local", document.getDocumentElement().getTextContent());
    }

    @Test
    void externalEntityInsideAnInMemoryDtdIsNotFetched() throws Exception {
        try (LocalHttp http = new LocalHttp(ENTITY_SECRET)) {
            XDKParser parser = new XDKParser();
            parser.setEntityResolver((publicId, systemId) -> {
                if ("urn:local:catalog".equals(systemId)) {
                    String dtd = "<!ENTITY x 'local'><!ENTITY secret SYSTEM \"" + http.url("/secret.txt") + "\">";
                    return new InputSource(new StringReader(dtd));
                }
                return null;
            });
            String xml = "<!DOCTYPE a SYSTEM 'urn:local:catalog'><a>&secret;</a>";
            XMLPlatformException thrown = assertThrows(XMLPlatformException.class,
                    () -> parser.parse(new InputSource(new StringReader(xml))));
            assertEquals(0, http.requests.get());
            assertFalse(textOf(thrown).contains(ENTITY_SECRET));
        }
    }

    @Test
    void streamSourceExternalEntityIsNotFetched() throws Exception {
        try (LocalHttp http = new LocalHttp(ENTITY_SECRET)) {
            String xml = "<!DOCTYPE a [<!ENTITY x SYSTEM \"" + http.url("/entity.txt") + "\">]><a>&x;</a>";
            StreamSource source = new StreamSource(new StringReader(xml));
            XMLPlatformException thrown = assertThrows(XMLPlatformException.class,
                    () -> new XDKParser().parse(source));
            assertEquals(0, http.requests.get());
            assertFalse(textOf(thrown).contains(ENTITY_SECRET));
        }
    }

    private static String textOf(Throwable thrown) {
        StringBuilder text = new StringBuilder();
        while (thrown != null) {
            if (thrown.getMessage() != null) {
                text.append(thrown.getMessage()).append('\n');
            }
            thrown = thrown.getCause();
        }
        return text.toString();
    }

    private static boolean hasCause(Throwable thrown, Class<? extends Throwable> type) {
        while (thrown != null) {
            if (type.isInstance(thrown)) {
                return true;
            }
            thrown = thrown.getCause();
        }
        return false;
    }

    private static final class LocalHttp implements AutoCloseable {
        private final HttpServer server;
        private final AtomicInteger requests = new AtomicInteger();

        private LocalHttp(String body) throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                requests.incrementAndGet();
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            });
            server.start();
        }

        private String url(String path) {
            return "http://127.0.0.1:" + server.getAddress().getPort() + path;
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
