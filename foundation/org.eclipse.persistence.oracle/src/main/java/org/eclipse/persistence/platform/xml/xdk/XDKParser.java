/*
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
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
//     Oracle - initial API and implementation from Oracle TopLink
package org.eclipse.persistence.platform.xml.xdk;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.net.URL;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.Source;
import javax.xml.transform.dom.DOMResult;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;

import org.w3c.dom.Document;
import org.xml.sax.EntityResolver;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

import oracle.xml.jaxp.JXDocumentBuilderFactory;

import org.eclipse.persistence.internal.helper.XMLHelper;
import org.eclipse.persistence.platform.xml.XMLParser;
import org.eclipse.persistence.platform.xml.XMLPlatformException;

/**
 * <p><b>Purpose</b>:  An implementation of XMLParser using Oracle XDK APIs.</p>
 */
public class XDKParser implements XMLParser {
    private static final String SCHEMA_LANGUAGE = "http://java.sun.com/xml/jaxp/properties/schemaLanguage";
    private static final String XML_SCHEMA = "http://www.w3.org/2001/XMLSchema";
    private static final String JAXP_SCHEMA_SOURCE = "http://java.sun.com/xml/jaxp/properties/schemaSource";

    private final DocumentBuilderFactory documentBuilderFactory;
    private final XdkExternalResolver externalResolver;
    private ErrorHandler errorHandler;

    public XDKParser() {
        documentBuilderFactory = new JXDocumentBuilderFactory();
        try {
            documentBuilderFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException(e);
        }
        externalResolver = new XdkExternalResolver();
        documentBuilderFactory.setNamespaceAware(true);
        documentBuilderFactory.setIgnoringElementContentWhitespace(true);
        if (XMLHelper.restrictExternalDtdAccess(false)) {
            try {
                documentBuilderFactory.setFeature("http://xml.org/sax/features/external-general-entities", false);
                documentBuilderFactory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            } catch (ParserConfigurationException ex) {
                // JXDocumentBuilderFactory rejects some JAXP features.
            }
        }
    }

    @Override
    public void setNamespaceAware(boolean isNamespaceAware) {
        documentBuilderFactory.setNamespaceAware(isNamespaceAware);
    }

    @Override
    public void setWhitespacePreserving(boolean isWhitespacePreserving) {
        documentBuilderFactory.setIgnoringElementContentWhitespace(!isWhitespacePreserving);
    }

    @Override
    public int getValidationMode() {
        if (!documentBuilderFactory.isValidating()) {
            return XMLParser.NONVALIDATING;
        }

        try {
            if (null == documentBuilderFactory.getAttribute(SCHEMA_LANGUAGE)) {
                return XMLParser.DTD_VALIDATION;
            }
        } catch (IllegalArgumentException e) {
            return XMLParser.DTD_VALIDATION;
        }

        return XMLParser.SCHEMA_VALIDATION;
    }

    @Override
    public void setValidationMode(int validationMode) {
        switch (validationMode) {
            case XMLParser.NONVALIDATING: {
                documentBuilderFactory.setValidating(false);
                return;
            }
            case XMLParser.DTD_VALIDATION: {
                documentBuilderFactory.setValidating(true);
                return;
            }
            case XMLParser.SCHEMA_VALIDATION: {
                try {
                    documentBuilderFactory.setAttribute(SCHEMA_LANGUAGE, XML_SCHEMA);
                } catch (IllegalArgumentException e) {
                    // This parser does not support XML Schema validation so leave it as
                    // a non-validating parser.
                    return;
                }
                documentBuilderFactory.setValidating(true);
                return;
            }
            default:
                return;
        }
    }

    @Override
    public EntityResolver getEntityResolver() {
        return externalResolver.getApplication();
    }

    @Override
    public void setEntityResolver(EntityResolver entityResolver) {
        externalResolver.setApplication(entityResolver);
    }

    @Override
    public ErrorHandler getErrorHandler() {
        return errorHandler;
    }

    @Override
    public void setErrorHandler(ErrorHandler errorHandler) {
        this.errorHandler = errorHandler;
    }

    @Override
    public void setXMLSchema(URL url) throws XMLPlatformException {
        if (null == url) {
            return;
        }
        externalResolver.replaceAllowed(new Object[] { url });
        try {
            documentBuilderFactory.setAttribute(SCHEMA_LANGUAGE, XML_SCHEMA);
            documentBuilderFactory.setAttribute(JAXP_SCHEMA_SOURCE, url.toString());
        } catch (IllegalArgumentException e) {
            // The attribute isn't supported so do nothing
        } catch (Exception e) {
            XMLPlatformException.xmlPlatformErrorResolvingXMLSchema(url, e);
        }
    }

    @Override
    public void setXMLSchemas(Object[] schemas) throws XMLPlatformException {
        if ((null == schemas) || (schemas.length == 0)) {
            return;
        }
        externalResolver.replaceAllowed(schemas);
        try {
            documentBuilderFactory.setAttribute(SCHEMA_LANGUAGE, XML_SCHEMA);
            documentBuilderFactory.setAttribute(JAXP_SCHEMA_SOURCE, schemas);
        } catch (IllegalArgumentException e) {
            // The attribute isn't supported so do nothing
        } catch (Exception e) {
            XMLPlatformException.xmlPlatformErrorResolvingXMLSchemas(schemas, e);
        }
    }

