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
import org.eclipse.persistence.internal.helper.XMLHelper;
import org.eclipse.persistence.jaxb.JAXBContext;
import org.eclipse.persistence.jaxb.JAXBContextFactory;
import org.eclipse.persistence.jaxb.UnmarshallerProperties;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.stream.EventFilter;
import javax.xml.stream.StreamFilter;
import javax.xml.stream.XMLEventReader;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLReporter;
import javax.xml.stream.XMLResolver;
import javax.xml.stream.XMLStreamReader;
import javax.xml.stream.util.XMLEventAllocator;
import javax.xml.transform.Source;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamSource;
import javax.xml.stream.XMLStreamException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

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
    private static Object unmarshal(Unmarshaller u, String xml, boolean reader) throws JAXBException {
        return reader ? u.unmarshal(new StringReader(xml)) : u.unmarshal(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }
    private static Throwable rootCause(Throwable t) {
        while (t.getCause() != null && t.getCause() != t) { t = t.getCause(); }
        return t;
    }
    /** StAX based parsing has to fail with the same exception type and the same parser message as the SAX based one. */
    private static void assertRejectedSameAsSax(String xml, boolean reader) throws JAXBException {
        JAXBException sax = assertThrows(JAXBException.class, () -> createUnmarshaller().unmarshal(new InputSource(new StringReader(xml))));
        JAXBException stax = assertThrows(JAXBException.class, () -> unmarshal(createUnmarshaller(), xml, reader));
        assertEquals(sax.getClass(), stax.getClass());
        String saxMessage = rootCause(sax).getMessage();
        String staxMessage = rootCause(stax).getMessage();
        if (XMLInputFactory.newInstance().getClass().getName().startsWith("com.sun.")) {
            // other StAX implementations have their own messages
            assertTrue("SAX: " + saxMessage + ", StAX: " + staxMessage, staxMessage.contains(saxMessage));
        }
        assertFalse("External content was resolved: " + staxMessage, staxMessage.contains(EXTERNAL_CONTENT));
    }
    @Test public void testFactoryRestrictsExternalEntities() throws JAXBException, XMLStreamException {
        JAXBContext ctx = (JAXBContext) JAXBContextFactory.createContext(new Class<?>[] {Doc.class}, null);
        XMLInputFactory factory = ctx.getXMLInputFactory();
        assertNotNull(factory);
        XMLStreamReader xmlStreamReader = factory.createXMLStreamReader(new StringReader(externalEntityDoc()));
        assertThrows(Exception.class, () -> { while (xmlStreamReader.hasNext()) { xmlStreamReader.next(); } });
    }
    @Test public void testExternalEntityInputStream() throws JAXBException { assertRejectedSameAsSax(externalEntityDoc(), false); }
    @Test public void testExternalEntityReader() throws JAXBException { assertRejectedSameAsSax(externalEntityDoc(), true); }
    @Test public void testExternalDtdInputStream() throws JAXBException { assertRejectedSameAsSax(externalDtdDoc(), false); }
    @Test public void testExternalDtdReader() throws JAXBException { assertRejectedSameAsSax(externalDtdDoc(), true); }
    @Test public void testExternalParameterEntity() throws JAXBException {
        String xml = "<?xml version=\"1.0\"?>" + "<!DOCTYPE doc [<!ENTITY % p SYSTEM \"" + externalDtd.toUri() + "\"> %p;]>" + "<doc>&ext;</doc>";
        assertRejectedSameAsSax(xml, false);
        assertRejectedSameAsSax(xml, true);
    }
    @Test public void testUnusedExternalEntity() throws JAXBException {
        String xml = externalEntityDoc().replace("&external;", "value");
        assertEquals("value", ((Doc) createUnmarshaller().unmarshal(new InputSource(new StringReader(xml)))).value);
        assertEquals("value", ((Doc) unmarshal(createUnmarshaller(), xml, false)).value);
        assertEquals("value", ((Doc) unmarshal(createUnmarshaller(), xml, true)).value);
    }
    @Test public void testSecureProcessingDisabled() throws JAXBException {
        for (boolean reader : new boolean[] {false, true}) {
            Unmarshaller u = createUnmarshaller();
            u.setProperty(UnmarshallerProperties.DISABLE_SECURE_PROCESSING, Boolean.TRUE);
            assertEquals(EXTERNAL_CONTENT, ((Doc) unmarshal(u, externalEntityDoc(), reader)).value);
        }
    }
    @Test public void testExplicitAccessExternalDTD() throws JAXBException {
        assumeTrue(XMLInputFactory.newInstance().isPropertySupported(XMLConstants.ACCESS_EXTERNAL_DTD));
        withAccessExternalDTD("file", () -> {
            for (String xml : new String[] {externalEntityDoc(), externalDtdDoc()}) {
                assertEquals(EXTERNAL_CONTENT, ((Doc) createUnmarshaller().unmarshal(new InputSource(new StringReader(xml)))).value);
                assertEquals(EXTERNAL_CONTENT, ((Doc) unmarshal(createUnmarshaller(), xml, false)).value);
                assertEquals(EXTERNAL_CONTENT, ((Doc) unmarshal(createUnmarshaller(), xml, true)).value);
            }
        });
        withAccessExternalDTD("http", () -> {
            assertRejectedSameAsSax(externalEntityDoc(), false);
            assertRejectedSameAsSax(externalDtdDoc(), true);
        });
    }
    /** Reads a document with secure processing disabled, enables it again and checks that the next read does not use the old parser. */
    private static void assertNotResolvedAfterEnabling(boolean reader, boolean source) throws JAXBException {
        Unmarshaller u = createUnmarshaller();
        u.setProperty(UnmarshallerProperties.DISABLE_SECURE_PROCESSING, Boolean.TRUE);
        String xml = "<doc>ok</doc>";
        Doc doc = (Doc) (reader ? u.unmarshal(new StringReader(xml)) : u.unmarshal(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))));
        assertEquals("ok", doc.value);
        u.setProperty(UnmarshallerProperties.DISABLE_SECURE_PROCESSING, Boolean.FALSE);
        assertEquals(Boolean.FALSE, u.getProperty(UnmarshallerProperties.DISABLE_SECURE_PROCESSING));
        assertThrows(JAXBException.class, () -> {
            if (source) { u.unmarshal(new StreamSource(new StringReader(externalEntityDoc()))); } else { u.unmarshal(new InputSource(new StringReader(externalEntityDoc()))); }
        });
        u.setProperty(UnmarshallerProperties.DISABLE_SECURE_PROCESSING, Boolean.TRUE);
        assertEquals(EXTERNAL_CONTENT, ((Doc) u.unmarshal(new InputSource(new StringReader(externalEntityDoc())))).value);
    }
    @Test public void testEnableSecureProcessingReaderToInputSource() throws JAXBException { assertNotResolvedAfterEnabling(true, false); }
    @Test public void testEnableSecureProcessingReaderToStreamSource() throws JAXBException { assertNotResolvedAfterEnabling(true, true); }
    @Test public void testEnableSecureProcessingInputStreamToInputSource() throws JAXBException { assertNotResolvedAfterEnabling(false, false); }
    @Test public void testEnableSecureProcessingInputStreamToStreamSource() throws JAXBException { assertNotResolvedAfterEnabling(false, true); }

    /** Same for a single input type, also when the property is set to the value it already has. */
    private static void assertSettingIsFollowed(Function<String, Source> input) throws JAXBException {
        Unmarshaller u = createUnmarshaller();
        for (int i = 0; i < 2; i++) {
            u.setProperty(UnmarshallerProperties.DISABLE_SECURE_PROCESSING, Boolean.TRUE);
            u.setProperty(UnmarshallerProperties.DISABLE_SECURE_PROCESSING, Boolean.TRUE);
            assertEquals(EXTERNAL_CONTENT, ((Doc) u.unmarshal(input.apply(externalEntityDoc()))).value);
            u.setProperty(UnmarshallerProperties.DISABLE_SECURE_PROCESSING, Boolean.FALSE);
            u.setProperty(UnmarshallerProperties.DISABLE_SECURE_PROCESSING, Boolean.FALSE);
            assertThrows(JAXBException.class, () -> u.unmarshal(input.apply(externalEntityDoc())));
        }
    }
    @Test public void testEnableSecureProcessingInputSource() throws JAXBException { assertSettingIsFollowed(xml -> new SAXSource(new InputSource(new StringReader(xml)))); }
    @Test public void testEnableSecureProcessingStreamSource() throws JAXBException { assertSettingIsFollowed(xml -> new StreamSource(new StringReader(xml))); }

    @Test public void testExplicitAccessExternalDTDDenied() throws JAXBException {
        withAccessExternalDTD("", () -> {
            for (boolean reader : new boolean[] {false, true}) {
                assertRejectedSameAsSax(externalDtdDoc(), reader);
                assertRejectedSameAsSax(externalEntityDoc(), reader);
            }
        });
    }
    @Test public void testAccessExternalDTDIsSetOnFactory() throws JAXBException {
        withTestFactory("", () -> {
            for (String value : new String[] {null, "", "file"}) {
                withAccessExternalDTD(value, () -> {
                    TestInputFactory factory = (TestInputFactory) XMLHelper.createXMLInputFactory(false);
                    assertEquals(value == null ? "" : value, factory.properties.get(XMLConstants.ACCESS_EXTERNAL_DTD));
                    assertFalse(factory.properties.containsKey(XMLInputFactory.SUPPORT_DTD));
                });
            }
            assertTrue(((TestInputFactory) XMLHelper.createXMLInputFactory(true)).properties.isEmpty());
        });
    }
    @Test public void testFactoryWithoutAccessExternalDTD() throws JAXBException {
        withTestFactory(XMLConstants.ACCESS_EXTERNAL_DTD, () -> {
            for (String value : new String[] {null, "", "file"}) {
                withAccessExternalDTD(value, () -> assertEquals(Boolean.FALSE,
                        ((TestInputFactory) XMLHelper.createXMLInputFactory(false)).properties.get(XMLInputFactory.SUPPORT_DTD)));
            }
        });
        withTestFactory(XMLConstants.ACCESS_EXTERNAL_DTD + " " + XMLInputFactory.SUPPORT_DTD, () -> {
            for (String value : new String[] {null, "", "file"}) {
                withAccessExternalDTD(value, () -> assertNull(XMLHelper.createXMLInputFactory(false)));
            }
        });
    }
    private interface Action { void run() throws JAXBException; }
    private static void withSystemProperty(String key, String value, Action action) throws JAXBException {
        String original = System.getProperty(key);
        try {
            if (value == null) { System.clearProperty(key); } else { System.setProperty(key, value); }
            action.run();
        } finally {
            if (original == null) { System.clearProperty(key); } else { System.setProperty(key, original); }
        }
    }
    private static void withAccessExternalDTD(String value, Action action) throws JAXBException {
        withSystemProperty("javax.xml.accessExternalDTD", value, action);
    }
    private static void withTestFactory(String unsupported, Action action) throws JAXBException {
        TestInputFactory.unsupported = unsupported;
        withSystemProperty("javax.xml.stream.XMLInputFactory", TestInputFactory.class.getName(), action);
    }
    /** Records the properties set on it and rejects the ones named in {@link #unsupported}. It cannot parse. */
    public static class TestInputFactory extends XMLInputFactory {
        static String unsupported = "";
        final Map<String, Object> properties = new HashMap<>();
        @Override public void setProperty(String name, Object value) {
            if (unsupported.contains(name)) { throw new IllegalArgumentException(name); }
            properties.put(name, value);
        }
        @Override public Object getProperty(String name) { return properties.get(name); }
        @Override public boolean isPropertySupported(String name) { return !unsupported.contains(name); }
        @Override public XMLStreamReader createXMLStreamReader(Reader reader) { throw new UnsupportedOperationException(); }
        @Override public XMLStreamReader createXMLStreamReader(Source source) { throw new UnsupportedOperationException(); }
        @Override public XMLStreamReader createXMLStreamReader(InputStream stream) { throw new UnsupportedOperationException(); }
        @Override public XMLStreamReader createXMLStreamReader(InputStream stream, String encoding) { throw new UnsupportedOperationException(); }
        @Override public XMLStreamReader createXMLStreamReader(String systemId, InputStream stream) { throw new UnsupportedOperationException(); }
        @Override public XMLStreamReader createXMLStreamReader(String systemId, Reader reader) { throw new UnsupportedOperationException(); }
        @Override public XMLEventReader createXMLEventReader(Reader reader) { throw new UnsupportedOperationException(); }
        @Override public XMLEventReader createXMLEventReader(String systemId, Reader reader) { throw new UnsupportedOperationException(); }
        @Override public XMLEventReader createXMLEventReader(XMLStreamReader reader) { throw new UnsupportedOperationException(); }
        @Override public XMLEventReader createXMLEventReader(Source source) { throw new UnsupportedOperationException(); }
        @Override public XMLEventReader createXMLEventReader(InputStream stream) { throw new UnsupportedOperationException(); }
        @Override public XMLEventReader createXMLEventReader(InputStream stream, String encoding) { throw new UnsupportedOperationException(); }
        @Override public XMLEventReader createXMLEventReader(String systemId, InputStream stream) { throw new UnsupportedOperationException(); }
        @Override public XMLStreamReader createFilteredReader(XMLStreamReader reader, StreamFilter filter) { throw new UnsupportedOperationException(); }
        @Override public XMLEventReader createFilteredReader(XMLEventReader reader, EventFilter filter) { throw new UnsupportedOperationException(); }
        @Override public XMLResolver getXMLResolver() { return null; }
        @Override public void setXMLResolver(XMLResolver resolver) { }
        @Override public XMLReporter getXMLReporter() { return null; }
        @Override public void setXMLReporter(XMLReporter reporter) { }
        @Override public void setEventAllocator(XMLEventAllocator allocator) { }
        @Override public XMLEventAllocator getEventAllocator() { return null; }
    }
    @Test public void testInternalEntityStillSupported() throws JAXBException {
        String xml = "<?xml version=\"1.0\"?>" + "<!DOCTYPE doc [<!ENTITY internal \"internal value\">]>" + "<doc>&internal;</doc>";
        JAXBContext ctx = (JAXBContext) JAXBContextFactory.createContext(new Class<?>[] {Doc.class}, null);
        assumeTrue("DTD processing is disabled for StAX implementations that do not support this property",
                ctx.getXMLInputFactory().isPropertySupported(XMLConstants.ACCESS_EXTERNAL_DTD));
        Unmarshaller u = createUnmarshaller();
        Doc doc = (Doc) u.unmarshal(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        assertEquals("internal value", doc.value);
        doc = (Doc) u.unmarshal(new StringReader(xml));
        assertEquals("internal value", doc.value);
    }
}
