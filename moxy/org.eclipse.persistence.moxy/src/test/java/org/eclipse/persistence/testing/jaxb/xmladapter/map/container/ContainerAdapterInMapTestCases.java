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
package org.eclipse.persistence.testing.jaxb.xmladapter.map.container;

import java.io.InputStream;
import java.io.StringReader;
import java.io.StringWriter;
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
 * The keys and values of maps have adapters which convert a single object to an array, a
 * collection or a map.
 */
public class ContainerAdapterInMapTestCases extends JAXBWithJSONTestCases {

    private static final String RESOURCES = "org/eclipse/persistence/testing/jaxb/xmladapter/map/container/";

    public static List<List<String>> nestedLists = List.of(List.of("a"), List.of("b"));

    public ContainerAdapterInMapTestCases(String name) throws Exception {
        super(name);
        setClasses(new Class<?>[] {Tour.class});
        setControlDocument(RESOURCES + "tour.xml");
        setControlJSON(RESOURCES + "tour.json");
    }

    @Override
    protected Object getControlObject() {
        Tour tour = new Tour();
        tour.tags.put(new Tags("sea", "sun"), "summer");
        tour.sizes.put("map", new Size(20, 30));
        tour.routes.put("short", new Route(List.of("Brno", "Praha")));
        tour.titles.put("main", new Titles(Map.of("en", "Castles")));
        tour.alternatives.put("rain", List.of(new Route(List.of("Tabor")), new Route(List.of("Plzen", "Cheb"))));
        tour.photos.put("large", new Size[] {new Size(1, 2), new Size(3, 4)});
        return tour;
    }

    public void testSchemaGen() throws Exception {
        InputStream schema = ClassLoader.getSystemResourceAsStream(RESOURCES + "schema.xsd");
        InputStream arrays = ClassLoader.getSystemResourceAsStream(RESOURCES + "schema2.xsd");
        testSchemaGen(List.of(schema, arrays));
    }

    public void testEmptyContainers() throws Exception {
        Tour tour = new Tour();
        tour.routes.put("none", new Route(List.of()));
        tour.titles.put("none", new Titles(Map.of()));
        StringWriter writer = new StringWriter();
        getJAXBMarshaller().marshal(tour, writer);
        assertEquals(tour, getJAXBUnmarshaller().unmarshal(new StringReader(writer.toString())));
    }

    public void testNullValue() throws Exception {
        Tour tour = new Tour();
        tour.sizes.put("unknown", null);
        StringWriter writer = new StringWriter();
        getJAXBMarshaller().marshal(tour, writer);
        assertEquals(tour, getJAXBUnmarshaller().unmarshal(new StringReader(writer.toString())));
    }

    /**
     * The same types are mapped as root elements, in both orders.
     */
    public void testWithRootContainers() throws Exception {
        Type nestedType = getClass().getField("nestedLists").getGenericType();
        for (boolean first : new boolean[] {true, false}) {
            TypeMappingInfo tour = getTypeMappingInfo(Tour.class);
            TypeMappingInfo nested = getTypeMappingInfo(nestedType);
            TypeMappingInfo array = getTypeMappingInfo(String[].class);
            JAXBContext context = (JAXBContext) JAXBContextFactory.createContext(first
                    ? new TypeMappingInfo[] {tour, nested, array} : new TypeMappingInfo[] {array, nested, tour}, null, null);
            assertEquals(getControlObject(), copy(context, getControlObject(), tour));
            assertEquals(nestedLists, copy(context, nestedLists, nested));
            assertEquals(List.of("a", "b"), List.of((String[]) copy(context, new String[] {"a", "b"}, array)));
        }
    }

    private static TypeMappingInfo getTypeMappingInfo(Type type) {
        TypeMappingInfo info = new TypeMappingInfo();
        info.setType(type);
        info.setXmlTagName(new QName("root"));
        return info;
    }

    private static Object copy(JAXBContext context, Object value, TypeMappingInfo info) throws Exception {
        StringWriter writer = new StringWriter();
        context.createMarshaller().marshal(value, new StreamResult(writer), info);
        return context.createUnmarshaller().unmarshal(new StreamSource(new StringReader(writer.toString())), info).getValue();
    }
}
