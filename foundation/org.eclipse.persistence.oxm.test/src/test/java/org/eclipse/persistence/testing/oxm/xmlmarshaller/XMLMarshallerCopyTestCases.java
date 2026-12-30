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
//     12/27/2026 - Doug Clarke
//       - #3186: OXM coverage formerly provided only by the SDO tests,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.testing.oxm.xmlmarshaller;

import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;

import javax.xml.XMLConstants;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;

import org.eclipse.persistence.oxm.CharacterEscapeHandler;
import org.eclipse.persistence.oxm.MediaType;
import org.eclipse.persistence.oxm.NamespacePrefixMapper;
import org.eclipse.persistence.oxm.XMLContext;
import org.eclipse.persistence.oxm.XMLMarshalListener;
import org.eclipse.persistence.oxm.XMLMarshaller;
import org.eclipse.persistence.oxm.XMLUnmarshalListener;
import org.eclipse.persistence.oxm.XMLUnmarshaller;
import org.eclipse.persistence.oxm.attachment.XMLAttachmentMarshaller;
import org.eclipse.persistence.oxm.attachment.XMLAttachmentUnmarshaller;
import org.eclipse.persistence.testing.oxm.OXTestCase;
import org.eclipse.persistence.testing.oxm.unmapped.DelegatingProject;
import org.eclipse.persistence.testing.oxm.unmapped.DelegatingUnmappedContentHandler;
import org.xml.sax.EntityResolver;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXParseException;

/**
 * XMLMarshaller.clone() and XMLUnmarshaller.clone() (and the copy constructors behind them)
 * keep the settings of the original and are independent of it afterwards.
 */
public class XMLMarshallerCopyTestCases extends OXTestCase {
    private static final String SCHEMA = "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'>"
            + "<xs:element name='employee'/></xs:schema>";

    private XMLContext context;

    public XMLMarshallerCopyTestCases(String name) {
        super(name);
    }

    @Override
    public void setUp() {
        context = new XMLContext(new XMLMarshallerTestProject());
    }

