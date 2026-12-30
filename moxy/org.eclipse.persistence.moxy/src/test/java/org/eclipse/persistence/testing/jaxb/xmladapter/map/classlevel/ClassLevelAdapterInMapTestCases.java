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
package org.eclipse.persistence.testing.jaxb.xmladapter.map.classlevel;

import java.io.InputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;

import javax.xml.namespace.QName;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;

import org.eclipse.persistence.jaxb.JAXBContext;
import org.eclipse.persistence.jaxb.JAXBContextFactory;
import org.eclipse.persistence.jaxb.TypeMappingInfo;
import org.eclipse.persistence.testing.jaxb.JAXBWithJSONTestCases;

/**
 * The types of the keys and values of maps have class level adapters.
 */
public class ClassLevelAdapterInMapTestCases extends JAXBWithJSONTestCases {

    private static final String RESOURCES = "org/eclipse/persistence/testing/jaxb/xmladapter/map/classlevel/";

    public ClassLevelAdapterInMapTestCases(String name) throws Exception {
        super(name);
        setClasses(new Class<?>[] {Stock.class});
        setControlDocument(RESOURCES + "stock.xml");
        setControlJSON(RESOURCES + "stock.json");
    }

    @Override
    protected Object getControlObject() {
        Stock stock = new Stock();
        stock.prices.put(new Sku(1), new Price(10, "EUR"));
        stock.cheapest.put(new Price(20, "USD"), new Sku(2));
        stock.groups.put("new", List.of(new Sku(3), new Sku(4)));
        stock.history.put("old", List.of(new Price(30, "CZK"), new Price(40, "CZK")));
        return stock;
    }

    public void testSchemaGen() throws Exception {
        InputStream schema = ClassLoader.getSystemResourceAsStream(RESOURCES + "schema.xsd");
        testSchemaGen(List.of(schema));
    }

    public void testRootMap() throws Exception {
        Type type = new ParameterizedType() {
            @Override
            public Type[] getActualTypeArguments() {
                return new Type[] {Sku.class, Sku.class};
            }

            @Override
            public Type getRawType() {
                return Map.class;
            }

            @Override
            public Type getOwnerType() {
                return null;
            }
        };
        TypeMappingInfo info = new TypeMappingInfo();
        info.setType(type);
        info.setXmlTagName(new QName("replacements"));
        JAXBContext context = (JAXBContext) JAXBContextFactory.createContext(new TypeMappingInfo[] {info}, null, null);
        Map<Sku, Sku> replacements = Map.of(new Sku(1), new Sku(2));
        StringWriter writer = new StringWriter();
        context.createMarshaller().marshal(replacements, new StreamResult(writer), info);
        assertTrue(writer.toString(), writer.toString().contains("<key>sku-1</key><value>sku-2</value>"));
        assertEquals(replacements, context.createUnmarshaller()
                .unmarshal(new StreamSource(new StringReader(writer.toString())), info).getValue());
    }
}
