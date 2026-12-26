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
//     Sebastien Tardif - schema imports stay inside the base; external DTDs do not
package org.eclipse.persistence.testing.sdo.helper;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import javax.xml.stream.XMLInputFactory;
import javax.xml.transform.Source;
import javax.xml.transform.stax.StAXSource;
import javax.xml.transform.stream.StreamSource;

import com.sun.net.httpserver.HttpServer;
import org.eclipse.persistence.sdo.helper.DefaultSchemaResolver;
import org.eclipse.persistence.sdo.helper.SDOHelperContext;
import org.eclipse.persistence.sdo.helper.SDOXSDHelper;
import org.eclipse.persistence.sdo.helper.SchemaResolver;
import org.junit.Test;
import org.xml.sax.InputSource;
import org.xml.sax.ext.EntityResolver2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * The schema base confines imports and includes. It does not authorize an external
 * DTD or entity when {@code javax.xml.accessExternalDTD} denies them.
 */
public class DefaultSchemaResolverExternalEntityTestSuite {
    private static final String ACCESS_EXTERNAL_DTD = "javax.xml.accessExternalDTD";

    @Test
    public void externalDtdInsideSchemaBaseIsRejected() throws Exception {
        withServer(server -> withDtdDenied(() -> {
            String schema = dtdDocument(server.url("/schemas/app/app.dtd"));
            assertThrows(RuntimeException.class, () -> defineReader(schema, server.base()));
            assertEquals(0, server.requests.get());
        }));
    }

    @Test
    public void externalEntityInsideSchemaBaseIsRejected() throws Exception {
        withServer(server -> withDtdDenied(() -> {
            String schema = entityDocument(server.url("/schemas/app/secret.ent"));
            assertThrows(RuntimeException.class, () -> defineReader(schema, server.base()));
            assertEquals(0, server.requests.get());
        }));
    }

    @Test
    public void parameterEntityInsideSchemaBaseIsRejected() throws Exception {
        withServer(server -> withDtdDenied(() -> {
            String schema = parameterEntityDocument(server.url("/schemas/app/extra.ent"));
            assertThrows(RuntimeException.class, () -> defineReader(schema, server.base()));
            assertEquals(0, server.requests.get());
        }));
    }

    @Test
    public void externalDtdFromInputStreamIsRejected() throws Exception {
        withServer(server -> withDtdDenied(() -> {
            byte[] schema = dtdDocument(server.url("/schemas/app/app.dtd")).getBytes(StandardCharsets.UTF_8);
            SDOHelperContext context = newContext();
            SDOXSDHelper helper = (SDOXSDHelper) context.getXSDHelper();
            assertThrows(RuntimeException.class, () -> helper.define(new ByteArrayInputStream(schema), server.base()));
            assertEquals(0, server.requests.get());
        }));
    }

    @Test
    public void externalDtdOnExplicitDefaultResolverIsRejected() throws Exception {
        withServer(server -> withDtdDenied(() -> {
            DefaultSchemaResolver resolver = new DefaultSchemaResolver();
            resolver.setBaseSchemaLocation(server.base());
            String schema = dtdDocument(server.url("/schemas/app/app.dtd"));
            SDOXSDHelper helper = (SDOXSDHelper) newContext().getXSDHelper();
            StreamSource source = new StreamSource(new StringReader(schema));
            assertThrows(RuntimeException.class, () -> helper.define(source, resolver));
            assertEquals(0, server.requests.get());
        }));
    }

    @Test
    public void externalDtdOutsideSchemaBaseIsRejected() throws Exception {
        withServer(server -> withDtdDenied(() -> {
            String schema = dtdDocument(server.url("/outside/secret.dtd"));
            assertThrows(RuntimeException.class, () -> defineReader(schema, server.base()));
            assertEquals(0, server.requests.get());
        }));
    }