    private static Schema schema() throws Exception {
        return SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI).newSchema(new StreamSource(new StringReader(SCHEMA)));
    }

    private static Employee employee() {
        Employee employee = new Employee();
        employee.setID(7);
        EmailAddress email = new EmailAddress();
        email.setUserID("jane");
        email.setDomain("example.com");
        employee.setEmailAddress(email);
        return employee;
    }

    private static String marshal(XMLMarshaller marshaller, Object object) {
        StringWriter writer = new StringWriter();
        marshaller.marshal(object, writer);
        return writer.toString();
    }

    public void testMarshallerCloneKeepsSettings() throws Exception {
        XMLMarshaller original = context.createMarshaller();
        CharacterEscapeHandler escapeHandler = (buffer, start, length, isAttributeValue, out) -> out.write(buffer, start, length);
        XMLMarshalListener listener = new XMLMarshalListener() {
            @Override
            public void beforeMarshal(Object target) {
            }

            @Override
            public void afterMarshal(Object target) {
            }
        };
        NamespacePrefixMapper prefixMapper = new NamespacePrefixMapper() {
            @Override
            public String getPreferredPrefix(String namespaceUri, String suggestion, boolean requirePrefix) {
                return suggestion;
            }
        };
        ErrorHandler errorHandler = new ErrorHandler() {
            @Override
            public void warning(SAXParseException exception) {
            }

            @Override
            public void error(SAXParseException exception) {
            }

            @Override
            public void fatalError(SAXParseException exception) {
            }
        };
        XMLAttachmentMarshaller attachmentMarshaller = new TestAttachmentMarshaller();
        Schema schema = schema();

        original.setEncoding("ISO-8859-1");
        original.setFormattedOutput(false);
        original.setIndentString("\t");
        original.setFragment(true);
        original.setSchemaLocation("urn:example example.xsd");
        original.setNoNamespaceSchemaLocation("example.xsd");
        original.setXmlHeader("<!-- header -->");
        original.setAttributePrefix("@");
        original.setValueWrapper("val");
        original.setNamespaceSeparator(':');
        original.setReduceAnyArrays(true);
        original.setMarshalEmptyCollections(false);
        original.setWrapperAsCollectionName(true);
        original.setIncludeRoot(false);
        original.setMediaType(MediaType.APPLICATION_XML);
        original.setEqualUsingIdenity(false);
        original.setCharacterEscapeHandler(escapeHandler);
        original.setMarshalListener(listener);
        original.setNamespacePrefixMapper(prefixMapper);
        original.setErrorHandler(errorHandler);
        original.setAttachmentMarshaller(attachmentMarshaller);
        original.setSchema(schema);

        XMLMarshaller copy = original.clone();

        assertNotSame(original, copy);
        assertSame(XMLMarshaller.class, copy.getClass());
        assertSame(context, copy.getXMLContext());
        assertEquals("ISO-8859-1", copy.getEncoding());
        assertFalse(copy.isFormattedOutput());
        assertEquals("\t", copy.getIndentString());
        assertTrue(copy.isFragment());
        assertEquals("urn:example example.xsd", copy.getSchemaLocation());
        assertEquals("example.xsd", copy.getNoNamespaceSchemaLocation());
        assertEquals("<!-- header -->", copy.getXmlHeader());
        assertEquals("@", copy.getAttributePrefix());
        assertEquals("val", copy.getValueWrapper());
        assertEquals(':', copy.getNamespaceSeparator());
        assertTrue(copy.isReduceAnyArrays());
        assertFalse(copy.isMarshalEmptyCollections());
        assertTrue(copy.isWrapperAsCollectionName());
        assertSame(MediaType.APPLICATION_XML, copy.getMediaType());
        assertFalse(copy.isEqualUsingIdenity());
        assertSame(escapeHandler, copy.getCharacterEscapeHandler());
        assertSame(listener, copy.getMarshalListener());
        assertSame(prefixMapper, copy.getNamespacePrefixMapper());
        assertSame(errorHandler, copy.getErrorHandler());
        assertSame(attachmentMarshaller, copy.getAttachmentMarshaller());
        assertSame(schema, copy.getSchema());
    }

    public void testMarshallerCloneKeepsJsonMediaType() {
        XMLMarshaller original = context.createMarshaller();
        original.setMediaType(MediaType.APPLICATION_JSON);
        original.setAttributePrefix("@");
        original.setIncludeRoot(false);
        XMLMarshaller copy = original.clone();
        assertSame(MediaType.APPLICATION_JSON, copy.getMediaType());
        assertEquals("@", copy.getAttributePrefix());
        assertFalse(copy.isIncludeRoot());
    }

    public void testMarshallerCloneCopiesPropertiesIndependently() {
        XMLMarshaller original = context.createMarshaller();
        original.getProperties().put("key", "value");

        XMLMarshaller copy = original.clone();

        assertEquals("value", copy.getProperty("key"));
        copy.getProperties().put("key", "changed");
        assertEquals("value", original.getProperty("key"));
    }

    public void testMarshallerCloneKeepsFragmentWhenSwitchingToXml() {
        XMLMarshaller original = context.createMarshaller();
        original.setMediaType(MediaType.APPLICATION_JSON);
        original.setFragment(true);

        XMLMarshaller copy = original.clone();
        copy.setMediaType(MediaType.APPLICATION_XML);

        assertTrue(copy.isFragment());
    }

    public void testMarshallerCloneKeepsIncludeRootWhenSwitchingToJson() {
        XMLMarshaller original = context.createMarshaller();
        original.setMediaType(MediaType.APPLICATION_XML);
        original.setIncludeRoot(false);

        XMLMarshaller copy = original.clone();
        copy.setMediaType(MediaType.APPLICATION_JSON);

        assertFalse(copy.isIncludeRoot());
    }

    public void testMarshallerCloneOfDefaultsMarshalsTheSame() {
        XMLMarshaller original = context.createMarshaller();
        XMLMarshaller copy = original.clone();
        assertNull(copy.getSchema());
        assertNull(copy.getAttachmentMarshaller());
        assertEquals(original.isFormattedOutput(), copy.isFormattedOutput());
        assertEquals(original.getEncoding(), copy.getEncoding());
        assertEquals(original.getMediaType(), copy.getMediaType());
        assertEquals(marshal(original, employee()), marshal(copy, employee()));
    }

    public void testMarshallerCloneIsIndependent() {
        XMLMarshaller original = context.createMarshaller();
        original.setFormattedOutput(false);
        XMLMarshaller copy = original.clone();
        copy.setFormattedOutput(true);
        copy.setFragment(true);
        copy.setEncoding("UTF-16");
        assertFalse(original.isFormattedOutput());
        assertFalse(original.isFragment());
        assertEquals("UTF-8", original.getEncoding());
        String fromOriginal = marshal(original, employee());
        String fromCopy = marshal(copy, employee());
        assertTrue(fromOriginal, fromOriginal.startsWith("<?xml"));
        assertFalse(fromCopy, fromCopy.startsWith("<?xml"));
        assertTrue(fromCopy, fromCopy.contains("\n"));
    }

    public void testUnmarshallerCloneKeepsSettings() throws Exception {
        XMLUnmarshaller original = context.createUnmarshaller();
        EntityResolver entityResolver = (publicId, systemId) -> null;
        ErrorHandler errorHandler = new ErrorHandler() {
            @Override
            public void warning(SAXParseException exception) {
            }

            @Override
            public void error(SAXParseException exception) {
            }

            @Override
            public void fatalError(SAXParseException exception) {
            }
        };
        XMLUnmarshalListener listener = new XMLUnmarshalListener() {
            @Override
            public void beforeUnmarshal(Object target, Object parent) {
            }

            @Override
            public void afterUnmarshal(Object target, Object parent) {
            }
        };
        XMLAttachmentUnmarshaller attachmentUnmarshaller = new TestAttachmentUnmarshaller();
        Schema schema = schema();

        original.setValidationMode(XMLUnmarshaller.SCHEMA_VALIDATION);
        original.setUnmappedContentHandlerClass(DelegatingUnmappedContentHandler.class);
        original.setEntityResolver(entityResolver);
        original.setErrorHandler(errorHandler);
        original.setResultAlwaysXMLRoot(true);
        original.getProperties().put("key", "value");
        original.setUnmarshalListener(listener);
        original.setAttachmentUnmarshaller(attachmentUnmarshaller);
        original.setSchema(schema);

        XMLUnmarshaller copy = original.clone();

        assertNotSame(original, copy);
        assertSame(XMLUnmarshaller.class, copy.getClass());
        assertSame(context, copy.getXMLContext());
        assertEquals(XMLUnmarshaller.SCHEMA_VALIDATION, copy.getValidationMode());
        assertSame(DelegatingUnmappedContentHandler.class, copy.getUnmappedContentHandlerClass());
        assertSame(entityResolver, copy.getEntityResolver());
        assertSame(errorHandler, copy.getErrorHandler());
        assertTrue(copy.isResultAlwaysXMLRoot());
        assertEquals("value", copy.getProperty("key"));
        assertSame(listener, copy.getUnmarshalListener());
        assertSame(attachmentUnmarshaller, copy.getAttachmentUnmarshaller());
        assertSame(schema, copy.getSchema());
    }

    public void testUnmarshallerCloneIsIndependent() {
        XMLUnmarshaller original = context.createUnmarshaller();
        original.getProperties().put("key", "value");
        XMLUnmarshaller copy = original.clone();
        copy.getProperties().put("key", "changed");
        copy.getProperties().put("other", "x");
        copy.setResultAlwaysXMLRoot(true);
        copy.setValidationMode(XMLUnmarshaller.DTD_VALIDATION);
        assertEquals("value", original.getProperty("key"));
        assertNull(original.getProperty("other"));
        assertFalse(original.isResultAlwaysXMLRoot());
        assertEquals(XMLUnmarshaller.NONVALIDATING, original.getValidationMode());
    }

    public void testUnmarshallerCloneUnmarshals() {
        XMLMarshaller marshaller = context.createMarshaller();
        String xml = marshal(marshaller, employee());
        XMLUnmarshaller copy = context.createUnmarshaller().clone();
        assertEquals(employee(), copy.unmarshal(new StringReader(xml)));
    }

    /** A cloned unmarshaller creates its own unmapped content handlers. */
    public void testUnmarshallerCloneKeepsUnmappedContentHandler() {
        XMLUnmarshaller original = new XMLContext(new DelegatingProject()).createUnmarshaller();
        original.setUnmappedContentHandlerClass(DelegatingUnmappedContentHandler.class);
        XMLUnmarshaller copy = original.clone();
        DelegatingUnmappedContentHandler.reset();
        try {
            copy.unmarshal(new StringReader("<employee><first-name>Jane</first-name>"
                    + "<extension><a:address xmlns:a='urn:address'><a:street>1 Main</a:street></a:address></extension>"
                    + "<last-name>Doe</last-name></employee>"));
            assertEquals(1, DelegatingUnmappedContentHandler.OBJECTS.size());
        } finally {
            DelegatingUnmappedContentHandler.reset();
        }
    }

    private static final class TestAttachmentMarshaller implements XMLAttachmentMarshaller {
        @Override
        public String addMtomAttachment(jakarta.activation.DataHandler data, String elementName, String namespace) {
            return null;
        }

        @Override
        public String addSwaRefAttachment(jakarta.activation.DataHandler data) {
            return null;
        }

        @Override
        public String addMtomAttachment(byte[] data, int start, int length, String mimeType, String elementName, String namespace) {
            return null;
        }

        @Override
        public String addSwaRefAttachment(byte[] data, int start, int length) {
            return null;
        }

        @Override
        public boolean isXOPPackage() {
            return false;
        }
    }

    private static final class TestAttachmentUnmarshaller implements XMLAttachmentUnmarshaller {
        @Override
        public jakarta.activation.DataHandler getAttachmentAsDataHandler(String id) {
            return null;
        }

        @Override
        public byte[] getAttachmentAsByteArray(String id) {
            return null;
        }

        @Override
        public boolean isXOPPackage() {
            return false;
        }
    }
}
