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
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.SAXParserFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.sax.SAXSource;

import org.eclipse.persistence.mappings.xdb.DirectToXMLTypeMapping;
import org.eclipse.persistence.platform.xml.XMLParser;
import org.eclipse.persistence.platform.xml.XMLPlatform;
import org.eclipse.persistence.platform.xml.XMLPlatformFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.XMLFilterImpl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class XDKParserCompatibilityTest {
    private static final String ORACLE_DOCUMENT = "oracle.xml.parser.v2.XMLDocument";
    private final XDKPlatform platform = new XDKPlatform();

    @Test
    void normalFactoryParsesADocument() throws Exception {
        Document document = platform.newXMLParser().parse(new StringReader("<a/>"));
        assertEquals("a", document.getDocumentElement().getTagName());
    }

    @Test
    void featuresFactoryParsesADocument() throws Exception {
        Document document = platform.newXMLParser(Map.of()).parse(new StringReader("<a/>"));
        assertEquals("a", document.getDocumentElement().getTagName());
    }

    @Test
    void directToXmlTypeMappingConstructsOnTheXdkPlatform() {
        XMLPlatformFactory factory = XMLPlatformFactory.getInstance();
        Class<? extends XMLPlatform> previous = factory.getXMLPlatformClass();
        factory.setXMLPlatformClass(XDKPlatform.class);
        try {
            assertNotNull(new DirectToXMLTypeMapping());
        } finally {
            factory.setXMLPlatformClass(previous);
        }
    }

    @Test
    void domElementBecomesAnOracleDocument() throws Exception {
        Element child = (Element) jdkDocument().getDocumentElement().getFirstChild();
        Document parsed = platform.newXMLParser().parse(new DOMSource(child));
        assertEquals(ORACLE_DOCUMENT, parsed.getClass().getName());
        assertEquals("employee", parsed.getDocumentElement().getTagName());
        assertEquals("original", parsed.getDocumentElement().getTextContent());
    }

    @Test
    void domDocumentSupportsXdkXPath() throws Exception {
        Document parsed = platform.newXMLParser().parse(new DOMSource(jdkDocument()));
        assertEquals(ORACLE_DOCUMENT, parsed.getClass().getName());
        var employee = platform.selectSingleNodeAdvanced(parsed.getDocumentElement(), "employee", null);
        assertEquals("original", employee.getTextContent());
    }

    @Test
    void oracleElementDomSourceStaysAnOracleDocument() throws Exception {
        Document oracle = platform.newXMLParser().parse(new StringReader(
                "<staff><employee>original</employee></staff>"));
        Element child = (Element) oracle.getDocumentElement().getFirstChild();
        Document parsed = platform.newXMLParser().parse(new DOMSource(child));
        assertEquals(ORACLE_DOCUMENT, parsed.getClass().getName());
        assertEquals("employee", parsed.getDocumentElement().getTagName());
    }

    @Test
    void saxSourceHonorsTheApplicationReader() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        var parent = SAXParserFactory.newDefaultInstance().newSAXParser().getXMLReader();
        var filter = new XMLFilterImpl(parent) {
            @Override
            public void characters(char[] ch, int start, int length) throws SAXException {
                calls.incrementAndGet();
                super.characters("masked".toCharArray(), 0, 6);
            }
        };
        XMLParser parser = platform.newXMLParser();
        Document document = parser.parse(new SAXSource(filter, input()));
        assertTrue(calls.get() > 0, "The application XMLReader was ignored");
        assertEquals("masked", document.getDocumentElement().getTextContent());
    }

    @Test
    void inMemoryCatalogSuppliesTheDeclaredEntity() throws Exception {
        XMLParser parser = platform.newXMLParser();
        parser.setEntityResolver((publicId, systemId) -> {
            if (!"urn:local:catalog".equals(systemId)) {
                throw new SAXException("Unexpected identifier");
            }
            return new InputSource(new StringReader("<!ENTITY x 'local'>"));
        });
        Document document = parser.parse(new StringReader(
                "<!DOCTYPE a SYSTEM 'urn:local:catalog'><a>&x;</a>"));
        assertEquals("local", document.getDocumentElement().getTextContent());
    }

    private static InputSource input() {
        return new InputSource(new StringReader("<staff><employee>original</employee></staff>"));
    }

    private static Document jdkDocument() throws Exception {
        return DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder().parse(input());
    }
}
