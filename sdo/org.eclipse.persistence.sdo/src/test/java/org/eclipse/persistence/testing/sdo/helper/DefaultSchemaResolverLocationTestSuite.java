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
//     Sebastien Tardif - schemaLocation confinement for DefaultSchemaResolver
package org.eclipse.persistence.testing.sdo.helper;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import javax.xml.transform.Source;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamSource;

import com.sun.net.httpserver.HttpServer;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.eclipse.persistence.sdo.helper.DefaultSchemaResolver;
import org.junit.Assume;
import org.junit.Test;
import org.xml.sax.InputSource;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * schemaLocation values must stay under the configured base, or under the first schema
 * system id when that base is unset. Assertions use the returned system id, or null.
 * jarEncodedSystemIdOpensTheAuthorizedEntry opens a local jar to check that the system
 * id that was allowed is the entry that is read.
 */
public class DefaultSchemaResolverLocationTestSuite {
    private static final String BASE = "http://example.com/schemas/app/main.xsd";
    private static final String JAR_BASE = "jar:file:/C:/libs/schemas.jar!/types/main.xsd";

    @Test
    public void relativeSiblingUnderBaseIsAccepted() throws Exception {
        withHttpBase(base -> {
            DefaultSchemaResolver resolver = resolverWithBase(base);
            Source result = resolver.resolveSchema(source(base), "urn:test", "sibling.xsd");
            assertAcceptedBody(result, externalForm(new URI(base).resolve("sibling.xsd")));
        });
    }

    @Test
    public void parentSegmentEscapeIsRejected() {
        DefaultSchemaResolver resolver = resolverWithBase(BASE);
        assertNull(resolver.resolveSchema(source(BASE), "urn:test", "../escape.xsd"));
    }

    @Test
    public void absoluteLocationsWithoutMatchingBaseAreRejected() {
        DefaultSchemaResolver resolver = new DefaultSchemaResolver();
        Source source = source(BASE);
        assertNull(resolver.resolveSchema(source, "urn:test", "http://127.0.0.1/"));
        assertNull(resolver.resolveSchema(source, "urn:test", "https://127.0.0.1/"));
        assertNull(resolver.resolveSchema(source, "urn:test", "file:///"));
        assertNull(resolver.resolveSchema(source, "urn:test", "jar:file:/C:/other.jar!/evil.xsd"));

        resolver.setBaseSchemaLocation(BASE);
        assertNull(resolver.resolveSchema(source, "urn:test", "http://127.0.0.1/"));
        assertNull(resolver.resolveSchema(source, "urn:test", "https://127.0.0.1/x.xsd"));
        assertNull(resolver.resolveSchema(source, "urn:test", "file:///"));
        assertNull(resolver.resolveSchema(source, "urn:test", "file:///C:/Windows/win.ini"));
        assertNull(resolver.resolveSchema(source, "urn:test", "jar:file:/C:/other.jar!/evil.xsd"));
        assertNull(resolver.resolveSchema(source, "urn:test", "//127.0.0.1/evil.xsd"));
    }

    @Test
    public void absoluteUrlUnderBaseIsAccepted() throws Exception {
        withHttpBase(base -> {
            String location = base.substring(0, base.lastIndexOf('/') + 1) + "other.xsd";
            DefaultSchemaResolver resolver = resolverWithBase(base);
            Source result = resolver.resolveSchema(source(base), "urn:test", location);
            assertAcceptedBody(result, externalForm(new URI(location)));
        });
    }

