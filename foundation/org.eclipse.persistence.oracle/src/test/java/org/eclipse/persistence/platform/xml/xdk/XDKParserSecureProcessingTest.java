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

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import oracle.xml.jaxp.JXDocumentBuilderFactory;
import org.eclipse.persistence.platform.xml.XMLParser;
import org.eclipse.persistence.platform.xml.XMLPlatformException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class XDKParserSecureProcessingTest {

    private static final String ENTITY_SECRET = "SECRET-VALUE";
    private static final String DTD_SECRET = "SECRET-DTD";
    private static final String SCHEMA_SECRET = "SCHEMA-SECRET";

    @TempDir
    Path tempDir;

    @Test
    void jdkFactoryRecordsSecureProcessingFlagsAndRejectsExternalAccess() throws Exception {
        RecordingFactory factory = new RecordingFactory();
        XDKParser.configureSecureProcessing(factory);
        factory.setNamespaceAware(true);

        assertEquals(Boolean.TRUE, factory.features.get(XMLConstants.FEATURE_SECURE_PROCESSING));
        assertEquals("", factory.attributes.get(XMLConstants.ACCESS_EXTERNAL_DTD));
        assertEquals("", factory.attributes.get(XMLConstants.ACCESS_EXTERNAL_SCHEMA));
        assertTrue(factory.delegate.getFeature(XMLConstants.FEATURE_SECURE_PROCESSING));
        assertEquals("", factory.delegate.getAttribute(XMLConstants.ACCESS_EXTERNAL_DTD));
        assertEquals("", factory.delegate.getAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA));

        Path entity = Files.writeString(tempDir.resolve("entity.txt"), ENTITY_SECRET);
        Path dtd = Files.writeString(tempDir.resolve("ext.dtd"),
                "<!ELEMENT a (#PCDATA)>\n<!ENTITY ext \"" + DTD_SECRET + "\">\n");
        Path schema = Files.writeString(tempDir.resolve("ext.xsd"),
                "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'>"
                        + "<xs:element name='a'>" + SCHEMA_SECRET + "</xs:element></xs:schema>");

        Document namespaced = parse(factory, "<a xmlns:p='urn:p'><p:b>ok</p:b></a>");
        Element child = (Element) namespaced.getDocumentElement().getFirstChild();
        assertEquals("b", child.getLocalName());
        assertEquals("urn:p", child.getNamespaceURI());
        assertEquals("ok", namespaced.getDocumentElement().getTextContent());

        String entityXml = "<!DOCTYPE a [<!ENTITY x SYSTEM \"" + entity.toUri() + "\">]><a>&x;</a>";
        assertExternalRejected(factory, entityXml, ENTITY_SECRET);

        String dtdXml = "<!DOCTYPE a SYSTEM \"" + dtd.toUri() + "\"><a>&ext;</a>";
        assertExternalRejected(factory, dtdXml, DTD_SECRET);

        factory.setValidating(true);
        factory.setAttribute("http://java.sun.com/xml/jaxp/properties/schemaLanguage",
                "http://www.w3.org/2001/XMLSchema");
        String schemaXml = "<a xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' "
                + "xsi:noNamespaceSchemaLocation='" + schema.toUri() + "'/>";
        assertExternalRejected(factory, schemaXml, SCHEMA_SECRET);
    }

    @Test
    void unsupportedFeatureFailsClosed() {
        RecordingFactory factory = new RecordingFactory();
        factory.rejectFeatures = true;
        assertThrows(IllegalStateException.class, () -> XDKParser.configureSecureProcessing(factory));
    }

    @Test
    void unsupportedAccessPropertyFailsClosed() {
        RecordingFactory factory = new RecordingFactory();
        factory.rejectAttributes = true;
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> XDKParser.configureSecureProcessing(factory));
        assertTrue(thrown.getCause() instanceof IllegalArgumentException);
    }

    @Test
    void xdkFactoryStaysUsableWhenAccessPropertiesAreUnsupported() throws Exception {
        JXDocumentBuilderFactory factory = new JXDocumentBuilderFactory();
        XDKParser.configureSecureProcessing(factory);
        assertTrue(factory.getFeature(XMLConstants.FEATURE_SECURE_PROCESSING));
    }

    @Test
    void xdkParserRejectsExternalEntityAndDtdAndParsesNamespaces(@TempDir Path dir) throws Exception {
        Path entity = Files.writeString(dir.resolve("entity.txt"), ENTITY_SECRET);
        Path dtd = Files.writeString(dir.resolve("ext.dtd"),
                "<!ELEMENT a (#PCDATA)>\n<!ENTITY ext \"" + DTD_SECRET + "\">\n");
        XDKParser parser = new XDKParser();
        parser.setErrorHandler(rethrowingHandler());

        Document namespaced = parser.parse(new InputSource(new StringReader(
                "<a xmlns:p='urn:p'><p:b>ok</p:b></a>")));
        Element child = (Element) namespaced.getDocumentElement().getFirstChild();
        assertEquals("b", child.getLocalName());
        assertEquals("urn:p", child.getNamespaceURI());
        assertEquals("ok", namespaced.getDocumentElement().getTextContent());

        String entityXml = "<!DOCTYPE a [<!ENTITY x SYSTEM \"" + entity.toUri() + "\">]><a>&x;</a>";
        XMLPlatformException entityFailure = assertThrows(XMLPlatformException.class,
                () -> parser.parse(new InputSource(new StringReader(entityXml))));
        assertFalse(String.valueOf(entityFailure).contains(ENTITY_SECRET));

        String dtdXml = "<!DOCTYPE a SYSTEM \"" + dtd.toUri() + "\"><a>&ext;</a>";
        XMLPlatformException dtdFailure = assertThrows(XMLPlatformException.class,
                () -> parser.parse(new InputSource(new StringReader(dtdXml))));
        assertFalse(String.valueOf(dtdFailure).contains(DTD_SECRET));
    }

    @Test
    void xdkSchemaValidationFailsClosedWithoutExternalSchemaRestriction() throws Exception {
        XDKParser parser = new XDKParser();
        assertThrows(IllegalStateException.class,
                () -> parser.setValidationMode(XMLParser.SCHEMA_VALIDATION));
        assertEquals(XMLParser.NONVALIDATING, parser.getValidationMode());

        assertThrows(IllegalStateException.class,
                () -> parser.setXMLSchema(tempDir.resolve("ext.xsd").toUri().toURL()));
        assertThrows(IllegalStateException.class,
                () -> parser.setXMLSchemas(new Object[] {tempDir.resolve("ext.xsd").toUri().toURL()}));
    }

    private static Document parse(RecordingFactory factory, String xml) throws Exception {
        DocumentBuilder builder = factory.newDocumentBuilder();
        builder.setErrorHandler(rethrowingHandler());
        return builder.parse(new InputSource(new StringReader(xml)));
    }

    private static void assertExternalRejected(RecordingFactory factory, String xml, String secret) {
        SAXException failure = assertThrows(SAXException.class, () -> parse(factory, xml));
        assertFalse(String.valueOf(failure).contains(secret));
    }

    private static ErrorHandler rethrowingHandler() {
        return new ErrorHandler() {
            @Override
            public void warning(SAXParseException exception) {
                // Warnings are not external-entity failures.
            }

            @Override
            public void error(SAXParseException exception) throws SAXException {
                throw exception;
            }

            @Override
            public void fatalError(SAXParseException exception) throws SAXException {
                throw exception;
            }
        };
    }

    /**
     * JDK factory that records the secure-processing calls and delegates parsing
     * to the platform factory. Attribute or feature rejection stands in for a
     * parser that does not implement a flag.
     */
    private static final class RecordingFactory extends DocumentBuilderFactory {
        // xmlparserv2 is the JAXP default on this classpath. Name the JDK
        // factory so the accessExternal properties are the JDK ones.
        private final DocumentBuilderFactory delegate = DocumentBuilderFactory.newInstance(
                "com.sun.org.apache.xerces.internal.jaxp.DocumentBuilderFactoryImpl",
                ClassLoader.getPlatformClassLoader());
        private final Map<String, Boolean> features = new LinkedHashMap<>();
        private final Map<String, Object> attributes = new LinkedHashMap<>();
        private boolean rejectFeatures;
        private boolean rejectAttributes;

        @Override
        public DocumentBuilder newDocumentBuilder() throws ParserConfigurationException {
            delegate.setNamespaceAware(isNamespaceAware());
            delegate.setValidating(isValidating());
            delegate.setIgnoringElementContentWhitespace(isIgnoringElementContentWhitespace());
            delegate.setExpandEntityReferences(isExpandEntityReferences());
            delegate.setIgnoringComments(isIgnoringComments());
            delegate.setCoalescing(isCoalescing());
            return delegate.newDocumentBuilder();
        }

        @Override
        public void setAttribute(String name, Object value) {
            if (rejectAttributes) {
                throw new IllegalArgumentException(name);
            }
            attributes.put(name, value);
            delegate.setAttribute(name, value);
        }

        @Override
        public Object getAttribute(String name) {
            return delegate.getAttribute(name);
        }

        @Override
        public void setFeature(String name, boolean value) throws ParserConfigurationException {
            if (rejectFeatures) {
                throw new ParserConfigurationException(name);
            }
            features.put(name, value);
            delegate.setFeature(name, value);
        }

        @Override
        public boolean getFeature(String name) throws ParserConfigurationException {
            return delegate.getFeature(name);
        }
    }
}