    @Test
    public void fileDtdInsideSchemaDirectoryIsRejected() throws Exception {
        Path dir = Files.createTempDirectory("el-schema-dtd");
        try {
            Path app = Files.createDirectories(dir.resolve("app"));
            Path dtd = Files.writeString(app.resolve("app.dtd"), "<!-- external -->");
            String base = app.resolve("main.xsd").toUri().toASCIIString();
            String schema = dtdDocument(dtd.toUri().toASCIIString());
            withDtdDenied(() -> {
                assertThrows(RuntimeException.class, () -> defineReader(schema, base));
            });
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    public void subclassWithoutItsOwnResolverDoesNotLoadExternalDtd() throws Exception {
        withServer(server -> withDtdDenied(() -> {
            DefaultSchemaResolver resolver = new DefaultSchemaResolver() {
            };
            resolver.setBaseSchemaLocation(server.base());
            String schema = dtdDocument(server.url("/schemas/app/app.dtd"));
            SDOXSDHelper helper = (SDOXSDHelper) newContext().getXSDHelper();
            StreamSource source = new StreamSource(new StringReader(schema));
            assertThrows(RuntimeException.class, () -> helper.define(source, resolver));
            assertEquals(0, server.requests.get());
        }));
    }

    @Test
    public void delegatedDtdUsesParserPolicy() throws Exception {
        assertDelegatedReferenceDenied(server -> dtdDocument(server.url("/schemas/app/app.dtd")), false);
    }

    @Test
    public void delegatedInputStreamDtdUsesParserPolicy() throws Exception {
        assertDelegatedReferenceDenied(server -> dtdDocument(server.url("/schemas/app/app.dtd")), true);
    }

    @Test
    public void delegatedGeneralEntityUsesParserPolicy() throws Exception {
        assertDelegatedReferenceDenied(server -> entityDocument(server.url("/schemas/app/text.ent")), false);
    }

    @Test
    public void delegatedParameterEntityUsesParserPolicy() throws Exception {
        assertDelegatedReferenceDenied(server -> parameterEntityDocument(server.url("/schemas/app/parameters.dtd")), false);
    }

    @Test
    public void staxStreamReaderUsesItsSystemIdAsTheBase() throws Exception {
        assertStaxSourceUsesTheReader(false);
    }

    @Test
    public void staxEventReaderUsesItsSystemIdAsTheBase() throws Exception {
        assertStaxSourceUsesTheReader(true);
    }

    @Test
    public void includedSchemaKeepsItsSystemIdForARelativeDtd() throws Exception {
        withServer(server -> {
            DefaultSchemaResolver delegate = new DefaultSchemaResolver();
            delegate.setBaseSchemaLocation(server.base());
            List<String> seen = new ArrayList<>();
            SchemaResolver resolver = new SchemaResolver() {
                @Override
                public Source resolveSchema(Source sourceXSD, String namespace, String schemaLocation) {
                    return delegate.resolveSchema(sourceXSD, namespace, schemaLocation);
                }

                @Override
                public InputSource resolveEntity(String publicId, String systemId) {
                    seen.add(systemId);
                    if (systemId != null && systemId.endsWith("/schemas/app/types.dtd")) {
                        return new InputSource(new StringReader("<!-- catalog -->"));
                    }
                    return null;
                }
            };
            String schema = """
                    <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:app">
                      <xs:include schemaLocation="included-dtd.xsd"/>
                    </xs:schema>
                    """;
            SDOHelperContext context = newContext();
            ((SDOXSDHelper) context.getXSDHelper()).define(
                    new StreamSource(new StringReader(schema), server.base()), resolver);
            assertNotNull(context.getTypeHelper().getType("urn:app", "IncludedOrder"));
            assertTrue(seen.contains(server.url("/schemas/app/types.dtd")));
            for (String id : seen) {
                assertFalse("types.dtd".equals(id));
                assertFalse(id != null && id.startsWith("file:"));
            }
        });
    }

    private static void assertDelegatedReferenceDenied(Function<Loopback, String> document, boolean stream) throws Exception {
        withServer(server -> withDtdDenied(() -> {
            assertSubclassDelegationDenied(server, document, stream);
            assertSeparateDelegateDenied(server, document, stream);
        }));
    }

    private static void assertSubclassDelegationDenied(Loopback server, Function<Loopback, String> document,
                                                       boolean stream) {
        int before = server.requests.get();
        AtomicInteger calls = new AtomicInteger();
        DefaultSchemaResolver resolver = new DefaultSchemaResolver() {
            @Override
            public InputSource resolveEntity(String publicId, String systemId) {
                if ("urn:known".equals(publicId)) {
                    return new InputSource(new StringReader("<!-- application DTD -->"));
                }
                calls.incrementAndGet();
                return super.resolveEntity(publicId, systemId);
            }
        };
        resolver.setBaseSchemaLocation(server.base());
        defineDenied(server, document, stream, resolver);
        assertTrue(calls.get() > 0);
        assertEquals(before, server.requests.get());
    }

    private static void assertSeparateDelegateDenied(Loopback server, Function<Loopback, String> document,
                                                     boolean stream) {
        int before = server.requests.get();
        AtomicInteger calls = new AtomicInteger();
        DefaultSchemaResolver delegate = new DefaultSchemaResolver();
        delegate.setBaseSchemaLocation(server.base());
        SchemaResolver resolver = new SchemaResolver() {
            @Override
            public Source resolveSchema(Source sourceXSD, String namespace, String schemaLocation) {
                return null;
            }

            @Override
            public InputSource resolveEntity(String publicId, String systemId) {
                calls.incrementAndGet();
                return delegate.resolveEntity(publicId, systemId);
            }
        };
        defineDenied(server, document, stream, resolver);
        assertTrue(calls.get() > 0);
        assertEquals(before, server.requests.get());
    }

    private static void defineDenied(Loopback server, Function<Loopback, String> document, boolean stream,
                                     SchemaResolver resolver) {
        String schema = document.apply(server);
        StreamSource source = stream
                ? new StreamSource(new ByteArrayInputStream(schema.getBytes(StandardCharsets.UTF_8)))
                : new StreamSource(new StringReader(schema));
        SDOXSDHelper helper = (SDOXSDHelper) newContext().getXSDHelper();
        assertThrows(RuntimeException.class, () -> helper.define(source, resolver));
    }

    private static void assertStaxSourceUsesTheReader(boolean events) throws Exception {
        withServer(server -> {
            String schema = """
                    <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:app">
                      <xs:include schemaLocation="included.xsd"/>
                    </xs:schema>
                    """;
            XMLInputFactory factory = XMLInputFactory.newFactory();
            Source source = events
                    ? new StAXSource(factory.createXMLEventReader(server.base(), new StringReader(schema)))
                    : new StAXSource(factory.createXMLStreamReader(server.base(), new StringReader(schema)));
            SDOHelperContext context = newContext();
            ((SDOXSDHelper) context.getXSDHelper()).define(source, new DefaultSchemaResolver());
            assertNotNull(context.getTypeHelper().getType("urn:app", "IncludedOrder"));
            assertEquals(List.of("/schemas/app/included.xsd"), server.paths);
        });
    }

    @Test
    public void schemaIncludeStillLoadsWhenExternalDtdAccessIsDisabled() throws Exception {
        withServer(server -> withDtdDenied(() -> {
            SDOHelperContext context = newContext();
            String schema = """
                    <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:app">
                      <xs:include schemaLocation="included.xsd"/>
                    </xs:schema>
                    """;
            ((SDOXSDHelper) context.getXSDHelper()).define(new StringReader(schema), server.base());
            assertNotNull(context.getTypeHelper().getType("urn:app", "IncludedOrder"));
            assertEquals(List.of("/schemas/app/included.xsd"), server.paths);
        }));
    }

    @Test
    public void schemaImportStillLoadsWhenExternalDtdAccessIsDisabled() throws Exception {
        withServer(server -> withDtdDenied(() -> {
            SDOHelperContext context = newContext();
            String schema = """
                    <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:root" xmlns:o="urn:other">
                      <xs:import namespace="urn:other" schemaLocation="other.xsd"/>
                      <xs:element name="Root" type="o:ImportedOrder"/>
                    </xs:schema>
                    """;
            ((SDOXSDHelper) context.getXSDHelper()).define(new StringReader(schema), server.base());
            assertNotNull(context.getTypeHelper().getType("urn:other", "ImportedOrder"));
            assertEquals(List.of("/schemas/app/other.xsd"), server.paths);
        }));
    }

    @Test
    public void repeatedIncludeIsOneRequest() throws Exception {
        withServer(server -> withDtdDenied(() -> {
            SDOHelperContext context = newContext();
            String schema = """
                    <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:app">
                      <xs:include schemaLocation="included.xsd"/>
                      <xs:include schemaLocation="included.xsd"/>
                    </xs:schema>
                    """;
            ((SDOXSDHelper) context.getXSDHelper()).define(new StringReader(schema), server.base());
            assertNotNull(context.getTypeHelper().getType("urn:app", "IncludedOrder"));
            assertEquals(1, server.requests.get());
            assertEquals("/schemas/app/included.xsd", server.paths.get(0));
        }));
    }

    @Test
    public void customResolverStillSuppliesAnExternalDtd() throws Exception {
        withDtdDenied(() -> {
            AtomicInteger calls = new AtomicInteger();
            SchemaResolver resolver = new SchemaResolver() {
                @Override
                public Source resolveSchema(Source sourceXSD, String namespace, String schemaLocation) {
                    return null;
                }

                @Override
                public InputSource resolveEntity(String publicId, String systemId) {
                    calls.incrementAndGet();
                    if (systemId != null && systemId.endsWith("app.dtd")) {
                        return new InputSource(new StringReader("<!ENTITY secret \"KeptName\">"));
                    }
                    return null;
                }
            };
            SDOHelperContext context = newContext();
            String schema = dtdDocument("app.dtd").replace("name=\"Order\"", "name=\"&secret;\"");
            ((SDOXSDHelper) context.getXSDHelper()).define(new StreamSource(new StringReader(schema)), resolver);
            assertTrue(calls.get() > 0);
            assertNotNull(((SDOXSDHelper) context.getXSDHelper()).getGlobalProperty("urn:app", "KeptName", true));
        });
    }

    @Test
    public void subclassThatResolvesEntitiesStillSuppliesAnExternalDtd() throws Exception {
        withServer(server -> withDtdDenied(() -> {
            AtomicInteger calls = new AtomicInteger();
            DefaultSchemaResolver resolver = new DefaultSchemaResolver() {
                @Override
                public InputSource resolveEntity(String publicId, String systemId) {
                    calls.incrementAndGet();
                    if (systemId != null && systemId.endsWith(".dtd")) {
                        return new InputSource(new StringReader("<!ENTITY secret \"KeptName\">"));
                    }
                    return null;
                }
            };
            resolver.setBaseSchemaLocation(server.base());
            SDOHelperContext context = newContext();
            String schema = dtdDocument(server.url("/schemas/app/app.dtd")).replace("name=\"Order\"", "name=\"&secret;\"");
            ((SDOXSDHelper) context.getXSDHelper()).define(new StreamSource(new StringReader(schema)), resolver);
            assertTrue(calls.get() > 0);
            assertEquals(0, server.requests.get());
            assertNotNull(((SDOXSDHelper) context.getXSDHelper()).getGlobalProperty("urn:app", "KeptName", true));
        }));
    }

    @Test
    public void entityResolver2SubclassStillSuppliesAnExternalDtd() throws Exception {
        withServer(server -> withDtdDenied(() -> {
            AtomicInteger calls = new AtomicInteger();
            DefaultSchemaResolver resolver = new Resolver2(calls);
            resolver.setBaseSchemaLocation(server.base());
            SDOHelperContext context = newContext();
            String schema = dtdDocument(server.url("/schemas/app/app.dtd"));
            ((SDOXSDHelper) context.getXSDHelper()).define(new StreamSource(new StringReader(schema)), resolver);
            assertTrue(calls.get() > 0);
            assertEquals(0, server.requests.get());
        }));
    }

    private static List<?> defineReader(String schema, String base) {
        return ((SDOXSDHelper) newContext().getXSDHelper()).define(new StringReader(schema), base);
    }

    private static SDOHelperContext newContext() {
        return new SDOHelperContext("schema-entity-" + UUID.randomUUID());
    }

    private static String dtdDocument(String dtd) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE xs:schema SYSTEM "%s">
                <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:app">
                  <xs:element name="Order" type="xs:string"/>
                </xs:schema>
                """.formatted(dtd);
    }

    private static String entityDocument(String entity) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE xs:schema [
                  <!ENTITY secret SYSTEM "%s">
                ]>
                <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:app">
                  <xs:element name="Order" type="xs:string">
                    <xs:annotation><xs:documentation>&secret;</xs:documentation></xs:annotation>
                  </xs:element>
                </xs:schema>
                """.formatted(entity);
    }

    private static String parameterEntityDocument(String entity) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE xs:schema [
                  <!ENTITY %% extra SYSTEM "%s">
                  %%extra;
                ]>
                <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:app">
                  <xs:element name="Order" type="xs:string"/>
                </xs:schema>
                """.formatted(entity);
    }

    private static void withDtdDenied(DtdCheck check) throws Exception {
        String previous = System.getProperty(ACCESS_EXTERNAL_DTD);
        System.setProperty(ACCESS_EXTERNAL_DTD, "");
        try {
            check.check();
        } finally {
            if (previous == null) {
                System.clearProperty(ACCESS_EXTERNAL_DTD);
            } else {
                System.setProperty(ACCESS_EXTERNAL_DTD, previous);
            }
        }
    }

    private static void withServer(ServerCheck check) throws Exception {
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        Loopback server = new Loopback(http);
        try {
            http.createContext("/", exchange -> {
                try (exchange) {
                    String path = exchange.getRequestURI().getPath();
                    server.paths.add(path == null ? "" : path);
                    server.requests.incrementAndGet();
                    byte[] body = body(path);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            http.start();
            check.check(server);
        } finally {
            http.stop(0);
        }
    }

    private static byte[] body(String path) {
        if (path != null && path.endsWith("/included-dtd.xsd")) {
            return """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <!DOCTYPE xs:schema SYSTEM "types.dtd">
                    <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:app">
                      <xs:complexType name="IncludedOrder">
                        <xs:sequence>
                          <xs:element name="id" type="xs:string"/>
                        </xs:sequence>
                      </xs:complexType>
                    </xs:schema>
                    """.getBytes(StandardCharsets.UTF_8);
        }
        if (path != null && path.endsWith("/included.xsd")) {
            return """
                    <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:app">
                      <xs:complexType name="IncludedOrder">
                        <xs:sequence>
                          <xs:element name="id" type="xs:string"/>
                        </xs:sequence>
                      </xs:complexType>
                    </xs:schema>
                    """.getBytes(StandardCharsets.UTF_8);
        }
        if (path != null && path.endsWith("/other.xsd")) {
            return """
                    <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:other">
                      <xs:complexType name="ImportedOrder">
                        <xs:sequence>
                          <xs:element name="id" type="xs:string"/>
                        </xs:sequence>
                      </xs:complexType>
                    </xs:schema>
                    """.getBytes(StandardCharsets.UTF_8);
        }
        if (path != null && path.endsWith(".ent")) {
            return "loaded".getBytes(StandardCharsets.UTF_8);
        }
        return "<!-- external -->".getBytes(StandardCharsets.UTF_8);
    }

    private static void deleteTree(Path root) throws Exception {
        if (root == null || !Files.exists(root)) {
            return;
        }
        List<Path> paths = new ArrayList<>();
        try (var walk = Files.walk(root)) {
            walk.forEach(paths::add);
        }
        for (int i = paths.size() - 1; i >= 0; i--) {
            Files.deleteIfExists(paths.get(i));
        }
    }

    private interface DtdCheck {
        void check() throws Exception;
    }

    private interface ServerCheck {
        void check(Loopback server) throws Exception;
    }

    private static final class Loopback {
        private final HttpServer http;
        private final AtomicInteger requests = new AtomicInteger();
        private final List<String> paths = new CopyOnWriteArrayList<>();

        private Loopback(HttpServer http) {
            this.http = http;
        }

        private String base() {
            return "http://127.0.0.1:" + http.getAddress().getPort() + "/schemas/app/main.xsd";
        }

        private String url(String path) {
            return "http://127.0.0.1:" + http.getAddress().getPort() + path;
        }
    }

    private static final class Resolver2 extends DefaultSchemaResolver implements EntityResolver2 {
        private final AtomicInteger calls;

        private Resolver2(AtomicInteger calls) {
            this.calls = calls;
        }

        @Override
        public InputSource getExternalSubset(String name, String baseURI) {
            return null;
        }

        @Override
        public InputSource resolveEntity(String name, String publicId, String baseURI, String systemId) {
            calls.incrementAndGet();
            return new InputSource(new StringReader("<!-- external -->"));
        }
    }
}