    @Test
    public void absoluteFileUrlUnderFileBaseIsAccepted() throws Exception {
        Path dir = Files.createTempDirectory("el-schema-file");
        try {
            Path app = Files.createDirectories(dir.resolve("app"));
            Path main = Files.writeString(app.resolve("main.xsd"), "<ok/>");
            Path other = Files.writeString(app.resolve("other.xsd"), "<ok/>");
            String base = main.toUri().toASCIIString();
            String location = other.toUri().toASCIIString();
            DefaultSchemaResolver resolver = resolverWithBase(base);
            Source result = resolver.resolveSchema(source(base), "urn:test", location);
            assertAcceptedBody(result, externalForm(new URI(location)));
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    public void relativeResolvesAgainstSourceSystemIdWhenBaseUnset() throws Exception {
        withHttpBase(base -> {
            DefaultSchemaResolver resolver = new DefaultSchemaResolver();
            Source result = resolver.resolveSchema(source(base), "urn:test", "nested/other.xsd");
            assertAcceptedBody(result, externalForm(new URI(base).resolve("nested/other.xsd")));
        });
    }

    @Test
    public void parentEscapeAgainstSourceSystemIdIsRejected() {
        DefaultSchemaResolver resolver = new DefaultSchemaResolver();
        assertNull(resolver.resolveSchema(source(BASE), "urn:test", "../escape.xsd"));
    }

    @Test
    public void jarRelativeSiblingStaysInSameJar() throws Exception {
        Path dir = Files.createTempDirectory("el-schema-jar-sib");
        try {
            Path archive = dir.resolve("schemas.jar");
            try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(archive))) {
                putEntry(out, "types/main.xsd", "main");
                putEntry(out, "types/sibling.xsd", "sibling");
            }
            String base = "jar:" + archive.toUri().toASCIIString() + "!/types/main.xsd";
            DefaultSchemaResolver resolver = resolverWithBase(base);
            Source result = resolver.resolveSchema(source(base), "urn:test", "sibling.xsd");
            String expected = "jar:" + archive.toUri().toASCIIString() + "!/types/sibling.xsd";
            assertAcceptedBody(result, externalForm(new URI(expected)));
            assertEquals("sibling", new String(openedStream(result).readAllBytes(), StandardCharsets.UTF_8));
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    public void differentJarIsRejected() {
        DefaultSchemaResolver resolver = resolverWithBase(JAR_BASE);
        assertNull(resolver.resolveSchema(source(JAR_BASE), "urn:test", "jar:file:/C:/libs/other.jar!/types/sibling.xsd"));
    }

    @Test
    public void jarParentEscapeIsRejected() {
        DefaultSchemaResolver resolver = resolverWithBase(JAR_BASE);
        assertNull(resolver.resolveSchema(source(JAR_BASE), "urn:test", "../escape.xsd"));
    }

    @Test
    public void encodedParentSegmentIsRejected() {
        DefaultSchemaResolver resolver = resolverWithBase(BASE);
        assertNull(resolver.resolveSchema(source(BASE), "urn:test", "%2e%2e/escape.xsd"));
    }

    @Test
    public void doubleEncodedParentSegmentIsRejected() {
        DefaultSchemaResolver resolver = resolverWithBase(BASE);
        assertNull(resolver.resolveSchema(source(BASE), "urn:test", "%252e%252e/escape.xsd"));
        assertNull(resolver.resolveSchema(source(BASE), "urn:test", "http://example.com/schemas/app/%252e%252e/evil.xsd"));
    }

    @Test
    public void absolutePathIsRejected() {
        DefaultSchemaResolver resolver = resolverWithBase(BASE);
        assertNull(resolver.resolveSchema(source(BASE), "urn:test", "/etc/passwd"));
    }

    @Test
    public void locationsOutsideBaseDirectoryAreRejected() {
        DefaultSchemaResolver resolver = resolverWithBase(BASE);
        Source source = source(BASE);
        assertNull(resolver.resolveSchema(source, "urn:test", "http://example.com/evil.xsd"));
        assertNull(resolver.resolveSchema(source, "urn:test", "http://example.com/schemas/application/x.xsd"));
        assertNull(resolver.resolveSchema(source, "urn:test", "//example.com/evil.xsd"));
        assertNull(resolver.resolveSchema(source, "urn:test", "http://example.com.evil.com/schemas/app/x.xsd"));
        assertNull(resolver.resolveSchema(source, "urn:test", "http://example.com@evil.com/schemas/app/x.xsd"));
        assertNull(resolver.resolveSchema(source, "urn:test", "http://example.com/schemas/app/%2e%2e/evil.xsd"));
        assertNull(resolver.resolveSchema(source, "urn:test", "http://example.com/schemas/%2e%2e/evil.xsd"));

        String fileBase = "file:///C:/schemas/app/main.xsd";
        DefaultSchemaResolver fileResolver = resolverWithBase(fileBase);
        assertNull(fileResolver.resolveSchema(source(fileBase), "urn:test", "file:///C:/Windows/win.ini"));
        assertNull(fileResolver.resolveSchema(source(fileBase), "urn:test", "file:///C:/schemas/application/x.xsd"));

        DefaultSchemaResolver jarResolver = resolverWithBase(JAR_BASE);
        assertNull(jarResolver.resolveSchema(source(JAR_BASE), "urn:test", "jar:file:/C:/libs/schemas.jar!/other/evil.xsd"));
        assertNull(jarResolver.resolveSchema(source(JAR_BASE), "urn:test", "jar:file:/C:/libs/schemas.jar!/types-extra/evil.xsd"));
    }

    @Test
    public void opaqueBaseSkipsRelativeAndOutsideAbsolute() {
        DefaultSchemaResolver resolver = new DefaultSchemaResolver();
        resolver.setBaseSchemaLocation("file:./org/eclipse/persistence/testing/sdo/helper/xsdhelper/generate/");
        Source source = source("file:///C:/schemas/app/main.xsd");
        assertNull(resolver.resolveSchema(source, "urn:test", "Cyclic2.xsd"));
        assertNull(resolver.resolveSchema(source, "urn:test", "file:///C:/schemas/app/Cyclic2.xsd"));
    }

    @Test
    public void baseWithoutSchemeIsRejected() {
        DefaultSchemaResolver resolver = new DefaultSchemaResolver();
        resolver.setBaseSchemaLocation("C:/schemas/generate/");
        assertNull(resolver.resolveSchema(source(BASE), "urn:test", "Cyclic2.xsd"));
    }

    @Test
    public void nestedRelativeUsesPreviousSystemId() throws Exception {
        withHttpBase(base -> {
            DefaultSchemaResolver resolver = new DefaultSchemaResolver();
            Source first = resolver.resolveSchema(source(base), "urn:test", "nested/Nested1.xsd");
            String firstId = externalForm(new URI(base).resolve("nested/Nested1.xsd"));
            assertAcceptedBody(first, firstId);
            Source second = resolver.resolveSchema(first, "urn:test", "Nested2.xsd");
            assertAcceptedBody(second, externalForm(new URI(firstId).resolve("Nested2.xsd")));
        });
    }

    @Test
    public void dotSegmentsInBaseStayInsideNormalizedDirectory() throws Exception {
        withHttpBase(base -> {
            String prefix = base.substring(0, base.indexOf("/schemas/"));
            String dotted = prefix + "/./oracle/sdo/../sdo/testing/helper/xsdhelper/generate/";
            DefaultSchemaResolver resolver = resolverWithBase(dotted);
            Source result = resolver.resolveSchema(source(dotted), "urn:test", "Cyclic2.xsd");
            assertAcceptedBody(result, externalForm(new URI(dotted).resolve("Cyclic2.xsd")));
        });
    }

    @Test
    public void resolveEntityDoesNotDeferOutsideLocations() throws Exception {
        DefaultSchemaResolver resolver = resolverWithBase(BASE);
        assertNull(resolver.resolveEntity("public", "http://127.0.0.1/"));
        assertNull(resolver.resolveEntity(null, "file:///"));
        assertNull(resolver.resolveEntity(null, "jar:file:/C:/other.jar!/evil.xsd"));
        assertNull(resolver.resolveEntity(null, "../escape.xsd"));
        assertNull(resolver.resolveEntity(null, "http://example.com/schemas/application/x.xsd"));
        assertNull(resolver.resolveEntity(null, null));

        withHttpBase(base -> {
            DefaultSchemaResolver http = resolverWithBase(base);
            assertNull(http.resolveEntity(null, externalForm(new URI(base).resolve("missing-sibling.xsd"))));
            assertNull(http.resolveEntity(null, "sibling.xsd"));
            Source sibling = http.resolveSchema(source(base), "urn:test", "sibling.xsd");
            assertAcceptedBody(sibling, externalForm(new URI(base).resolve("sibling.xsd")));
        });

        DefaultSchemaResolver noBase = new DefaultSchemaResolver();
        assertNull(noBase.resolveEntity(null, "http://127.0.0.1/"));
        assertNull(noBase.resolveEntity(null, "file:///"));
        assertNull(noBase.resolveEntity(null, "file:///C:/schemas/root.xsd"));
        assertNull(noBase.resolveEntity(null, "jar:file:/C:/other.jar!/evil.xsd"));
        assertNull(noBase.resolveEntity(null, "../escape.xsd"));
        assertNull(noBase.resolveEntity(null, "sibling.xsd"));
    }

    @Test
    public void httpRequestUsesNormalizedPath() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            AtomicInteger dotted = new AtomicInteger();
            AtomicInteger canonical = new AtomicInteger();
            server.createContext("/", exchange -> {
                try (exchange) {
                    String path = exchange.getRequestURI().getPath();
                    byte[] body;
                    if (path != null && path.contains("..")) {
                        dotted.incrementAndGet();
                        body = "<outside/>".getBytes(StandardCharsets.UTF_8);
                    } else if ("/schemas/app/sibling.xsd".equals(path)) {
                        canonical.incrementAndGet();
                        body = "<ok/>".getBytes(StandardCharsets.UTF_8);
                    } else {
                        exchange.sendResponseHeaders(404, -1);
                        return;
                    }
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.start();
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/schemas/app/main.xsd";
            DefaultSchemaResolver resolver = resolverWithBase(base);
            Source result = resolver.resolveSchema(source(base), "urn:test", "nested/../sibling.xsd");
            assertAcceptedBody(result, externalForm(new URI(base).resolve("sibling.xsd")));
            assertEquals("ok", documentElementName(result));
            assertEquals(0, dotted.get());
            assertEquals(1, canonical.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void repeatedHttpUrlIsFetchedOnce() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            AtomicInteger reads = new AtomicInteger();
            server.createContext("/", exchange -> {
                try (exchange) {
                    reads.incrementAndGet();
                    byte[] body = "<ok/>".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.start();
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/schemas/app/main.xsd";
            DefaultSchemaResolver resolver = resolverWithBase(base);
            assertNotNull(resolver.resolveSchema(source(base), "urn:test", "sibling.xsd"));
            assertNotNull(resolver.resolveSchema(source(base), "urn:test", "sibling.xsd"));
            assertNull(resolver.resolveEntity(null, externalForm(new URI(base).resolve("sibling.xsd"))));
            assertEquals(2, reads.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void jarSymlinkArchiveIsRejected() throws Exception {
        Path dir = Files.createTempDirectory("el-schema-jar-link");
        try {
            Path realJar = dir.resolve("real.xsd.jar");
            Path linkJar = dir.resolve("link.jar");
            try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(realJar))) {
                putEntry(out, "types/main.xsd", "main");
                putEntry(out, "types/sibling.xsd", "sibling");
            }
            try {
                Files.createSymbolicLink(linkJar, realJar.getFileName());
            } catch (UnsupportedOperationException | java.io.IOException denied) {
                Assume.assumeNoException(denied);
            }
            String base = "jar:" + linkJar.toUri().toASCIIString() + "!/types/main.xsd";
            DefaultSchemaResolver resolver = resolverWithBase(base);
            assertNull(resolver.resolveSchema(source(base), "urn:test", "sibling.xsd"));
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    public void nestedFileIncludeUsesOriginalBase() throws Exception {
        Path dir = Files.createTempDirectory("el-schema-nested");
        try {
            Path schemas = Files.createDirectories(dir.resolve("schemas"));
            Path root = Files.writeString(schemas.resolve("root.xsd"), "<ok/>");
            Files.writeString(schemas.resolve("shared.xsd"), "<ok/>");
            Path sub = Files.createDirectory(schemas.resolve("sub"));
            Files.writeString(sub.resolve("child.xsd"), "<ok/>");
            Files.writeString(sub.resolve("sibling.xsd"), "<ok/>");
            String base = root.toUri().toASCIIString();
            DefaultSchemaResolver resolver = new DefaultSchemaResolver();
            Source child = resolver.resolveSchema(source(base), "urn:test", "sub/child.xsd");
            String childId = externalForm(new URI(base).resolve("sub/child.xsd"));
            assertAcceptedBody(child, childId);

            Source shared = resolver.resolveSchema(child, "urn:test", "../shared.xsd");
            assertAcceptedBody(shared, externalForm(new URI(childId).resolve("../shared.xsd")));

            Source sibling = resolver.resolveSchema(child, "urn:test", "sibling.xsd");
            assertAcceptedBody(sibling, externalForm(new URI(childId).resolve("sibling.xsd")));

            assertNull(resolver.resolveSchema(child, "urn:test", "../../outside.xsd"));
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    public void nestedJarIncludeUsesOriginalBase() throws Exception {
        Path dir = Files.createTempDirectory("el-schema-jar-nested");
        try {
            Path archive = dir.resolve("schemas.jar");
            try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(archive))) {
                putEntry(out, "types/main.xsd", "main");
                putEntry(out, "types/sub/child.xsd", "child");
                putEntry(out, "types/shared.xsd", "shared");
                putEntry(out, "types/sub/sibling.xsd", "sibling");
                putEntry(out, "outside.xsd", "outside");
            }
            String jarBase = "jar:" + archive.toUri().toASCIIString() + "!/types/main.xsd";
            DefaultSchemaResolver resolver = new DefaultSchemaResolver();
            Source child = resolver.resolveSchema(source(jarBase), "urn:test", "sub/child.xsd");
            String childId = externalForm(new URI("jar:" + archive.toUri().toASCIIString() + "!/types/sub/child.xsd"));
            assertAcceptedBody(child, childId);

            Source shared = resolver.resolveSchema(child, "urn:test", "../shared.xsd");
            assertAcceptedBody(shared, externalForm(new URI("jar:" + archive.toUri().toASCIIString() + "!/types/shared.xsd")));

            Source sibling = resolver.resolveSchema(child, "urn:test", "sibling.xsd");
            assertAcceptedBody(sibling, externalForm(new URI("jar:" + archive.toUri().toASCIIString() + "!/types/sub/sibling.xsd")));

            assertNull(resolver.resolveSchema(child, "urn:test", "../../outside.xsd"));
            assertNull(resolver.resolveSchema(source(jarBase), "urn:test", "%2e%2e/escape.xsd"));
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    public void jarEncodedSpaceAndHashStayEscaped() throws Exception {
        Path dir = Files.createTempDirectory("el-schema-jar-enc");
        try {
            Path archive = dir.resolve("schemas.jar");
            try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(archive))) {
                putEntry(out, "types/main.xsd", "main");
                putEntry(out, "types/order item.xsd", "space");
                putEntry(out, "types/order#v1.xsd", "hash");
            }
            String base = "jar:" + archive.toUri().toASCIIString() + "!/types/main.xsd";
            DefaultSchemaResolver resolver = resolverWithBase(base);
            String spaceId = systemId(resolver.resolveSchema(source(base), "urn:test", "order%20item.xsd"));
            String hashId = systemId(resolver.resolveSchema(source(base), "urn:test", "order%23v1.xsd"));
            assertEquals(externalForm(new URI("jar:" + archive.toUri().toASCIIString() + "!/types/order%20item.xsd")), spaceId);
            assertEquals(externalForm(new URI("jar:" + archive.toUri().toASCIIString() + "!/types/order%23v1.xsd")), hashId);
            assertRoundTrip(spaceId);
            assertRoundTrip(hashId);
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    public void jarEncodedSystemIdOpensTheAuthorizedEntry() throws Exception {
        Path dir = Files.createTempDirectory("el-schema-resolver");
        try {
            Path archive = dir.resolve("schemas.jar");
            try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(archive))) {
                putEntry(out, "types/main.xsd", "main");
                putEntry(out, "types/order item.xsd", "space");
                putEntry(out, "types/order#v1.xsd", "hash");
            }
            String base = "jar:" + archive.toUri().toASCIIString() + "!/types/main.xsd";
            DefaultSchemaResolver resolver = resolverWithBase(base);
            assertOpenedEntry(resolver, base, "order%20item.xsd", "space");
            assertOpenedEntry(resolver, base, "order%23v1.xsd", "hash");
            assertNull(resolver.resolveSchema(source(base), "urn:test", "../escape.xsd"));
            assertNull(resolver.resolveSchema(source(base), "urn:test", "%2e%2e/order%20item.xsd"));
        } finally {
            deleteTree(dir);
        }
    }

    private static void assertBlocked(InputSource source) {
        assertNotNull(source);
        assertNotNull("parser must read the empty stream instead of systemId", source.getByteStream());
        assertNull(source.getSystemId());
    }

    private static DefaultSchemaResolver resolverWithBase(String base) {
        DefaultSchemaResolver resolver = new DefaultSchemaResolver();
        resolver.setBaseSchemaLocation(base);
        return resolver;
    }

    private static Source source(String systemId) {
        return new StreamSource(systemId);
    }

    private static String systemId(Source result) {
        return result == null ? null : result.getSystemId();
    }

    /** Bytes the resolver opened. A SAXSource keeps the included document's system id. */
    private static InputStream openedStream(Source result) {
        if (result instanceof SAXSource sax) {
            InputSource input = sax.getInputSource();
            return input == null ? null : input.getByteStream();
        }
        if (result instanceof StreamSource stream) {
            return stream.getInputStream();
        }
        return null;
    }

    /** A file or jar accept still exposes its bytes. An http(s) accept is the parsed document. */
    private static void assertAcceptedBody(Source result, String expectedId) {
        assertEquals(expectedId, systemId(result));
        if (result instanceof DOMSource) {
            assertNotNull(documentElementName(result));
            return;
        }
        assertNotNull(openedStream(result));
    }

    private static String documentElementName(Source result) {
        if (result instanceof DOMSource dom && dom.getNode() != null) {
            Node node = dom.getNode();
            if (node instanceof Document document) {
                node = document.getDocumentElement();
            }
            return node == null ? null : node.getNodeName();
        }
        try {
            InputStream in = openedStream(result);
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return null;
        }
    }

    private static void withHttpBase(HttpBase check) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/", exchange -> {
                try (exchange) {
                    String path = exchange.getRequestURI().getPath();
                    // Only known in-directory documents succeed. Anything else is 404 so
                    // blocked-entity checks do not depend on an external host.
                    if (path != null && (path.endsWith("/main.xsd")
                            || path.endsWith("/sibling.xsd")
                            || path.endsWith("/other.xsd")
                            || path.endsWith("/Nested1.xsd")
                            || path.endsWith("/Nested2.xsd")
                            || path.endsWith("/Cyclic2.xsd"))) {
                        byte[] body = "<ok/>".getBytes(StandardCharsets.UTF_8);
                        exchange.sendResponseHeaders(200, body.length);
                        exchange.getResponseBody().write(body);
                    } else {
                        exchange.sendResponseHeaders(404, -1);
                    }
                }
            });
            server.start();
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/schemas/app/main.xsd";
            check.check(base);
        } finally {
            server.stop(0);
        }
    }

    private interface HttpBase {
        void check(String base) throws Exception;
    }

    private static String externalForm(URI uri) throws Exception {
        return uri.toURL().toExternalForm();
    }

    private static void assertRoundTrip(String systemId) throws Exception {
        assertNotNull(systemId);
        URI uri = new URI(systemId);
        assertNull("fragment would open a different jar entry", uri.getFragment());
        assertEquals(systemId, uri.toURL().toExternalForm());
        String entry = rawJarEntry(uri);
        assertFalse(entry.indexOf(' ') >= 0);
        assertFalse(entry.indexOf('#') >= 0);
    }

    private static void assertOpenedEntry(DefaultSchemaResolver resolver, String base, String location, String body) throws Exception {
        Source result = resolver.resolveSchema(source(base), "urn:test", location);
        String id = systemId(result);
        assertRoundTrip(id);
        try (InputStream in = openedStream(result)) {
            assertNotNull(in);
            assertEquals(body, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertTrue(rawJarEntry(new URI(id)).startsWith("types/"));
    }

    private static String rawJarEntry(URI uri) {
        String ssp = uri.getRawSchemeSpecificPart();
        int bang = ssp.indexOf("!/");
        assertTrue(bang > 0);
        return ssp.substring(bang + 2);
    }

    private static void putEntry(JarOutputStream out, String name, String body) throws Exception {
        out.putNextEntry(new JarEntry(name));
        out.write(body.getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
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
}
