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

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.StringReader;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.xml.XMLConstants;
import javax.xml.transform.Source;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;

import com.sun.net.httpserver.HttpServer;

import org.eclipse.persistence.platform.xml.XMLParser;
import org.eclipse.persistence.platform.xml.XMLPlatformException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXParseException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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

    @Test
    void localSchemaWithoutADocumentLocationParses(@TempDir Path dir) throws Exception {
        Path schema = Files.writeString(dir.resolve("root.xsd"), elementSchema("a"));
        XDKParser parser = new XDKParser();
        parser.setXMLSchema(schema.toUri().toURL());
        parser.setValidationMode(XMLParser.SCHEMA_VALIDATION);
        ParseResult result = parse(parser, "<a>ok</a>");
        assertAccepted(result, "ok");
    }

    @Test
    void sameDirectoryIncludeParses(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("extra.xsd"), typeSchema("extraType"));
        Path schema = Files.writeString(dir.resolve("root.xsd"),
                includeSchema("extra.xsd", "a", "extraType"));
        XDKParser parser = new XDKParser();
        parser.setXMLSchema(schema.toUri().toURL());
        parser.setValidationMode(XMLParser.SCHEMA_VALIDATION);
        ParseResult result = parse(parser, "<a>ok</a>");
        assertAccepted(result, "ok");
    }

    @Test
    void parentSchemaIncludeIsRejected(@TempDir Path dir) throws Exception {
        Path nested = Files.createDirectory(dir.resolve("nested"));
        Files.writeString(dir.resolve("outside.xsd"), typeSchema("extraType"));
        Path schema = Files.writeString(nested.resolve("root.xsd"),
                includeSchema("../outside.xsd", "a", "extraType"));
        XDKParser parser = new XDKParser();
        parser.setXMLSchema(schema.toUri().toURL());
        parser.setValidationMode(XMLParser.SCHEMA_VALIDATION);
        assertRejected(parse(parser, "<a>ok</a>"));
    }

    @Test
    void httpSchemaIncludeIsNotFetched(@TempDir Path dir) throws Exception {
        try (LocalHttp http = new LocalHttp(typeSchema("extraType"))) {
            Path schema = Files.writeString(dir.resolve("root.xsd"),
                    includeSchema(http.url("/extra.xsd"), "a", "extraType"));
            XDKParser parser = new XDKParser();
            parser.setXMLSchema(schema.toUri().toURL());
            parser.setValidationMode(XMLParser.SCHEMA_VALIDATION);
            assertRejected(parse(parser, "<a>ok</a>"));
            assertEquals(0, http.requests.get());
        }
    }

    @Test
    void documentSchemaLocationIsNotFetched() throws Exception {
        try (LocalHttp http = new LocalHttp(elementSchema("a"))) {
            XDKParser parser = new XDKParser();
            parser.setValidationMode(XMLParser.SCHEMA_VALIDATION);
            String xml = "<a xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' "
                    + "xsi:noNamespaceSchemaLocation='" + http.url("/remote.xsd") + "'>ok</a>";
            assertRejected(parse(parser, xml));
            assertEquals(0, http.requests.get());
        }
    }

    @Test
    void unknownElementDoesNotFetchTheDocumentSchema(@TempDir Path dir) throws Exception {
        try (LocalHttp http = new LocalHttp(elementSchema("a"))) {
            Path schema = Files.writeString(dir.resolve("root.xsd"), elementSchema("b"));
            XDKParser parser = new XDKParser();
            parser.setXMLSchema(schema.toUri().toURL());
            parser.setValidationMode(XMLParser.SCHEMA_VALIDATION);
            String xml = "<a xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' "
                    + "xsi:noNamespaceSchemaLocation='" + http.url("/remote.xsd") + "'>ok</a>";
            assertRejected(parse(parser, xml));
            assertEquals(0, http.requests.get());
        }
    }

    @Test
    void knownElementIgnoresARemoteSchemaLocation(@TempDir Path dir) throws Exception {
        try (LocalHttp http = new LocalHttp(elementSchema("other"))) {
            Path schema = Files.writeString(dir.resolve("root.xsd"), elementSchema("a"));
            XDKParser parser = new XDKParser();
            parser.setXMLSchema(schema.toUri().toURL());
            parser.setValidationMode(XMLParser.SCHEMA_VALIDATION);
            String xml = "<a xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' "
                    + "xsi:noNamespaceSchemaLocation='" + http.url("/remote.xsd") + "'>ok</a>";
            assertAccepted(parse(parser, xml), "ok");
            assertEquals(0, http.requests.get());
        }
    }

    @Test
    void documentCannotChooseASiblingSchema(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("other.xsd"), elementSchema("a"));
        Path root = Files.writeString(dir.resolve("root.xsd"), elementSchema("b"));
        XDKParser parser = new XDKParser();
        parser.setXMLSchema(root.toUri().toURL());
        parser.setValidationMode(XMLParser.SCHEMA_VALIDATION);
        String xml = "<a xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' xsi:noNamespaceSchemaLocation='"
                + dir.resolve("other.xsd").toUri() + "'>ok</a>";
        assertRejected(parse(parser, xml));
        assertAccepted(parse(parser, "<b>ok</b>"), "ok");
    }

    @Test
    void schemaMayIncludeANestedRelative(@TempDir Path dir) throws Exception {
        Path nested = Files.createDirectory(dir.resolve("nested"));
        Files.writeString(nested.resolve("other.xsd"), elementSchema("a"));
        Path root = Files.writeString(dir.resolve("root.xsd"),
                "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'><xs:include schemaLocation='nested/other.xsd'/></xs:schema>");
        XDKParser parser = new XDKParser();
        parser.setXMLSchema(root.toUri().toURL());
        parser.setValidationMode(XMLParser.SCHEMA_VALIDATION);
        assertAccepted(parse(parser, "<a>ok</a>"), "ok");
    }

    @Test
    void schemaMayIncludeSiblingByAbsoluteFileUri(@TempDir Path dir) throws Exception {
        Path sibling = Files.writeString(dir.resolve("other.xsd"), elementSchema("a"));
        Path root = Files.writeString(dir.resolve("root.xsd"),
                "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'><xs:include schemaLocation='"
                        + sibling.toUri() + "'/></xs:schema>");
        XDKParser parser = new XDKParser();
        parser.setXMLSchema(root.toUri().toURL());
        parser.setValidationMode(XMLParser.SCHEMA_VALIDATION);
        assertAccepted(parse(parser, "<a>ok</a>"), "ok");
    }

    @Test
    void catalogRedirectsIncludeToLocalFile(@TempDir Path dir) throws Exception {
        try (LocalHttp http = new LocalHttp(elementSchema("remote"))) {
            Path sibling = Files.writeString(dir.resolve("other.xsd"), elementSchema("a"));
            String remote = http.url("/other.xsd");
            Path root = Files.writeString(dir.resolve("root.xsd"),
                    "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'><xs:include schemaLocation='"
                            + remote + "'/></xs:schema>");
            XDKParser parser = new XDKParser();
            parser.setEntityResolver((publicId, systemId) -> remote.equals(systemId)
                    ? new InputSource(sibling.toUri().toString()) : null);
            parser.setXMLSchema(root.toUri().toURL());
            parser.setValidationMode(XMLParser.SCHEMA_VALIDATION);
            assertAccepted(parse(parser, "<a>ok</a>"), "ok");
            assertEquals(0, http.requests.get());
        }
    }

    @Test
    void catalogRedirectsDocumentHintWithoutContactingOriginalUrl(@TempDir Path dir) throws Exception {
        try (LocalHttp http = new LocalHttp(elementSchema("remote"))) {
            Path outside = Files.writeString(dir.resolve("outside.xsd"), elementSchema("a"));
            String remote = http.url("/other.xsd");
            XDKParser parser = new XDKParser();
            parser.setEntityResolver((publicId, systemId) -> remote.equals(systemId)
                    ? new InputSource(outside.toUri().toString()) : null);
            parser.setValidationMode(XMLParser.SCHEMA_VALIDATION);
            String xml = "<a xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' xsi:noNamespaceSchemaLocation='"
                    + remote + "'>ok</a>";
            parse(parser, xml);
            assertEquals(0, http.requests.get());
        }
    }

    @Test
    void inputSourceSchemaKeepsRelativeInclude(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("other.xsd"), elementSchema("a"));
        Path root = Files.writeString(dir.resolve("root.xsd"),
                "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'><xs:include schemaLocation='other.xsd'/></xs:schema>");
        XDKParser parser = new XDKParser();
        parser.setXMLSchemas(new Object[] { new InputSource(root.toUri().toString()) });
        parser.setValidationMode(XMLParser.SCHEMA_VALIDATION);
        assertAccepted(parse(parser, "<a>ok</a>"), "ok");
    }

    @Test
    void schemaObjectDoesNotFetchADocumentLocation(@TempDir Path dir) throws Exception {
        try (LocalHttp http = new LocalHttp(elementSchema("a"))) {
            Path schemaFile = Files.writeString(dir.resolve("root.xsd"), elementSchema("b"));
            Schema schema = SchemaFactory.newDefaultInstance().newSchema(schemaFile.toFile());
            XDKParser parser = new XDKParser();
            parser.setXMLSchema(schema);
            assertAccepted(parse(parser, "<b>ok</b>"), "ok");
            String xml = "<missing xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' "
                    + "xsi:noNamespaceSchemaLocation='" + http.url("/remote.xsd") + "'>ok</missing>";
            assertRejected(parse(parser, xml));
            assertEquals(0, http.requests.get());
        }
    }

    @Test
    void dynamicSchemaDoesNotFetchDocumentHints() throws Exception {
        try (LocalHttp http = new LocalHttp(elementSchema("a"))) {
            Schema schema = SchemaFactory.newDefaultInstance().newSchema();
            String xml = "<a xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' xsi:noNamespaceSchemaLocation='"
                    + http.url("/remote.xsd") + "'>ok</a>";
            XDKParser streamParser = new XDKParser();
            streamParser.setXMLSchema(schema);
            assertRejected(parseSource(streamParser, new StreamSource(new StringReader(xml))));
            XDKParser saxParser = new XDKParser();
            saxParser.setXMLSchema(schema);
            assertRejected(parseSource(saxParser, new SAXSource(new InputSource(new StringReader(xml)))));
            assertEquals(0, http.requests.get());
        }
    }

    @Test
    void dynamicSchemaRejectsUndeclaredElementOnReader() throws Exception {
        assertValidationMessage(parseReader(parserWithSecureDynamicSchema(), new StringReader("<undeclared/>")));
    }

    @Test
    void dynamicSchemaRejectsUndeclaredElementOnInputStream() throws Exception {
        byte[] bytes = "<undeclared/>".getBytes(StandardCharsets.UTF_8);
        assertValidationMessage(parseStream(parserWithSecureDynamicSchema(), new ByteArrayInputStream(bytes)));
    }

    @Test
    void dynamicSchemaRejectsUndeclaredElementOnInputSource() throws Exception {
        assertValidationMessage(parse(parserWithSecureDynamicSchema(), "<undeclared/>"));
    }

    @Test
    void dynamicSchemaFromXdkPlatformRejectsUndeclaredElement() throws Exception {
        SchemaFactory factory = SchemaFactory.newDefaultInstance();
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        XMLParser parser = new XDKPlatform().newXMLParser();
        parser.setXMLSchema(factory.newSchema());
        assertNotNull(parser.getXMLSchema());
        assertValidationMessage(parse((XDKParser) parser, "<undeclared/>"));
    }

    @Test
    void clearingSchemaStopsValidation() throws Exception {
        XDKParser parser = parserWithSecureDynamicSchema();
        assertRejected(parse(parser, "<undeclared/>"));
        parser.setXMLSchema((Schema) null);
        assertNull(parser.getXMLSchema());
        assertAccepted(parse(parser, "<undeclared/>"), "");
    }

    @Test
    void compiledSchemaStillValidates(@TempDir Path dir) throws Exception {
        Path schemaFile = Files.writeString(dir.resolve("root.xsd"), elementSchema("a"));
        Schema schema = SchemaFactory.newDefaultInstance().newSchema(schemaFile.toFile());
        XDKParser parser = new XDKParser();
        parser.setXMLSchema(schema);
        assertAccepted(parse(parser, "<a>ok</a>"), "ok");
        assertRejected(parse(parser, "<undeclared/>"));
    }

    private static String elementSchema(String name) {
        return "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'>"
                + "<xs:element name='" + name + "' type='xs:string'/>"
                + "</xs:schema>";
    }

    private static String typeSchema(String name) {
        return "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'>"
                + "<xs:simpleType name='" + name + "'><xs:restriction base='xs:string'/></xs:simpleType>"
                + "</xs:schema>";
    }

    private static String includeSchema(String location, String element, String type) {
        return "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'>"
                + "<xs:include schemaLocation='" + location + "'/>"
                + "<xs:element name='" + element + "' type='" + type + "'/>"
                + "</xs:schema>";
    }

    private static XDKParser parserWithSecureDynamicSchema() throws Exception {
        SchemaFactory factory = SchemaFactory.newDefaultInstance();
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        XDKParser parser = new XDKParser();
        parser.setXMLSchema(factory.newSchema());
        assertNotNull(parser.getXMLSchema());
        return parser;
    }

    private static ParseResult parse(XDKParser parser, String xml) {
        return collect(parser, () -> parser.parse(new InputSource(new StringReader(xml))));
    }

    private static ParseResult parseReader(XDKParser parser, Reader reader) {
        return collect(parser, () -> parser.parse(reader));
    }

    private static ParseResult parseStream(XDKParser parser, InputStream stream) {
        return collect(parser, () -> parser.parse(stream));
    }

    private static ParseResult parseSource(XDKParser parser, Source source) {
        return collect(parser, () -> parser.parse(source));
    }

    private static ParseResult collect(XDKParser parser, ParseAction action) {
        ParseResult result = new ParseResult();
        parser.setErrorHandler(new ErrorHandler() {
            @Override
            public void warning(SAXParseException exception) {
            }

            @Override
            public void error(SAXParseException exception) {
                result.errors.add(exception);
            }

            @Override
            public void fatalError(SAXParseException exception) {
                result.errors.add(exception);
            }
        });
        try {
            result.document = action.run();
        } catch (XMLPlatformException exception) {
            result.thrown = exception;
        }
        return result;
    }

    @FunctionalInterface
    private interface ParseAction {
        Document run();
    }

    private static void assertAccepted(ParseResult result, String text) {
        assertTrue(result.thrown == null, result.thrown == null ? "" : textOf(result.thrown));
        assertTrue(result.errors.isEmpty(), result.errors.toString());
        assertEquals(text, result.document.getDocumentElement().getTextContent());
    }

    private static void assertRejected(ParseResult result) {
        assertTrue(result.thrown != null || !result.errors.isEmpty());
    }

    private static void assertValidationMessage(ParseResult result) {
        assertRejected(result);
        String text = textOf(result.thrown);
        for (SAXParseException error : result.errors) {
            if (error.getMessage() != null) {
                text = text + '\n' + error.getMessage();
            }
        }
        assertTrue(text.contains("cvc-elt.1") || text.contains("Cannot find the declaration"),
                text);
    }

    private static final class ParseResult {
        private final List<SAXParseException> errors = new ArrayList<>();
        private Document document;
        private XMLPlatformException thrown;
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
