/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
// Generated with the assistance of Claude Code (Anthropic)

// Contributors:
//     Oracle - initial API and implementation
//     12/11/2026-3.0 Doug Clarke
//       - Create StAX XMLInputFactory through XMLHelper
package org.eclipse.persistence.testing.moxy.unit.jaxb;

import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.Unmarshaller;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlValue;
import org.eclipse.persistence.jaxb.JAXBContext;
import org.eclipse.persistence.jaxb.JAXBContextFactory;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.xml.stream.XMLInputFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

public class JAXBUnmarshallerExternalEntitiesTestCase {
    private static final String EXTERNAL_CONTENT = "EXTERNAL_CONTENT";
    private static Path tempDir, entityFile, externalDtd;

    @XmlRootElement(name = "doc")
    public static class Doc { @XmlValue public String value; }

    @BeforeClass public static void setUp() throws IOException {
        tempDir = Files.createTempDirectory("moxy-external-entities");
        entityFile = Files.write(tempDir.resolve("entity.txt"), (EXTERNAL_CONTENT).getBytes(StandardCharsets.UTF_8));
        externalDtd = Files.write(tempDir.resolve("ext.dtd"), ("<!ENTITY ext \"" + EXTERNAL_CONTENT + "\">").getBytes(StandardCharsets.UTF_8));
    }
    @AfterClass public static void tearDown() throws IOException {
        Files.deleteIfExists(entityFile); Files.deleteIfExists(externalDtd); Files.deleteIfExists(tempDir);
    }
    private static String externalEntityDoc() {
        return "<?xml version=\"1.0\"?>" + "<!DOCTYPE doc [<!ENTITY external SYSTEM \"" + entityFile.toUri() + "\">]>" + "<doc>&external;</doc>";
    }
    private static String externalDtdDoc() {
        return "<?xml version=\"1.0\"?>" + "<!DOCTYPE doc SYSTEM \"" + externalDtd.toUri() + "\">" + "<doc>&ext;</doc>";
    }
    private static Unmarshaller createUnmarshaller() throws JAXBException {
        return JAXBContextFactory.createContext(new Class<?>[] {Doc.class}, null).createUnmarshaller();
    }
    private static void assertNotResolved(Unmarshaller u, String xml, boolean reader) {
        Doc doc;
        try {
            doc = (Doc) (reader ? u.unmarshal(new StringReader(xml)) : u.unmarshal(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))));
        } catch (JAXBException e) { return; }
        assertFalse("External content was resolved: " + doc.value, doc.value != null && doc.value.contains(EXTERNAL_CONTENT));
    }
    @Test public void testFactoryRestrictsExternalEntities() throws JAXBException {
        JAXBContext ctx = (JAXBContext) JAXBContextFactory.createContext(new Class<?>[] {Doc.class}, null);
        XMLInputFactory factory = ctx.getXMLInputFactory();
        assertNotNull(factory);
        boolean externalEntities = Boolean.TRUE.equals(factory.getProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES));
        boolean dtd = Boolean.TRUE.equals(factory.getProperty(XMLInputFactory.SUPPORT_DTD));
        assertFalse("External entities are enabled", externalEntities && dtd);
    }
    @Test public void testExternalEntityInputStream() throws JAXBException { assertNotResolved(createUnmarshaller(), externalEntityDoc(), false); }
    @Test public void testExternalEntityReader() throws JAXBException { assertNotResolved(createUnmarshaller(), externalEntityDoc(), true); }
    @Test public void testExternalDtdInputStream() throws JAXBException { assertNotResolved(createUnmarshaller(), externalDtdDoc(), false); }
    @Test public void testExternalDtdReader() throws JAXBException { assertNotResolved(createUnmarshaller(), externalDtdDoc(), true); }
    @Test public void testInternalEntityStillSupported() throws JAXBException {
        String xml = "<?xml version=\"1.0\"?>" + "<!DOCTYPE doc [<!ENTITY internal \"internal value\">]>" + "<doc>&internal;</doc>";
        Unmarshaller u = createUnmarshaller();
        Doc doc = (Doc) u.unmarshal(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        assertEquals("internal value", doc.value);
        doc = (Doc) u.unmarshal(new StringReader(xml));
        assertEquals("internal value", doc.value);
    }
}
