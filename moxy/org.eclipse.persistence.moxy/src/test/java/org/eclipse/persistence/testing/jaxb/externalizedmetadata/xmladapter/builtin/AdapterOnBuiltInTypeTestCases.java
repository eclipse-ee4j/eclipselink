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
package org.eclipse.persistence.testing.jaxb.externalizedmetadata.xmladapter.builtin;

import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.xml.transform.Source;
import javax.xml.transform.stream.StreamSource;

import org.eclipse.persistence.jaxb.JAXBContextFactory;
import org.eclipse.persistence.jaxb.JAXBContextProperties;
import org.eclipse.persistence.jaxb.metadata.MetadataSource;
import org.eclipse.persistence.jaxb.metadata.MetadataSourceAdapter;
import org.eclipse.persistence.jaxb.xmlmodel.JavaType;
import org.eclipse.persistence.jaxb.xmlmodel.XmlBindings;
import org.eclipse.persistence.jaxb.xmlmodel.XmlJavaTypeAdapter;
import org.eclipse.persistence.testing.jaxb.JAXBWithJSONTestCases;

/**
 * Class level adapters in a bindings file for types of the JDK, which can't be annotated.
 */
public class AdapterOnBuiltInTypeTestCases extends JAXBWithJSONTestCases {

    private static final String PACKAGE = "org.eclipse.persistence.testing.jaxb.externalizedmetadata.xmladapter.builtin";
    private static final String PATH = "org/eclipse/persistence/testing/jaxb/externalizedmetadata/xmladapter/builtin/";

    public AdapterOnBuiltInTypeTestCases(String name) throws Exception {
        super(name);
        setClasses(new Class<?>[] {Payment.class});
        setControlDocument(PATH + "payment.xml");
        setControlJSON(PATH + "payment.json");
    }

    @Override
    protected Object getControlObject() {
        Payment payment = new Payment();
        payment.booked = Instant.ofEpochSecond(1);
        payment.created = Instant.ofEpochSecond(2);
        payment.changes.add(Instant.ofEpochSecond(3));
        payment.changes.add(Instant.ofEpochSecond(4));
        payment.currency = Currency.getInstance("EUR");
        payment.due = Instant.ofEpochSecond(5);
        payment.result = Instant.ofEpochSecond(6);
        payment.events.add(Instant.ofEpochSecond(7));
        payment.events.add(Instant.ofEpochSecond(8));
        // JSON groups the values by element name, so times and names are not mixed
        payment.events.add("name");
        payment.updates.put(Currency.getInstance("USD"), Instant.ofEpochSecond(9));
        payment.reminders.put("late", List.of(Instant.ofEpochSecond(10), Instant.ofEpochSecond(11)));
        return payment;
    }

    @Override
    public Map<String, Object> getProperties() {
        Map<String, Source> metadata = new HashMap<>();
        metadata.put("java.time", source("java-time-oxm.xml"));
        metadata.put("java.util", source("java-util-oxm.xml"));
        metadata.put(PACKAGE, source("payment-oxm.xml"));
        Map<String, Object> properties = new HashMap<>();
        properties.put(JAXBContextProperties.OXM_METADATA_SOURCE, metadata);
        return properties;
    }

    public void testSchemaGen() throws Exception {
        testSchemaGen(List.of(resource("schema.xsd")));
    }

    /**
     * Adapters are applied to the elements of a collection, so one for the collection itself is ignored.
     */
    public void testAdapterOnCollectionTypeIsIgnored() throws Exception {
        XmlJavaTypeAdapter adapter = new XmlJavaTypeAdapter();
        adapter.setValue(CurrencyAdapter.class.getName());
        JavaType javaType = new JavaType();
        javaType.setName("java.util.ArrayList");
        javaType.setXmlJavaTypeAdapter(adapter);
        XmlBindings bindings = new XmlBindings();
        bindings.setPackageName("java.util");
        bindings.setJavaTypes(new XmlBindings.JavaTypes());
        bindings.getJavaTypes().getJavaType().add(javaType);

        MetadataSource metadata = new MetadataSourceAdapter() {
            @Override
            public XmlBindings getXmlBindings(Map<String, ?> properties, ClassLoader classLoader) {
                return bindings;
            }
        };
        assertNotNull(JAXBContextFactory.createContext(new Class<?>[] {Elements.class},
                Map.of(JAXBContextProperties.OXM_METADATA_SOURCE, metadata)));
    }

    public static class Elements {
        public ArrayList<String> names;
    }

    private static Source source(String name) {
        return new StreamSource(resource(name));
    }

    private static InputStream resource(String name) {
        return ClassLoader.getSystemResourceAsStream(PATH + name);
    }
}
