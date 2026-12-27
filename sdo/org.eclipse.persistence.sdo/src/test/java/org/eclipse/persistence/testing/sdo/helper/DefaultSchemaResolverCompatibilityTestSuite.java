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
import java.io.OutputStream;
import java.io.StringReader;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import javax.xml.parsers.SAXParserFactory;
import javax.xml.transform.Source;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamSource;

import com.sun.net.httpserver.HttpServer;
import commonj.sdo.Type;
import org.eclipse.persistence.sdo.helper.DefaultSchemaResolver;
import org.eclipse.persistence.sdo.helper.SDOHelperContext;
import org.eclipse.persistence.sdo.helper.SDOXSDHelper;
import org.eclipse.persistence.sdo.helper.SchemaResolver;
import org.junit.Assume;
import org.junit.Test;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.XMLFilterImpl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Defines schemas through SDO and checks the types that were actually built.
 * Relative includes stay inside the first schema directory. Encoded jar entries
 * must open the entry whose name contains a space or a hash.
 */
public class DefaultSchemaResolverCompatibilityTestSuite {
    @Test
    public void rootBySystemIdWithoutBase() throws Exception {
        Fixture fixture = new Fixture();
        try {
            assertEquals(Set.of("Root"), fixture.define(new StreamSource(fixture.root), null));
        } finally {
            fixture.delete();
        }
    }

    @Test
    public void rootBySystemIdWithBase() throws Exception {
        Fixture fixture = new Fixture();
        try {
            assertEquals(Set.of("Root"), fixture.define(new StreamSource(fixture.root), fixture.root));
        } finally {
            fixture.delete();
        }
    }

    @Test
    public void nestedIncludeWithinOriginalDirectory() throws Exception {
        Fixture fixture = new Fixture();
        try {
            Files.writeString(fixture.safe.resolve("sub/child.xsd"), schema("Child", "../good.xsd"));
            StreamSource source = new StreamSource(new StringReader(schema("Root", "sub/child.xsd")), fixture.root);
            assertEquals(Set.of("Root", "Child", "Expected"), fixture.define(source, null));
        } finally {
            fixture.delete();
        }
    }

    @Test
    public void nestedSiblingIsLoadedAndParentEscapeIsNot() throws Exception {
        Fixture fixture = new Fixture();
        try {
            Files.writeString(fixture.safe.resolve("sub/child.xsd"), schema("Child", "sibling.xsd"));
            Files.writeString(fixture.safe.resolve("sub/sibling.xsd"), schema("Sibling", null));
            StreamSource sibling = new StreamSource(new StringReader(schema("Root", "sub/child.xsd")), fixture.root);
            assertEquals(Set.of("Root", "Child", "Sibling"), fixture.define(sibling, null));

            Files.writeString(fixture.top.resolve("outside.xsd"), schema("Outside", null));
            Files.writeString(fixture.safe.resolve("sub/escape.xsd"), schema("Escape", "../../outside.xsd"));
            StreamSource escape = new StreamSource(new StringReader(schema("Root", "sub/escape.xsd")), fixture.root);
            Set<String> names = fixture.define(escape, null);
            assertEquals(Set.of("Root", "Escape"), names);
            assertFalse(names.contains("Outside"));
        } finally {
            fixture.delete();
        }
    }

    @Test
    public void ordinarySibling() throws Exception {
        Fixture fixture = new Fixture();
        try {
            assertEquals(Set.of("Expected", "Host"), fixture.include(fixture.root, "good.xsd"));
        } finally {
            fixture.delete();
        }
    }

    @Test
    public void reusedResolverInfersBoundaryPerDefinition() throws Exception {
        Path top = Files.createTempDirectory("el-schema-reuse");
        try {
            Path first = Files.createDirectories(top.resolve("first"));
            Path second = Files.createDirectories(top.resolve("second"));
            Files.writeString(first.resolve("shared.xsd"), schema("FromFirst", null));
            Files.writeString(second.resolve("shared.xsd"), schema("FromSecond", null));
            String firstRoot = Files.writeString(first.resolve("root.xsd"), schema("Root", null)).toUri().toASCIIString();
            String secondRoot = Files.writeString(second.resolve("root.xsd"), schema("Root", null)).toUri().toASCIIString();

            DefaultSchemaResolver resolver = new DefaultSchemaResolver();

            Set<String> firstNames = new TreeSet<>();
            SDOXSDHelper firstHelper = (SDOXSDHelper) new SDOHelperContext().getXSDHelper();
            for (Object type : firstHelper.define(new StreamSource(new StringReader(schema("Host", "shared.xsd")), firstRoot), resolver)) {
                firstNames.add(((Type) type).getName());
            }
            assertEquals(Set.of("Host", "FromFirst"), firstNames);

            Set<String> secondNames = new TreeSet<>();
            SDOXSDHelper secondHelper = (SDOXSDHelper) new SDOHelperContext().getXSDHelper();
            for (Object type : secondHelper.define(new StreamSource(new StringReader(schema("Host", "shared.xsd")), secondRoot), resolver)) {
                secondNames.add(((Type) type).getName());
            }
            assertEquals(Set.of("Host", "FromSecond"), secondNames);
            assertFalse(secondNames.contains("FromFirst"));
        } finally {
            deleteTree(top);
        }
    }

    @Test
    public void delegatingResolverSeesTheUpdatedInclude() throws Exception {
        Path top = Files.createTempDirectory("el-schema-delegate-reuse");
        try {
            Path dir = Files.createDirectories(top.resolve("app"));
            Files.writeString(dir.resolve("shared.xsd"), schema("FromFirst", null));
            String root = dir.resolve("root.xsd").toUri().toASCIIString();
            DefaultSchemaResolver delegate = new DefaultSchemaResolver();
            SchemaResolver resolver = new SchemaResolver() {
                @Override
                public Source resolveSchema(Source sourceXSD, String namespace, String schemaLocation) {
                    return delegate.resolveSchema(sourceXSD, namespace, schemaLocation);
                }

                @Override
                public InputSource resolveEntity(String publicId, String systemId) {
                    return null;
                }
            };
            assertEquals(Set.of("Host", "FromFirst"), namesFrom(resolver, root));
            Files.writeString(dir.resolve("shared.xsd"), schema("FromSecond", null));
            Set<String> secondNames = namesFrom(resolver, root);
            assertEquals(Set.of("Host", "FromSecond"), secondNames);
            assertFalse(secondNames.contains("FromFirst"));
        } finally {
            deleteTree(top);
        }
    }