    @Override
    public Document parse(InputSource inputSource) throws XMLPlatformException {
        try {
            return getDocumentBuilder().parse(inputSource);
        } catch (SAXException | IOException e) {
            throw XMLPlatformException.xmlPlatformParseException(e);
        }
    }

    @Override
    public Document parse(File file) throws XMLPlatformException {
        try {
            return getDocumentBuilder().parse(file);
        } catch (SAXParseException e) {
            throw XMLPlatformException.xmlPlatformSAXParseException(e);
        } catch (SAXException e) {
            throw XMLPlatformException.xmlPlatformParseException(e);
        } catch (IOException e) {
            throw XMLPlatformException.xmlPlatformFileNotFoundException(file, e);
        }
    }

    @Override
    public Document parse(InputStream inputStream) throws XMLPlatformException {
        try {
            return getDocumentBuilder().parse(inputStream);
        } catch (SAXParseException e) {
            throw XMLPlatformException.xmlPlatformSAXParseException(e);
        } catch (SAXException | IOException e) {
            throw XMLPlatformException.xmlPlatformParseException(e);
        }
    }

    @Override
    public Document parse(Reader reader) throws XMLPlatformException {
        InputSource inputSource = new InputSource(reader);
        return parse(inputSource);
    }

    @Override
    public Document parse(Source source) throws XMLPlatformException {
        if (source instanceof DOMSource || hasXmlReader(source)) {
            return transform(source);
        }
        if (source instanceof StreamSource) {
            InputSource input = toInputSource((StreamSource) source);
            if (input.getByteStream() != null || input.getCharacterStream() != null || input.getSystemId() != null) {
                return parse(input);
            }
        } else if (source instanceof SAXSource) {
            InputSource input = ((SAXSource) source).getInputSource();
            if (input != null) {
                return parse(input);
            }
        }
        return transform(source);
    }

    @Override
    public Document parse(URL url) throws XMLPlatformException {
        InputStream inputStream = null;
        try {
            inputStream = url.openStream();
        } catch (IOException e) {
            throw XMLPlatformException.xmlPlatformParseException(e);
        }

        boolean hasThrownException = false;
        try {
            return parse(inputStream);
        } catch (RuntimeException e) {
            hasThrownException = true;
            throw e;
        } finally {
            try {
                inputStream.close();
            } catch (IOException e) {
                if (!hasThrownException) {
                    throw XMLPlatformException.xmlPlatformParseException(e);
                }
            }
        }
    }

    private DocumentBuilder getDocumentBuilder() {
        try {
            DocumentBuilder documentBuilder = documentBuilderFactory.newDocumentBuilder();
            // Never pass null. A null resolver clears the handler XDK uses and the
            // next external entity fails with NullPointerException.
            documentBuilder.setEntityResolver(externalResolver);
            documentBuilder.setErrorHandler(errorHandler);
            return documentBuilder;
        } catch (ParserConfigurationException e) {
            throw XMLPlatformException.xmlPlatformParseException(e);
        }
    }

    private static boolean hasXmlReader(Source source) {
        return source instanceof SAXSource && ((SAXSource) source).getXMLReader() != null;
    }

    private static InputSource toInputSource(StreamSource stream) {
        InputSource input = new InputSource();
        input.setPublicId(stream.getPublicId());
        input.setSystemId(stream.getSystemId());
        input.setByteStream(stream.getInputStream());
        input.setCharacterStream(stream.getReader());
        return input;
    }

    private static Document transform(Source source) throws XMLPlatformException {
        XDKTransformer xformer = new XDKTransformer();
        DOMResult domResult = new DOMResult();
        xformer.transform(source, domResult);
        return (Document) domResult.getNode();
    }

    @Override
    public void setXMLSchema(Schema schema) {
        // newSchema() with no arguments resolves xsi:schemaLocation itself and
        // does not call this parser's entity resolver. Install a secure empty
        // schema so validation still runs and external schema access is denied.
        if (schema != null && usesDocumentSchemaHints(schema)) {
            documentBuilderFactory.setSchema(newSecureEmptySchema());
            return;
        }
        documentBuilderFactory.setSchema(schema);
    }

    @Override
    public Schema getXMLSchema() {
        return documentBuilderFactory.getSchema();
    }

    private static Schema newSecureEmptySchema() {
        try {
            SchemaFactory factory = SchemaFactory.newDefaultInstance();
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            return factory.newSchema();
        } catch (SAXException e) {
            throw new IllegalStateException("Unable to create a secure empty XML Schema", e);
        }
    }

    private static boolean usesDocumentSchemaHints(Schema schema) {
        String name = schema.getClass().getName();
        if (name.endsWith(".WeakReferenceXMLSchema")) {
            return true;
        }
        if (!"oracle.xml.parser.schema.JXSchema".equals(name)) {
            return false;
        }
        try {
            return schema.getClass().getMethod("getXMLSchema").invoke(schema) == null;
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }
}
