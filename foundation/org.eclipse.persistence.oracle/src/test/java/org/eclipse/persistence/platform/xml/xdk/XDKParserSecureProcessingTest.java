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

import java.io.InputStream;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;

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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class XDKParserSecureProcessingTest {

    private static final String ENTITY_SECRET = "SECRET-VALUE";
    private static final String DTD_SECRET = "SECRET-DTD";
    private static final String DENIED = "external entity is not allowed";

    @TempDir
    Path tempDir;

    @Test
    void jdkFactoryRecordsSecureProcessingFlags() {
        RecordingFactory factory = new RecordingFactory();
        XDKParser.configureSecureProcessing(factory);

        assertEquals(Boolean.TRUE, factory.features.get(XMLConstants.FEATURE_SECURE_PROCESSING));
        assertEquals("", factory.attributes.get(XMLConstants.ACCESS_EXTERNAL_DTD));
        assertEquals("", factory.attributes.get(XMLConstants.ACCESS_EXTERNAL_SCHEMA));
        assertFalse(factory.attributes.containsKey(
                "http://www.oracle.com/xml/jaxp/properties/entityExpansionLimit"));
    }

    @Test
    void twoInternalEntitiesStillParse() throws Exception {
        XDKParser parser = newParser();
        Document document = parser.parse(new InputSource(new StringReader(
                "<!DOCTYPE a [<!ENTITY x 'one'><!ENTITY y 'two'>]><a>&x;&y;</a>")));
        assertEquals("onetwo", document.getDocumentElement().getTextContent());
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
    void xdkParserIsNotUsableWhenAccessPropertiesAreUnsupported() {
        JXDocumentBuilderFactory factory = new JXDocumentBuilderFactory();
        IllegalStateException fromFactory = assertThrows(IllegalStateException.class,
                () -> XDKParser.configureSecureProcessing(factory));
        assertTrue(fromFactory.getCause() instanceof IllegalArgumentException);
        assertThrows(IllegalStateException.class, XDKParser::new);
    }

    @Test
    void xdkParserRejectsExternalEntityAndDtdAndParsesNamespaces(@TempDir Path dir) throws Exception {
        Path entity = Files.writeString(dir.resolve("entity.txt"), ENTITY_SECRET);
        Path dtd = Files.writeString(dir.resolve("ext.dtd"),
                "<!ELEMENT a (#PCDATA)>\n<!ENTITY ext \"" + DTD_SECRET + "\">\n");
        XDKParser parser = newParser();

        Document namespaced = parser.parse(new InputSource(new StringReader(
                "<a xmlns:p='urn:p'><p:b>ok</p:b></a>")));
        Element child = (Element) namespaced.getDocumentElement().getFirstChild();
        assertEquals("b", child.getLocalName());
        assertEquals("urn:p", child.getNamespaceURI());
        assertEquals("ok", namespaced.getDocumentElement().getTextContent());

        String entityXml = "<!DOCTYPE a [<!ENTITY x SYSTEM \"" + entity.toUri() + "\">]><a>&x;</a>";
        assertDenied(parser, new InputSource(new StringReader(entityXml)), ENTITY_SECRET);

        String dtdXml = "<!DOCTYPE a SYSTEM \"" + dtd.toUri() + "\"><a>&ext;</a>";
        assertDenied(parser, new InputSource(new StringReader(dtdXml)), DTD_SECRET);
    }

    @Test
    void parseSourceUsesSecuredBuilder(@TempDir Path dir) throws Exception {
        Path entity = Files.writeString(dir.resolve("entity.txt"), ENTITY_SECRET);
        XDKParser parser = newParser();
        Document namespaced = parser.parse(new StreamSource(new StringReader(
                "<a xmlns:p='urn:p'><p:b>ok</p:b></a>")));
        assertEquals("b", ((Element) namespaced.getDocumentElement().getFirstChild()).getLocalName());

        String entityXml = "<!DOCTYPE a [<!ENTITY x SYSTEM \"" + entity.toUri() + "\">]><a>&x;</a>";
        XMLPlatformException failure = assertThrows(XMLPlatformException.class,
                () -> parser.parse(new StreamSource(new StringReader(entityXml))));
        assertTrue(messages(failure).contains(DENIED));
        assertFalse(messages(failure).contains(ENTITY_SECRET));
    }

    @Test
    void nullResolverAndFileOpeningResolverDoNotFetch(@TempDir Path dir) throws Exception {
        Path entity = Files.writeString(dir.resolve("entity.txt"), ENTITY_SECRET);
        String entityXml = "<!DOCTYPE a [<!ENTITY x SYSTEM \"" + entity.toUri() + "\">]><a>&x;</a>";

        XDKParser nullResolver = newParser();
        nullResolver.setEntityResolver((publicId, systemId) -> null);
        assertDenied(nullResolver, new InputSource(new StringReader(entityXml)), ENTITY_SECRET);

        AtomicBoolean opened = new AtomicBoolean();
        XDKParser openingResolver = newParser();
        openingResolver.setEntityResolver((publicId, systemId) -> {
            opened.set(true);
            InputStream stream = Files.newInputStream(entity);
            return new InputSource(stream);
        });
        assertDenied(openingResolver, new InputSource(new StringReader(entityXml)), ENTITY_SECRET);
        assertTrue(opened.get());
    }

    @Test
    void setXmlSchemaUsesExternalSchemaDenial() throws Exception {
        Schema schema = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI).newSchema();
        XDKParser parser = newParser();
        parser.setXMLSchema(schema);
        assertSame(schema, parser.getXMLSchema());

        RecordingFactory factory = new RecordingFactory();
        XDKParser denied = new XDKParser(factory);
        factory.hiddenAttribute = XMLConstants.ACCESS_EXTERNAL_SCHEMA;
        assertThrows(IllegalStateException.class, () -> denied.setXMLSchema(schema));
        assertNull(denied.getXMLSchema());
        assertThrows(IllegalStateException.class,
                () -> denied.setXMLSchema(tempDir.resolve("ext.xsd").toUri().toURL()));
        assertThrows(IllegalStateException.class,
                () -> denied.setXMLSchemas(new Object[] {tempDir.resolve("ext.xsd").toUri().toURL()}));
    }

    @Test
    void schemaValidationFailureLeavesPreviousMode() {
        RecordingFactory factory = new RecordingFactory();
        XDKParser parser = new XDKParser(factory);
        assertEquals(XMLParser.NONVALIDATING, parser.getValidationMode());
        factory.hiddenAttribute = XMLConstants.ACCESS_EXTERNAL_SCHEMA;
        assertThrows(IllegalStateException.class,
                () -> parser.setValidationMode(XMLParser.SCHEMA_VALIDATION));
        assertEquals(XMLParser.NONVALIDATING, parser.getValidationMode());
        factory.hiddenAttribute = null;
        parser.setValidationMode(XMLParser.DTD_VALIDATION);
        assertEquals(XMLParser.DTD_VALIDATION, parser.getValidationMode());
    }

    private static XDKParser newParser() {
        return new XDKParser(jdkDocumentBuilderFactory());
    }

    private static DocumentBuilderFactory jdkDocumentBuilderFactory() {
        return DocumentBuilderFactory.newInstance(
                "com.sun.org.apache.xerces.internal.jaxp.DocumentBuilderFactoryImpl",
                ClassLoader.getPlatformClassLoader());
    }

    private static void assertDenied(XDKParser parser, InputSource source, String secret) {
        parser.setErrorHandler(rethrowingHandler());
        XMLPlatformException failure = assertThrows(XMLPlatformException.class, () -> parser.parse(source));
        String text = messages(failure);
        assertTrue(text.contains(DENIED), text);
        assertFalse(text.contains(secret), text);
    }

    private static String messages(Throwable failure) {
        StringBuilder text = new StringBuilder();
        Throwable current = failure;
        while (current != null) {
            text.append(current).append('\n');
            if (current instanceof XMLPlatformException) {
                text.append(((XMLPlatformException) current).getInternalException()).append('\n');
            }
            Throwable cause = current.getCause();
            current = cause == current ? null : cause;
        }
        return text.toString();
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
     * JDK factory that records secure-processing calls. xmlparserv2 is the JAXP
     * default on this classpath, so the delegate is the JDK implementation.
     */
    private static final class RecordingFactory extends DocumentBuilderFactory {
        private final DocumentBuilderFactory delegate = jdkDocumentBuilderFactory();
        private final Map<String, Boolean> features = new LinkedHashMap<>();
        private final Map<String, Object> attributes = new LinkedHashMap<>();
        private boolean rejectFeatures;
        private boolean rejectAttributes;
        private String hiddenAttribute;
        private Schema schema;

        @Override
        public void setSchema(Schema schema) {
            this.schema = schema;
        }

        @Override
        public Schema getSchema() {
            return schema;
        }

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
            if (name.equals(hiddenAttribute)) {
                throw new IllegalArgumentException(name);
            }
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
