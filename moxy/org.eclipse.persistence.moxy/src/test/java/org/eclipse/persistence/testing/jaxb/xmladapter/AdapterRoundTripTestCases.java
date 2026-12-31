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
package org.eclipse.persistence.testing.jaxb.xmladapter;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.xml.XMLConstants;
import javax.xml.transform.Result;
import javax.xml.transform.Source;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.SchemaFactory;

import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.Marshaller;
import jakarta.xml.bind.SchemaOutputResolver;
import jakarta.xml.bind.annotation.adapters.XmlAdapter;

import org.eclipse.persistence.jaxb.JAXBContextFactory;

import org.xml.sax.SAXException;

import junit.framework.TestCase;

/**
 * Base class of tests which write an object, check the document against the generated schema and read it again.
 */
public abstract class AdapterRoundTripTestCases extends TestCase {

    protected AdapterRoundTripTestCases(String name) {
        super(name);
    }

    /**
     * Writes the object, asserts the document and its validity and returns the object read from it.
     */
    protected static <T> T roundTrip(String expected, T object, Class<?>... classes) throws Exception {
        return roundTrip(expected, object, Map.of(), classes);
    }

    @SuppressWarnings("unchecked")
    protected static <T> T roundTrip(String expected, T object, Map<String, Object> properties, Class<?>... classes) throws Exception {
        Class<?>[] allClasses = classes.length == 0 ? new Class<?>[] {object.getClass()} : classes;
        JAXBContext context = JAXBContextFactory.createContext(allClasses, properties);
        String xml = marshal(context, object);
        assertEquals(expected, xml);
        validate(context, xml);
        T copy = (T) context.createUnmarshaller().unmarshal(new StringReader(xml));
        assertEquals(expected, marshal(context, copy));
        return copy;
    }

    private static String marshal(JAXBContext context, Object object) throws JAXBException {
        StringWriter writer = new StringWriter();
        Marshaller marshaller = context.createMarshaller();
        marshaller.setProperty(Marshaller.JAXB_FRAGMENT, true);
        marshaller.marshal(object, writer);
        return writer.toString();
    }

    private static void validate(JAXBContext context, String xml) throws IOException, SAXException {
        Map<String, StringWriter> schemas = new LinkedHashMap<>();
        context.generateSchema(new SchemaOutputResolver() {
            @Override
            public Result createOutput(String namespace, String fileName) {
                StringWriter writer = new StringWriter();
                schemas.put(fileName, writer);
                StreamResult result = new StreamResult(writer);
                result.setSystemId(fileName);
                return result;
            }
        });
        // the schemas import each other by file name
        Path directory = Files.createTempDirectory("adapter-schema");
        try {
            for (Map.Entry<String, StringWriter> schema : schemas.entrySet()) {
                Files.writeString(directory.resolve(schema.getKey()), schema.getValue().toString());
            }
            Source[] sources = schemas.keySet().stream()
                    .map(fileName -> new StreamSource(directory.resolve(fileName).toFile()))
                    .toArray(Source[]::new);
            SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI).newSchema(sources).newValidator()
                    .validate(new StreamSource(new StringReader(xml)));
        } finally {
            for (String fileName : schemas.keySet()) {
                Files.deleteIfExists(directory.resolve(fileName));
            }
            Files.delete(directory);
        }
    }

    public static class PrefixAdapter extends XmlAdapter<String, String> {

        private static final String PREFIX = "wire-";

        @Override
        public String marshal(String value) {
            return value == null ? null : PREFIX + value;
        }

        @Override
        public String unmarshal(String value) {
            return value == null ? null : value.substring(PREFIX.length());
        }
    }
}
