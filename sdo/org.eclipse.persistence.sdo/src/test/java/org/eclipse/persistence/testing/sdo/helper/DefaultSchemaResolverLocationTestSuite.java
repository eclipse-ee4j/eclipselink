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

import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URI;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import javax.xml.transform.Source;
import javax.xml.transform.stream.StreamSource;

import org.eclipse.persistence.sdo.helper.DefaultSchemaResolver;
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
        DefaultSchemaResolver resolver = resolverWithBase(BASE);
        Source result = resolver.resolveSchema(source(BASE), "urn:test", "sibling.xsd");
        assertEquals(externalForm(new URI(BASE).resolve("sibling.xsd")), systemId(result));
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
        String location = "http://example.com/schemas/app/other.xsd";
        DefaultSchemaResolver resolver = resolverWithBase(BASE);
        Source result = resolver.resolveSchema(source(BASE), "urn:test", location);
        assertEquals(externalForm(new URI(location)), systemId(result));
    }

    @Test
    public void absoluteFileUrlUnderFileBaseIsAccepted() throws Exception {
        String base = "file:///C:/schemas/app/main.xsd";
        String location = "file:///C:/schemas/app/other.xsd";
        DefaultSchemaResolver resolver = resolverWithBase(base);
        Source result = resolver.resolveSchema(source(base), "urn:test", location);
        assertEquals(externalForm(new URI(location)), systemId(result));
    }

    @Test
    public void relativeResolvesAgainstSourceSystemIdWhenBaseUnset() throws Exception {
        DefaultSchemaResolver resolver = new DefaultSchemaResolver();
        Source result = resolver.resolveSchema(source(BASE), "urn:test", "nested/other.xsd");
        assertEquals(externalForm(new URI(BASE).resolve("nested/other.xsd")), systemId(result));
    }

    @Test
    public void parentEscapeAgainstSourceSystemIdIsRejected() {
        DefaultSchemaResolver resolver = new DefaultSchemaResolver();
        assertNull(resolver.resolveSchema(source(BASE), "urn:test", "../escape.xsd"));
    }

    @Test
    public void jarRelativeSiblingStaysInSameJar() throws Exception {
        DefaultSchemaResolver resolver = resolverWithBase(JAR_BASE);
        Source result = resolver.resolveSchema(source(JAR_BASE), "urn:test", "sibling.xsd");
        String expected = "jar:file:/C:/libs/schemas.jar!/types/sibling.xsd";
        assertEquals(externalForm(new URI(expected)), systemId(result));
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
        DefaultSchemaResolver resolver = new DefaultSchemaResolver();
        Source first = resolver.resolveSchema(source(BASE), "urn:test", "nested/Nested1.xsd");
        String firstId = externalForm(new URI(BASE).resolve("nested/Nested1.xsd"));
        assertEquals(firstId, systemId(first));
        Source second = resolver.resolveSchema(first, "urn:test", "Nested2.xsd");
        assertEquals(externalForm(new URI(firstId).resolve("Nested2.xsd")), systemId(second));
    }

    @Test
    public void dotSegmentsInBaseStayInsideNormalizedDirectory() throws Exception {
        String base = "http://example.com/./oracle/sdo/../sdo/testing/helper/xsdhelper/generate/";
        DefaultSchemaResolver resolver = resolverWithBase(base);
        Source result = resolver.resolveSchema(source(base), "urn:test", "Cyclic2.xsd");
        assertEquals(externalForm(new URI(base).resolve("Cyclic2.xsd")), systemId(result));
    }

    @Test
    public void resolveEntityDoesNotDeferOutsideLocations() throws Exception {
        DefaultSchemaResolver resolver = resolverWithBase(BASE);
        assertBlocked(resolver.resolveEntity("public", "http://127.0.0.1/"));
        assertBlocked(resolver.resolveEntity(null, "file:///"));
        assertBlocked(resolver.resolveEntity(null, "jar:file:/C:/other.jar!/evil.xsd"));
        assertBlocked(resolver.resolveEntity(null, "../escape.xsd"));
        assertBlocked(resolver.resolveEntity(null, "http://example.com/schemas/application/x.xsd"));
        assertNull(resolver.resolveEntity(null, null));
        assertNull(resolver.resolveEntity(null, "http://example.com/schemas/app/other.xsd"));

        InputSource sibling = resolver.resolveEntity(null, "sibling.xsd");
        assertNotNull(sibling);
        assertNull(sibling.getByteStream());
        assertEquals(externalForm(new URI(BASE).resolve("sibling.xsd")), sibling.getSystemId());

        DefaultSchemaResolver noBase = new DefaultSchemaResolver();
        assertBlocked(noBase.resolveEntity(null, "http://127.0.0.1/"));
        assertBlocked(noBase.resolveEntity(null, "file:///"));
        assertBlocked(noBase.resolveEntity(null, "file:///C:/schemas/root.xsd"));
        assertBlocked(noBase.resolveEntity(null, "jar:file:/C:/other.jar!/evil.xsd"));
        assertBlocked(noBase.resolveEntity(null, "../escape.xsd"));
        assertBlocked(noBase.resolveEntity(null, "sibling.xsd"));
    }

    @Test
    public void nestedFileIncludeUsesOriginalBase() throws Exception {
        String base = "file:///C:/schemas/root.xsd";
        DefaultSchemaResolver resolver = new DefaultSchemaResolver();
        Source child = resolver.resolveSchema(source(base), "urn:test", "sub/child.xsd");
        String childId = externalForm(new URI(base).resolve("sub/child.xsd"));
        assertEquals(childId, systemId(child));

        Source shared = resolver.resolveSchema(child, "urn:test", "../shared.xsd");
        assertEquals(externalForm(new URI(childId).resolve("../shared.xsd")), systemId(shared));

        Source sibling = resolver.resolveSchema(child, "urn:test", "sibling.xsd");
        assertEquals(externalForm(new URI(childId).resolve("sibling.xsd")), systemId(sibling));

        assertNull(resolver.resolveSchema(child, "urn:test", "../../outside.xsd"));
    }

    @Test
    public void nestedJarIncludeUsesOriginalBase() throws Exception {
        DefaultSchemaResolver resolver = new DefaultSchemaResolver();
        Source child = resolver.resolveSchema(source(JAR_BASE), "urn:test", "sub/child.xsd");
        String childId = externalForm(new URI("jar:file:/C:/libs/schemas.jar!/types/sub/child.xsd"));
        assertEquals(childId, systemId(child));

        Source shared = resolver.resolveSchema(child, "urn:test", "../shared.xsd");
        assertEquals(externalForm(new URI("jar:file:/C:/libs/schemas.jar!/types/shared.xsd")), systemId(shared));

        Source sibling = resolver.resolveSchema(child, "urn:test", "sibling.xsd");
        assertEquals(externalForm(new URI("jar:file:/C:/libs/schemas.jar!/types/sub/sibling.xsd")), systemId(sibling));

        assertNull(resolver.resolveSchema(child, "urn:test", "../../outside.xsd"));
        assertNull(resolver.resolveSchema(source(JAR_BASE), "urn:test", "%2e%2e/escape.xsd"));
    }

    @Test
    public void jarEncodedSpaceAndHashStayEscaped() throws Exception {
        DefaultSchemaResolver resolver = resolverWithBase(JAR_BASE);
        String spaceId = systemId(resolver.resolveSchema(source(JAR_BASE), "urn:test", "order%20item.xsd"));
        String hashId = systemId(resolver.resolveSchema(source(JAR_BASE), "urn:test", "order%23v1.xsd"));
        assertEquals(externalForm(new URI("jar:file:/C:/libs/schemas.jar!/types/order%20item.xsd")), spaceId);
        assertEquals(externalForm(new URI("jar:file:/C:/libs/schemas.jar!/types/order%23v1.xsd")), hashId);
        assertRoundTrip(spaceId);
        assertRoundTrip(hashId);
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
        if (result == null) {
            return null;
        }
        if (!(result instanceof StreamSource stream)) {
            throw new AssertionError("expected StreamSource, got " + result.getClass().getName());
        }
        if (stream.getInputStream() != null || stream.getReader() != null) {
            throw new AssertionError("resolver must not open the schema URL");
        }
        return stream.getSystemId();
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
        String id = systemId(resolver.resolveSchema(source(base), "urn:test", location));
        assertRoundTrip(id);
        URI uri = new URI(id);
        URLConnection connection = uri.toURL().openConnection();
        if (connection instanceof JarURLConnection jarConnection) {
            jarConnection.setUseCaches(false);
        }
        try (InputStream in = connection.getInputStream()) {
            assertEquals(body, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertTrue(rawJarEntry(uri).startsWith("types/"));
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
