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
package org.eclipse.persistence.testing.moxy.unit.jaxb.number;

import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigDecimal;

import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.MarshalException;
import jakarta.xml.bind.Marshaller;
import jakarta.xml.bind.annotation.XmlAttribute;
import jakarta.xml.bind.annotation.XmlRootElement;

import org.eclipse.persistence.jaxb.JAXBContextFactory;
import org.eclipse.persistence.jaxb.MarshallerProperties;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Properties of type Number, read from XML and written to XML and JSON.
 */
public class NumberMarshalTestCase {

    private static final String[] MEDIA_TYPES = {"application/xml", "application/json"};

    @XmlRootElement
    public static class Holder {
        @XmlAttribute
        public Number attribute;
        public Number element;
    }

    @Test
    public void testExactValue() throws Exception {
        for (String value : new String[] {"9007199254740993", "0.1", "-1000000000000000000000.5"}) {
            for (String mediaType : MEDIA_TYPES) {
                assertWritten(value, value, mediaType);
            }
        }
    }

    @Test
    public void testExponentIsWrittenOut() throws Exception {
        for (String mediaType : MEDIA_TYPES) {
            assertWritten("1E+400", "1" + "0".repeat(400), mediaType);
            assertWritten("1E-400", "0." + "0".repeat(399) + "1", mediaType);
            // only the zeros of the exponent count, not the digits of the value
            String digits = "7".repeat(1500);
            assertWritten(digits, digits, mediaType);
            assertWritten("0." + digits, "0." + digits, mediaType);
        }
    }

    /**
     * The short text of a huge exponent must not become a text that fills the memory.
     */
    @Test
    public void testHugeExponent() throws Exception {
        for (String mediaType : MEDIA_TYPES) {
            for (String value : new String[] {"1E+100000", "-1E+1000000000"}) {
                Holder holder = read(value);
                assertThrows(value, MarshalException.class, () -> write(holder, mediaType));
            }
            for (String value : new String[] {"1E-100000", "1E-1000000000"}) {
                assertWritten(value, "0", mediaType);
            }
        }
    }

    private static void assertWritten(String value, String expected, String mediaType) throws JAXBException {
        String written = write(read(value), mediaType);
        String content = mediaType.endsWith("xml") ? "attribute=\"" + expected + "\"><element>" + expected + "</element>"
                : "\"attribute\":" + expected + ",\"element\":" + expected + "}";
        assertTrue(written.length() < 5000 ? written : "length " + written.length(), written.contains(content));
    }

    private static Holder read(String value) throws JAXBException {
        Holder holder = (Holder) context().createUnmarshaller().unmarshal(new StringReader(
                "<holder attribute=\"" + value + "\"><element>" + value + "</element></holder>"));
        assertEquals(new BigDecimal(value), holder.attribute);
        assertEquals(new BigDecimal(value), holder.element);
        return holder;
    }

    private static String write(Holder holder, String mediaType) throws JAXBException {
        Marshaller marshaller = context().createMarshaller();
        marshaller.setProperty(MarshallerProperties.MEDIA_TYPE, mediaType);
        marshaller.setProperty(MarshallerProperties.JSON_ATTRIBUTE_PREFIX, null);
        StringWriter writer = new StringWriter();
        marshaller.marshal(holder, writer);
        return writer.toString();
    }

    private static JAXBContext context() throws JAXBException {
        return JAXBContextFactory.createContext(new Class<?>[] {Holder.class}, null);
    }
}