    private static Set<String> namesFrom(SchemaResolver resolver, String root) {
        Set<String> names = new TreeSet<>();
        SDOXSDHelper helper = (SDOXSDHelper) new SDOHelperContext().getXSDHelper();
        StreamSource source = new StreamSource(new StringReader(schema("Host", "shared.xsd")), root);
        for (Object type : helper.define(source, resolver)) {
            names.add(((Type) type).getName());
        }
        return names;
    }

    @Test
    public void catalogSuppliedForSystemIdRootIsNotFetched() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            AtomicInteger reads = new AtomicInteger();
            server.createContext("/", exchange -> {
                reads.incrementAndGet();
                byte[] content = schema("Server", null).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, content.length);
                exchange.getResponseBody().write(content);
                exchange.close();
            });
            server.start();
            String root = "http://127.0.0.1:" + server.getAddress().getPort() + "/app/root.xsd";
            DefaultSchemaResolver resolver = new DefaultSchemaResolver() {
                @Override
                public InputSource resolveEntity(String publicId, String systemId) {
                    return new InputSource(new StringReader(schema("Catalog", null)));
                }
            };
            assertEquals(Set.of("Catalog"), definedTypes(new StreamSource(root), resolver));
            assertEquals(0, reads.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void refusedSystemIdRootIsNotFetched() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            AtomicInteger reads = new AtomicInteger();
            server.createContext("/", exchange -> {
                reads.incrementAndGet();
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            });
            server.start();
            String root = "http://127.0.0.1:" + server.getAddress().getPort() + "/app/root.xsd";
            AtomicInteger calls = new AtomicInteger();
            DefaultSchemaResolver resolver = new DefaultSchemaResolver() {
                @Override
                public InputSource resolveEntity(String publicId, String systemId) {
                    calls.incrementAndGet();
                    throw new IllegalArgumentException("Application declined this location");
                }
            };
            try {
                definedTypes(new StreamSource(root), resolver);
                fail("Denied root was accepted");
            } catch (RuntimeException expected) {
                assertEquals(1, calls.get());
                assertEquals(0, reads.get());
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void suppliedSaxReaderRejectsTheDocument() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        XMLReader reader = new XMLFilterImpl(SAXParserFactory.newDefaultNSInstance().newSAXParser().getXMLReader()) {
            @Override
            public void parse(InputSource input) throws SAXException {
                calls.incrementAndGet();
                throw new SAXException("Document rejected by application");
            }
        };
        try {
            definedTypes(new SAXSource(reader, new InputSource("http://127.0.0.1/app/root.xsd")), new DefaultSchemaResolver());
            fail("Supplied reader was not called");
        } catch (RuntimeException expected) {
            assertEquals(1, calls.get());
        }
    }

    @Test
    public void systemIdOnlyIncludeIsLoadedOnce() throws Exception {
        Path top = Files.createTempDirectory("el-schema-system-id");
        try {
            Path child = top.resolve("canonical.xsd");
            Files.writeString(child, schema("Child", null));
            String childId = child.toUri().toString();
            SchemaResolver resolver = new SchemaResolver() {
                @Override
                public Source resolveSchema(Source sourceXSD, String namespace, String schemaLocation) {
                    return new StreamSource(childId);
                }

                @Override
                public InputSource resolveEntity(String publicId, String systemId) {
                    return null;
                }
            };
            String root = "http://127.0.0.1/app/root.xsd";
            StreamSource host = new StreamSource(new StringReader(schema("Host", "mapped.xsd")), root);
            assertEquals(Set.of("Host", "Child"), namesFrom(resolver, host));
        } finally {
            deleteTree(top);
        }
    }

    @Test
    public void unhandledLocalRootStillLoads() throws Exception {
        Path top = Files.createTempDirectory("el-schema-unhandled");
        try {
            Path host = top.resolve("host.xsd");
            Files.writeString(host, schema("Host", null));
            SchemaResolver resolver = new SchemaResolver() {
                private final DefaultSchemaResolver delegate = new DefaultSchemaResolver();

                @Override
                public Source resolveSchema(Source sourceXSD, String namespace, String schemaLocation) {
                    return delegate.resolveSchema(sourceXSD, namespace, schemaLocation);
                }

                @Override
                public InputSource resolveEntity(String publicId, String systemId) {
                    return null;
                }
            };
            assertEquals(Set.of("Host"), namesFrom(resolver, new StreamSource(host.toUri().toString())));
        } finally {
            deleteTree(top);
        }
    }

    @Test
    public void reusedDelegateKeepsEachDirectory() throws Exception {
        Path top = Files.createTempDirectory("el-schema-delegate-dirs");
        try {
            SchemaResolver forward = delegateResolver();
            SchemaResolver backward = delegateResolver();
            for (SchemaResolver resolver : List.of(forward, backward)) {
                List<String> order = resolver == forward ? List.of("First", "Second") : List.of("Second", "First");
                for (String name : order) {
                    Path dir = Files.createDirectories(top.resolve(resolver == forward ? "forward" : "backward").resolve(name));
                    Files.writeString(dir.resolve("child.xsd"), schema(name, null));
                    assertEquals(Set.of("Host", name), namesFrom(resolver, hostIn(dir, "child.xsd")));
                }
            }
            Path first = Files.createDirectories(top.resolve("widen").resolve("first"));
            Path second = Files.createDirectories(top.resolve("widen").resolve("second"));
            Files.writeString(first.resolve("child.xsd"), schema("Child", null));
            Files.writeString(first.resolve("other.xsd"), schema("Other", null));
            SchemaResolver reused = delegateResolver();
            assertEquals(Set.of("Host", "Child"), namesFrom(reused, hostIn(first, "child.xsd")));
            assertEquals(namesFrom(delegateResolver(), hostIn(second, "../first/other.xsd")),
                    namesFrom(reused, hostIn(second, "../first/other.xsd")));

            Path early = Files.createDirectories(top.resolve("reverse").resolve("early"));
            Path later = Files.createDirectories(top.resolve("reverse").resolve("later"));
            Files.writeString(early.resolve("child.xsd"), schema("Early", null));
            Files.writeString(early.resolve("other.xsd"), schema("Other", null));
            SchemaResolver reverse = delegateResolver();
            assertEquals(Set.of("Host", "Early"), namesFrom(reverse, hostIn(early, "child.xsd")));
            assertEquals(namesFrom(delegateResolver(), hostIn(later, "../early/other.xsd")),
                    namesFrom(reverse, hostIn(later, "../early/other.xsd")));
        } finally {
            deleteTree(top);
        }
    }

    @Test
    public void falseDoctypeTokenIsDeniedAfterOneFetch() throws Exception {
        for (String body : List.of("<doctype></foo>", "<foo doctype>", "<foo>&doctype;</foo>")) {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            try {
                AtomicInteger reads = new AtomicInteger();
                server.createContext("/", exchange -> {
                    reads.incrementAndGet();
                    byte[] payload = body.getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, payload.length);
                    exchange.getResponseBody().write(payload);
                    exchange.close();
                });
                server.start();
                String root = "http://127.0.0.1:" + server.getAddress().getPort() + "/app/root.xsd";
                try {
                    definedTypes(new StreamSource(root), new DefaultSchemaResolver());
                    fail("Accepted a false doctype token: " + body);
                } catch (RuntimeException expected) {
                    assertEquals(body, 1, reads.get());
                }
            } finally {
                server.stop(0);
            }
        }
    }

    @Test
    public void duplicateEmptyDomSourceResolvesEntityOnce() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        String child = schema("Child", null);
        SchemaResolver resolver = new SchemaResolver() {
            @Override
            public Source resolveSchema(Source sourceXSD, String namespace, String schemaLocation) {
                DOMSource dom = new DOMSource();
                dom.setSystemId("urn:child");
                return dom;
            }

            @Override
            public InputSource resolveEntity(String publicId, String systemId) {
                calls.incrementAndGet();
                return new InputSource(new StringReader(child));
            }
        };
        StreamSource host = new StreamSource(new StringReader(schema("Host", "child.xsd")), "urn:host");
        assertEquals(Set.of("Host", "Child"), namesFrom(resolver, host));
        assertEquals(1, calls.get());
    }

    @Test
    public void duplicateSaxSourceWithoutInputResolvesEntityOnce() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        String child = schema("Child", null);
        SchemaResolver resolver = new SchemaResolver() {
            @Override
            public Source resolveSchema(Source sourceXSD, String namespace, String schemaLocation) {
                IdOnlySaxSource source = new IdOnlySaxSource();
                source.setSystemId("urn:child");
                return source;
            }

            @Override
            public InputSource resolveEntity(String publicId, String systemId) {
                calls.incrementAndGet();
                return new InputSource(new StringReader(child));
            }
        };
        StreamSource host = new StreamSource(new StringReader(schema("Host", "child.xsd")), "urn:host");
        assertEquals(Set.of("Host", "Child"), namesFrom(resolver, host));
        assertEquals(1, calls.get());
    }

    @Test
    public void duplicateReadableSourcesDoNotResolveEntity() throws Exception {
        Path top = Files.createTempDirectory("el-schema-duplicate-readable");
        try {
            Path child = top.resolve("child.xsd");
            Files.writeString(child, schema("Child", null));
            String childId = child.toUri().toString();
            AtomicInteger streamCalls = new AtomicInteger();
            SchemaResolver streamResolver = new SchemaResolver() {
                @Override
                public Source resolveSchema(Source sourceXSD, String namespace, String schemaLocation) {
                    return new StreamSource(childId);
                }

                @Override
                public InputSource resolveEntity(String publicId, String systemId) {
                    streamCalls.incrementAndGet();
                    return null;
                }
            };
            StreamSource streamHost = new StreamSource(new StringReader(schema("Host", "child.xsd")), "urn:host");
            assertEquals(Set.of("Host", "Child"), namesFrom(streamResolver, streamHost));
            assertEquals(0, streamCalls.get());

            AtomicInteger saxCalls = new AtomicInteger();
            SchemaResolver saxResolver = new SchemaResolver() {
                @Override
                public Source resolveSchema(Source sourceXSD, String namespace, String schemaLocation) {
                    return new SAXSource(new InputSource(childId));
                }

                @Override
                public InputSource resolveEntity(String publicId, String systemId) {
                    saxCalls.incrementAndGet();
                    return null;
                }
            };
            StreamSource saxHost = new StreamSource(new StringReader(schema("Host", "child.xsd")), "urn:host");
            assertEquals(Set.of("Host", "Child"), namesFrom(saxResolver, saxHost));
            assertEquals(0, saxCalls.get());
        } finally {
            deleteTree(top);
        }
    }

    @Test
    public void httpBodyOverTheCapIsNotReadToTheEnd() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            AtomicInteger written = new AtomicInteger();
            CountDownLatch done = new CountDownLatch(1);
            int total = 12 * 1024 * 1024;
            byte[] prefix = ("<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema' targetNamespace='urn:review'>"
                    + "<xs:annotation><xs:documentation>").getBytes(StandardCharsets.UTF_8);
            byte[] suffix = ("</xs:documentation></xs:annotation><xs:complexType name='Huge'><xs:sequence>"
                    + "<xs:element name='value' type='xs:string'/></xs:sequence></xs:complexType></xs:schema>")
                    .getBytes(StandardCharsets.UTF_8);
            server.createContext("/", exchange -> {
                try {
                    exchange.sendResponseHeaders(200, total);
                    OutputStream out = exchange.getResponseBody();
                    out.write(prefix);
                    written.addAndGet(prefix.length);
                    byte[] spaces = new byte[8192];
                    Arrays.fill(spaces, (byte) ' ');
                    int left = total - prefix.length - suffix.length;
                    while (left > 0) {
                        int chunk = Math.min(spaces.length, left);
                        out.write(spaces, 0, chunk);
                        written.addAndGet(chunk);
                        left -= chunk;
                    }
                    out.write(suffix);
                    written.addAndGet(suffix.length);
                } catch (IOException closed) {
                    // The cap closed the stream before the rest of the body.
                } finally {
                    exchange.close();
                    done.countDown();
                }
            });
            server.start();
            String root = "http://127.0.0.1:" + server.getAddress().getPort() + "/app/root.xsd";
            try {
                definedTypes(new StreamSource(root), new DefaultSchemaResolver());
                fail("Document over the cap was accepted");
            } catch (RuntimeException expected) {
                assertTrue(done.await(20, TimeUnit.SECONDS));
                assertTrue("Read the whole response: " + written.get(), written.get() < total);
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void delegatingResolverJarSharesOneCap() throws Exception {
        Path top = Files.createTempDirectory("el-schema-jar-cap");
        try {
            Path small = top.resolve("small.jar");
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(small))) {
                writeEntryBytes(zip, "types/pad.bin", new byte[1024 * 1024]);
                writePaddedSchema(zip, "types/target.xsd", "Expected", 1024);
            }
            HttpFetch smallFetch = serveJar(small);
            try {
                assertEquals(Set.of("Host", "Expected"), namesFrom(delegateResolver(), jarHost(smallFetch.root)));
            } finally {
                smallFetch.server.stop(0);
            }

            // Stored bytes are the download, so the cap has to close the socket before that entry ends.
            Path inflated = top.resolve("inflated.jar");
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(inflated))) {
                writeStoredPaddedSchema(zip, "types/target.xsd", "Huge", 12 * 1024 * 1024);
            }
            HttpFetch inflatedFetch = serveJar(inflated);
            try {
                assertEquals(Set.of("Host"), namesFrom(delegateResolver(), jarHost(inflatedFetch.root)));
                assertTrue("Stored entry was fully downloaded: " + inflatedFetch.written.get(),
                        inflatedFetch.written.get() < Files.size(inflated));
            } finally {
                inflatedFetch.server.stop(0);
            }

            // Deflated entries are small on the wire, so a finished download still shares one inflated budget.
            Path shared = top.resolve("shared.jar");
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(shared))) {
                writeEntryBytes(zip, "types/pad.bin", new byte[6 * 1024 * 1024]);
                writePaddedSchema(zip, "types/target.xsd", "Wide", 4 * 1024 * 1024);
            }
            HttpFetch sharedFetch = serveJar(shared);
            try {
                assertEquals(Set.of("Host"), namesFrom(delegateResolver(), jarHost(sharedFetch.root)));
            } finally {
                sharedFetch.server.stop(0);
            }
        } finally {
            deleteTree(top);
        }
    }

    private static StreamSource jarHost(String root) {
        return new StreamSource(new StringReader(schema("Host", "target.xsd")), root);
    }

    private static void writeEntryBytes(ZipOutputStream zip, String name, byte[] body) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(body);
        zip.closeEntry();
    }

    private static void writePaddedSchema(ZipOutputStream zip, String name, String type, int total) throws IOException {
        byte[] prefix = ("<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema' targetNamespace='urn:review'>"
                + "<xs:annotation><xs:documentation>").getBytes(StandardCharsets.UTF_8);
        byte[] suffix = ("</xs:documentation></xs:annotation><xs:complexType name='" + type + "'><xs:sequence>"
                + "<xs:element name='value' type='xs:string'/></xs:sequence></xs:complexType></xs:schema>")
                .getBytes(StandardCharsets.UTF_8);
        zip.putNextEntry(new ZipEntry(name));
        zip.write(prefix);
        byte[] spaces = new byte[8192];
        Arrays.fill(spaces, (byte) ' ');
        int left = total - prefix.length - suffix.length;
        while (left > 0) {
            int chunk = Math.min(spaces.length, left);
            zip.write(spaces, 0, chunk);
            left -= chunk;
        }
        zip.write(suffix);
        zip.closeEntry();
    }

    /** STORED so the archive size is the entry size and a partial read is visible on the socket. */
    private static void writeStoredPaddedSchema(ZipOutputStream zip, String name, String type, int total) throws IOException {
        byte[] prefix = ("<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema' targetNamespace='urn:review'>"
                + "<xs:annotation><xs:documentation>").getBytes(StandardCharsets.UTF_8);
        byte[] suffix = ("</xs:documentation></xs:annotation><xs:complexType name='" + type + "'><xs:sequence>"
                + "<xs:element name='value' type='xs:string'/></xs:sequence></xs:complexType></xs:schema>")
                .getBytes(StandardCharsets.UTF_8);
        int pad = total - prefix.length - suffix.length;
        byte[] spaces = new byte[8192];
        Arrays.fill(spaces, (byte) ' ');
        CRC32 crc = new CRC32();
        crc.update(prefix);
        int left = pad;
        while (left > 0) {
            int chunk = Math.min(spaces.length, left);
            crc.update(spaces, 0, chunk);
            left -= chunk;
        }
        crc.update(suffix);
        ZipEntry entry = new ZipEntry(name);
        entry.setMethod(ZipEntry.STORED);
        entry.setSize(total);
        entry.setCompressedSize(total);
        entry.setCrc(crc.getValue());
        zip.putNextEntry(entry);
        zip.write(prefix);
        left = pad;
        while (left > 0) {
            int chunk = Math.min(spaces.length, left);
            zip.write(spaces, 0, chunk);
            left -= chunk;
        }
        zip.write(suffix);
        zip.closeEntry();
    }

    private static HttpFetch serveJar(Path jar) throws IOException {
        byte[] payload = Files.readAllBytes(jar);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger written = new AtomicInteger();
        server.createContext("/app.jar", exchange -> {
            try {
                exchange.sendResponseHeaders(200, payload.length);
                OutputStream out = exchange.getResponseBody();
                int offset = 0;
                while (offset < payload.length) {
                    int chunk = Math.min(8192, payload.length - offset);
                    out.write(payload, offset, chunk);
                    written.addAndGet(chunk);
                    offset += chunk;
                }
            } catch (IOException closed) {
                // The cap closed the archive before the rest was sent.
            } finally {
                exchange.close();
            }
        });
        server.start();
        String root = "jar:http://127.0.0.1:" + server.getAddress().getPort() + "/app.jar!/types/main.xsd";
        return new HttpFetch(server, root, written);
    }

    private static final class HttpFetch {
        private final HttpServer server;
        private final String root;
        private final AtomicInteger written;

        private HttpFetch(HttpServer server, String root, AtomicInteger written) {
            this.server = server;
            this.root = root;
            this.written = written;
        }
    }

    /** System id without the InputSource {@link SAXSource#setSystemId} would create. */
    private static final class IdOnlySaxSource extends SAXSource {
        private String id;

        @Override
        public void setSystemId(String systemId) {
            id = systemId;
        }

        @Override
        public String getSystemId() {
            return id;
        }

        @Override
        public InputSource getInputSource() {
            return null;
        }
    }

    @Test
    public void malformedHttpResponseIsNotReadToTheEnd() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            AtomicInteger written = new AtomicInteger();
            CountDownLatch done = new CountDownLatch(1);
            byte[] body = new byte[2 * 1024 * 1024];
            server.createContext("/", exchange -> {
                try {
                    exchange.sendResponseHeaders(200, body.length);
                    OutputStream out = exchange.getResponseBody();
                    int offset = 0;
                    while (offset < body.length) {
                        int chunk = Math.min(8192, body.length - offset);
                        out.write(body, offset, chunk);
                        written.addAndGet(chunk);
                        offset += chunk;
                    }
                } catch (IOException closed) {
                    // The parser stopped on the first byte and closed the stream.
                } finally {
                    exchange.close();
                    done.countDown();
                }
            });
            server.start();
            String root = "http://127.0.0.1:" + server.getAddress().getPort() + "/app/root.xsd";
            try {
                definedTypes(new StreamSource(root), new DefaultSchemaResolver());
                fail("Malformed document was accepted");
            } catch (RuntimeException expected) {
                assertTrue(done.await(10, TimeUnit.SECONDS));
                assertTrue("Read the whole response: " + written.get(), written.get() > 0 && written.get() < body.length);
            }
        } finally {
            server.stop(0);
        }
    }

    private static SchemaResolver delegateResolver() {
        return new SchemaResolver() {
            private final DefaultSchemaResolver delegate = new DefaultSchemaResolver();

            @Override
            public Source resolveSchema(Source sourceXSD, String namespace, String schemaLocation) {
                return delegate.resolveSchema(sourceXSD, namespace, schemaLocation);
            }

            @Override
            public InputSource resolveEntity(String publicId, String systemId) {
                return null;
            }
        };
    }

    private static StreamSource hostIn(Path dir, String include) {
        return new StreamSource(new StringReader(schema("Host", include)), dir.resolve("main.xsd").toUri().toString());
    }

    private static Set<String> namesFrom(SchemaResolver resolver, StreamSource source) {
        Set<String> names = new TreeSet<>();
        SDOXSDHelper helper = (SDOXSDHelper) new SDOHelperContext().getXSDHelper();
        for (Object type : helper.define(source, resolver)) {
            names.add(((Type) type).getName());
        }
        return names;
    }

    @Test
    public void threeIncludesOfSameHttpSchemaMakeOneRequest() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            AtomicInteger reads = new AtomicInteger();
            server.createContext("/safe/shared.xsd", exchange -> {
                try (exchange) {
                    reads.incrementAndGet();
                    byte[] content = schema("Shared", null).getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/xml");
                    exchange.sendResponseHeaders(200, content.length);
                    exchange.getResponseBody().write(content);
                }
            });
            server.start();
            int port = server.getAddress().getPort();
            String base = "http://127.0.0.1:" + port + "/safe/main.xsd";
            String host = "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema' targetNamespace='urn:review'>"
                    + "<xs:include schemaLocation='shared.xsd'/>"
                    + "<xs:include schemaLocation='shared.xsd'/>"
                    + "<xs:include schemaLocation='shared.xsd'/>"
                    + "<xs:complexType name='Host'><xs:sequence>"
                    + "<xs:element name='value' type='xs:string'/></xs:sequence></xs:complexType></xs:schema>";
            DefaultSchemaResolver resolver = new DefaultSchemaResolver();
            resolver.setBaseSchemaLocation(base);
            SDOXSDHelper helper = (SDOXSDHelper) new SDOHelperContext().getXSDHelper();
            Set<String> names = new TreeSet<>();
            for (Object type : helper.define(new StreamSource(new StringReader(host), base), resolver)) {
                names.add(((Type) type).getName());
            }
            assertEquals(Set.of("Host", "Shared"), names);
            assertEquals(1, reads.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void jarSibling() throws Exception {
        Fixture fixture = new Fixture();
        try {
            assertEquals(Set.of("Host", "Expected"), fixture.include(fixture.jarRoot, "good.xsd"));
        } finally {
            fixture.delete();
        }
    }

    @Test
    public void jarEncodedSpace() throws Exception {
        Fixture fixture = new Fixture();
        try {
            assertEquals(Set.of("Host", "Expected"), fixture.include(fixture.jarRoot, "order%20item.xsd"));
        } finally {
            fixture.delete();
        }
    }

    @Test
    public void jarEncodedHash() throws Exception {
        Fixture fixture = new Fixture();
        try {
            assertEquals(Set.of("Host", "Expected"), fixture.include(fixture.jarRoot, "order%23v1.xsd"));
        } finally {
            fixture.delete();
        }
    }

    @Test
    public void redirectThatChangesOnlyThePortDoesNotDefineOutside() throws Exception {
        HttpServer allowed = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        HttpServer other = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            AtomicInteger reads = new AtomicInteger();
            other.createContext("/safe/sibling.xsd", exchange -> {
                try (exchange) {
                    reads.incrementAndGet();
                    byte[] content = schema("Outside", null).getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/xml");
                    exchange.sendResponseHeaders(200, content.length);
                    exchange.getResponseBody().write(content);
                }
            });
            allowed.createContext("/safe/sibling.xsd", exchange -> {
                try (exchange) {
                    String next = "http://127.0.0.1:" + other.getAddress().getPort() + "/safe/sibling.xsd";
                    exchange.getResponseHeaders().set("Location", next);
                    exchange.sendResponseHeaders(302, -1);
                }
            });
            other.start();
            allowed.start();
            String base = "http://127.0.0.1:" + allowed.getAddress().getPort() + "/safe/main.xsd";
            String sibling = "http://127.0.0.1:" + allowed.getAddress().getPort() + "/safe/sibling.xsd";
            DefaultSchemaResolver resolver = new DefaultSchemaResolver();
            resolver.setBaseSchemaLocation(base);
            assertNull(resolver.resolveSchema(new StreamSource(base), "urn:review", "sibling.xsd"));
            assertNull(resolver.resolveEntity(null, sibling));
            assertEquals(Set.of("Host"), includeHttp(base, "sibling.xsd"));
            assertEquals(0, reads.get());
        } finally {
            allowed.stop(0);
            other.stop(0);
        }
    }

    @Test
    public void redirectThatChangesOnlyTheDirectoryDoesNotDefineOutside() throws Exception {
        HttpServer allowed = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            AtomicInteger reads = new AtomicInteger();
            int port = 0;
            allowed.createContext("/other/schema.xsd", exchange -> {
                try (exchange) {
                    reads.incrementAndGet();
                    byte[] content = schema("Outside", null).getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/xml");
                    exchange.sendResponseHeaders(200, content.length);
                    exchange.getResponseBody().write(content);
                }
            });
            allowed.createContext("/safe/sibling.xsd", exchange -> {
                try (exchange) {
                    int localPort = exchange.getLocalAddress().getPort();
                    String next = "http://127.0.0.1:" + localPort + "/other/schema.xsd";
                    exchange.getResponseHeaders().set("Location", next);
                    exchange.sendResponseHeaders(302, -1);
                }
            });
            allowed.start();
            port = allowed.getAddress().getPort();
            String base = "http://127.0.0.1:" + port + "/safe/main.xsd";
            assertEquals(Set.of("Host"), includeHttp(base, "sibling.xsd"));
            assertEquals(0, reads.get());
        } finally {
            allowed.stop(0);
        }
    }

    @Test
    public void jarFragmentDoesNotLoadOutsideEntry() throws Exception {
        Fixture fixture = new Fixture();
        try {
            String id = fixture.jar + "outside.xsd#/../types/good.xsd";
            DefaultSchemaResolver resolver = new DefaultSchemaResolver();
            resolver.setBaseSchemaLocation(fixture.jarRoot);
            assertNull(resolver.resolveEntity(null, id));
            assertEquals(Set.of("Expected"),
                    fixture.define(new StreamSource(fixture.jar + "types/good.xsd"), fixture.jarRoot));
            try {
                Set<String> loaded = fixture.define(new StreamSource(id), fixture.jarRoot);
                assertFalse("Loaded the outside JAR entry " + loaded, loaded.contains("Outside"));
            } catch (org.eclipse.persistence.oxm.exceptions.XMLMarshalException ex) {
                assertNull(resolver.resolveEntity(null, id));
            }
        } finally {
            fixture.delete();
        }
    }

    @Test
    public void failedStatusThenRedirectDoesNotDefineOutside() throws Exception {
        assertStatusThenRedirectDoesNotDefineOutside(404);
        assertStatusThenRedirectDoesNotDefineOutside(500);
    }

    private static void assertStatusThenRedirectDoesNotDefineOutside(int firstStatus) throws Exception {
        HttpServer allowed = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        HttpServer other = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            AtomicInteger allowedReads = new AtomicInteger();
            AtomicInteger outsideReads = new AtomicInteger();
            other.createContext("/other/schema.xsd", exchange -> {
                try (exchange) {
                    outsideReads.incrementAndGet();
                    byte[] content = schema("Outside", null).getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, content.length);
                    exchange.getResponseBody().write(content);
                }
            });
            allowed.createContext("/safe/sibling.xsd", exchange -> {
                try (exchange) {
                    if (allowedReads.incrementAndGet() == 1) {
                        exchange.sendResponseHeaders(firstStatus, -1);
                    } else {
                        String next = "http://127.0.0.1:" + other.getAddress().getPort() + "/other/schema.xsd";
                        exchange.getResponseHeaders().set("Location", next);
                        exchange.sendResponseHeaders(302, -1);
                    }
                }
            });
            other.start();
            allowed.start();
            String base = "http://127.0.0.1:" + allowed.getAddress().getPort() + "/safe/main.xsd";
            assertEquals(Set.of("Host"), includeHttp(base, "sibling.xsd"));
            assertEquals(0, outsideReads.get());
        } finally {
            allowed.stop(0);
            other.stop(0);
        }
    }

    @Test
    public void dotSegmentBaseWithSymlinkParentDefinesInsideSchema() throws Exception {
        Path top = Files.createTempDirectory("el-schema-linkparent");
        try {
            Path real = Files.createDirectory(top.resolve("real"));
            Path generate = Files.createDirectory(real.resolve("generate"));
            Files.writeString(generate.resolve("Cyclic2.xsd"), schema("Expected", null));
            Path linkParent = top.resolve("linkparent");
            try {
                Files.createSymbolicLink(linkParent, real);
            } catch (UnsupportedOperationException | IOException denied) {
                Assume.assumeNoException(denied);
            }
            String dirUri = linkParent.resolve("generate").toUri().toASCIIString();
            if (!dirUri.endsWith("/")) {
                dirUri = dirUri + "/";
            }
            String marker = "/generate/";
            int at = dirUri.lastIndexOf(marker);
            assertFalse(at < 0);
            String dottedBase = dirUri.substring(0, at) + "/./generate/";
            DefaultSchemaResolver resolver = new DefaultSchemaResolver();
            resolver.setBaseSchemaLocation(dottedBase);
            StreamSource source = new StreamSource(new StringReader(schema("Host", "Cyclic2.xsd")), dottedBase + "main.xsd");
            SDOXSDHelper helper = (SDOXSDHelper) new SDOHelperContext().getXSDHelper();
            Set<String> names = new TreeSet<>();
            for (Object type : helper.define(source, resolver)) {
                names.add(((Type) type).getName());
            }
            assertEquals(Set.of("Expected", "Host"), names);
        } finally {
            deleteTree(top);
        }
    }

    @Test
    public void rawQueryOnInDirectoryUrlDoesNotDefineOutside() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            AtomicInteger reads = new AtomicInteger();
            server.createContext("/safe/sibling.xsd", exchange -> {
                try (exchange) {
                    reads.incrementAndGet();
                    if (exchange.getRequestURI().getRawQuery() != null) {
                        byte[] content = schema("Outside", null).getBytes(StandardCharsets.UTF_8);
                        exchange.sendResponseHeaders(200, content.length);
                        exchange.getResponseBody().write(content);
                    } else {
                        exchange.sendResponseHeaders(404, -1);
                    }
                }
            });
            server.start();
            int port = server.getAddress().getPort();
            String base = "http://127.0.0.1:" + port + "/safe/main.xsd";
            assertEquals(Set.of("Host"), includeHttp(base, "sibling.xsd?x=1"));
            assertEquals(0, reads.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void fileQueryUnderBaseIsEmptyEntity() throws Exception {
        Fixture fixture = new Fixture();
        try {
            String directory = fixture.root.substring(0, fixture.root.lastIndexOf('/') + 1);
            String queried = directory + "good.xsd?x=1";
            DefaultSchemaResolver resolver = new DefaultSchemaResolver();
            resolver.setBaseSchemaLocation(directory);
            assertNull(resolver.resolveEntity(null, queried));
        } finally {
            fixture.delete();
        }
    }

    @Test
    public void callerSuppliedLocalhostFileDefinesRoot() throws Exception {
        Path top = Files.createTempDirectory("el-schema-localhost");
        try {
            Path file = Files.writeString(top.resolve("root.xsd"), schema("Root", null));
            String systemId = "file://localhost" + file.toUri().getRawPath();
            assertEquals(Set.of("Root"), definedTypes(new StreamSource(systemId), new DefaultSchemaResolver()));
        } finally {
            deleteTree(top);
        }
    }

    @Test
    public void callerSuppliedForeignFileAuthorityIsNotLocal() throws Exception {
        Path top = Files.createTempDirectory("el-schema-foreign");
        try {
            Path file = Files.writeString(top.resolve("root.xsd"), schema("Root", null));
            String systemId = "file://example.com" + file.toUri().getRawPath();
            try {
                Set<String> names = definedTypes(new StreamSource(systemId), new DefaultSchemaResolver());
                assertFalse(names.contains("Root"));
            } catch (RuntimeException rejected) {
                assertNotNull(rejected);
            }
        } finally {
            deleteTree(top);
        }
    }

    @Test
    public void httpIncludeOfSiblingDefinesExpected() throws Exception {
        assertHttpInclude("sibling.xsd", "sibling.xsd");
    }

    @Test
    public void httpIncludeKeepsUtf8Name() throws Exception {
        assertHttpInclude("caf%C3%A9.xsd", "caf\u00e9.xsd");
    }

    @Test
    public void httpIncludeKeepsLiteralPercentName() throws Exception {
        assertHttpInclude("order%2520item.xsd", "order%20item.xsd");
    }

    @Test
    public void jarIncludeKeepsLiteralPercentName() throws Exception {
        Path top = Files.createTempDirectory("el-schema-jar-pct");
        try {
            Path jar = top.resolve("schemas.jar");
            try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
                writeEntry(out, "schemas/order%20item.xsd", "Expected");
                writeEntry(out, "schemas/order item.xsd", "Different");
            }
            String base = "jar:" + jar.toUri().toASCIIString() + "!/schemas/root.xsd";
            DefaultSchemaResolver resolver = new DefaultSchemaResolver();
            resolver.setBaseSchemaLocation(base);
            StreamSource source = new StreamSource(new StringReader(schema("Root", "order%2520item.xsd")), base);
            assertEquals(Set.of("Root", "Expected"), definedTypes(source, resolver));
        } finally {
            deleteTree(top);
        }
    }

    @Test
    public void overlappingDefinitionsDoNotShareResolverState() throws Exception {
        Path top = Files.createTempDirectory("el-schema-overlap");
        try {
            String first = directoryRoot(top.resolve("first"), "First");
            String second = directoryRoot(top.resolve("second"), "Second");
            DefaultSchemaResolver resolver = new DefaultSchemaResolver();
            CountDownLatch reading = new CountDownLatch(1);
            CountDownLatch resume = new CountDownLatch(1);
            StringReader reader = new StringReader(schema("Root", "sibling.xsd")) {
                @Override
                public int read(char[] buf, int off, int len) throws IOException {
                    reading.countDown();
                    try {
                        if (!resume.await(15, TimeUnit.SECONDS)) {
                            throw new IOException("Timed out");
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IOException(ex);
                    }
                    return super.read(buf, off, len);
                }
            };
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                Future<Set<String>> result = executor.submit(
                        () -> definedTypes(new StreamSource(reader, first), resolver));
                assertTrue(reading.await(10, TimeUnit.SECONDS));
                assertEquals(Set.of("Root", "Second"), definedTypes(rootInclude(second), resolver));
                resume.countDown();
                assertEquals(Set.of("Root", "First"), result.get(10, TimeUnit.SECONDS));
            } finally {
                resume.countDown();
                executor.shutdownNow();
            }
        } finally {
            deleteTree(top);
        }
    }

    @Test
    public void symlinkInIntermediateDirectoryDoesNotDefineOutside() throws Exception {
        Fixture fixture = new Fixture();
        try {
            Path outsideDir = Files.createDirectory(fixture.top.resolve("outside-dir"));
            Files.writeString(outsideDir.resolve("child.xsd"), schema("Outside", null));
            try {
                Files.createSymbolicLink(fixture.safe.resolve("linked"), outsideDir);
            } catch (UnsupportedOperationException | IOException denied) {
                Assume.assumeNoException(denied);
            }
            assertEquals(Set.of("Host"), fixture.include(fixture.root, "linked/child.xsd"));
        } finally {
            fixture.delete();
        }
    }

    private static void assertHttpInclude(String location, String decodedName) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> requested = new AtomicReference<>();
        try {
            server.createContext("/", exchange -> {
                try (exchange) {
                    URI uri = exchange.getRequestURI();
                    requested.set(uri.getRawPath());
                    String path = uri.getPath();
                    String name;
                    if (path.equals("/schemas/" + decodedName)) {
                        name = "Expected";
                    } else if ("/schemas/order item.xsd".equals(path)) {
                        name = "Different";
                    } else {
                        exchange.sendResponseHeaders(404, -1);
                        return;
                    }
                    byte[] content = schema(name, null).getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/xml");
                    exchange.sendResponseHeaders(200, content.length);
                    exchange.getResponseBody().write(content);
                }
            });
            server.start();
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/schemas/root.xsd";
            DefaultSchemaResolver resolver = new DefaultSchemaResolver();
            resolver.setBaseSchemaLocation(base);
            StreamSource source = new StreamSource(new StringReader(schema("Root", location)), base);
            assertEquals("Requested " + requested.get(), Set.of("Root", "Expected"), definedTypes(source, resolver));
        } finally {
            server.stop(0);
        }
    }

    private static Set<String> definedTypes(Source source, SchemaResolver resolver) {
        SDOXSDHelper helper = (SDOXSDHelper) new SDOHelperContext().getXSDHelper();
        Set<String> names = new TreeSet<>();
        for (Object type : helper.define(source, resolver)) {
            names.add(((Type) type).getName());
        }
        return names;
    }

    private static String directoryRoot(Path dir, String type) throws IOException {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("sibling.xsd"), schema(type, null));
        return dir.resolve("root.xsd").toUri().toASCIIString();
    }

    private static StreamSource rootInclude(String systemId) {
        return new StreamSource(new StringReader(schema("Root", "sibling.xsd")), systemId);
    }

    private static void writeEntry(JarOutputStream out, String name, String type) throws IOException {
        out.putNextEntry(new JarEntry(name));
        out.write(schema(type, null).getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
    }

    private static Set<String> includeHttp(String base, String location) {
        DefaultSchemaResolver resolver = new DefaultSchemaResolver();
        resolver.setBaseSchemaLocation(base);
        StreamSource source = new StreamSource(new StringReader(schema("Host", location)), base);
        SDOXSDHelper helper = (SDOXSDHelper) new SDOHelperContext().getXSDHelper();
        Set<String> names = new TreeSet<>();
        for (Object type : helper.define(source, resolver)) {
            names.add(((Type) type).getName());
        }
        return names;
    }

    private static void deleteTree(Path top) throws IOException {
        if (top == null || !Files.exists(top)) {
            return;
        }
        List<Path> paths = new ArrayList<>();
        try (var walk = Files.walk(top)) {
            walk.forEach(paths::add);
        }
        for (int i = paths.size() - 1; i >= 0; i--) {
            try {
                Files.deleteIfExists(paths.get(i));
            } catch (IOException ex) {
                // Windows can keep a file open after the parser reads it.
            }
        }
    }

    private static String schema(String type, String include) {
        return "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema' targetNamespace='urn:review'>"
                + (include == null ? "" : "<xs:include schemaLocation='" + include + "'/>")
                + "<xs:complexType name='" + type + "'><xs:sequence>"
                + "<xs:element name='value' type='xs:string'/></xs:sequence></xs:complexType></xs:schema>";
    }

    private static final class Fixture {
        private final Path top;
        private final Path safe;
        private final String root;
        private final String jar;
        private final String jarRoot;

        private Fixture() throws IOException {
            top = Files.createTempDirectory("el-schema-compat");
            safe = Files.createDirectory(top.resolve("safe"));
            Files.createDirectory(safe.resolve("sub"));
            Files.writeString(safe.resolve("good.xsd"), schema("Expected", null));
            root = Files.writeString(safe.resolve("root.xsd"), schema("Root", null)).toUri().toASCIIString();

            Path archive = top.resolve("schemas.jar");
            try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(archive))) {
                entry(out, "types/root.xsd", "Root");
                entry(out, "types/good.xsd", "Expected");
                entry(out, "types/order item.xsd", "Expected");
                entry(out, "types/order#v1.xsd", "Expected");
                entry(out, "outside.xsd", "Outside");
            }
            jar = "jar:" + archive.toUri().toASCIIString() + "!/";
            jarRoot = jar + "types/root.xsd";
        }

        private Set<String> include(String base, String location) {
            StreamSource source = new StreamSource(new StringReader(schema("Host", location)), base);
            return define(source, base);
        }

        private Set<String> define(StreamSource source, String base) {
            DefaultSchemaResolver resolver = new DefaultSchemaResolver();
            resolver.setBaseSchemaLocation(base);
            SDOXSDHelper helper = (SDOXSDHelper) new SDOHelperContext().getXSDHelper();
            Set<String> names = new TreeSet<>();
            for (Object type : helper.define(source, resolver)) {
                names.add(((Type) type).getName());
            }
            return names;
        }

        private void delete() throws IOException {
            List<Path> paths = new ArrayList<>();
            try (var walk = Files.walk(top)) {
                walk.forEach(paths::add);
            }
            for (int i = paths.size() - 1; i >= 0; i--) {
                try {
                    Files.deleteIfExists(paths.get(i));
                } catch (IOException ex) {
                    // Windows can keep a jar open after the parser reads it.
                }
            }
        }

        private static void entry(JarOutputStream out, String name, String type) throws IOException {
            out.putNextEntry(new JarEntry(name));
            out.write(schema(type, null).getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
    }
}
