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
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import javax.xml.transform.stream.StreamSource;

import commonj.sdo.Type;
import org.eclipse.persistence.sdo.helper.DefaultSchemaResolver;
import org.eclipse.persistence.sdo.helper.SDOHelperContext;
import org.eclipse.persistence.sdo.helper.SDOXSDHelper;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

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
            }
            jarRoot = "jar:" + archive.toUri().toASCIIString() + "!/types/root.xsd";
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
