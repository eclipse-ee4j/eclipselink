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
package org.eclipse.persistence.testing.jaxb.xmladapter.map;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;

import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.Marshaller;
import jakarta.xml.bind.annotation.XmlAttribute;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.adapters.XmlAdapter;
import jakarta.xml.bind.annotation.adapters.XmlJavaTypeAdapter;

import org.eclipse.persistence.dynamic.DynamicEntity;
import org.eclipse.persistence.jaxb.JAXBContextFactory;
import org.eclipse.persistence.jaxb.JAXBContextProperties;
import org.eclipse.persistence.jaxb.dynamic.DynamicJAXBContext;
import org.eclipse.persistence.jaxb.dynamic.DynamicJAXBContextFactory;
import org.eclipse.persistence.oxm.annotations.XmlVariableNode;

import junit.framework.TestCase;

/**
 * Different kinds of class level and package level adapters for the keys and values of maps.
 */
public class AdapterKindsInMapTestCases extends TestCase {

    public AdapterKindsInMapTestCases(String name) {
        super(name);
    }

    /**
     * The adapter converts to the same class.
     */
    public void testSameType() throws Exception {
        CounterRoot root = new CounterRoot();
        root.map.put("a", new Counter(1));
        root.lists.put("b", List.of(new Counter(2)));
        CounterRoot copy = copy(root, "<value><number>101</number></value>", createContext(CounterRoot.class));
        assertEquals(root.map, copy.map);
        assertEquals(root.lists, copy.lists);
    }

    /**
     * The bindings have an adapter from String to String.
     */
    public void testStringToString() throws Exception {
        String bindings = """
                <xml-bindings xmlns="http://www.eclipse.org/eclipselink/xsds/persistence/oxm" package-name="java.lang">
                    <java-types>
                        <java-type name="String">
                            <xml-java-type-adapter value="%s"/>
                        </java-type>
                    </java-types>
                </xml-bindings>""".formatted(UpperCaseAdapter.class.getName());
        JAXBContext context = JAXBContextFactory.createContext(new Class<?>[] {StringRoot.class},
                Map.of(JAXBContextProperties.OXM_METADATA_SOURCE, new StringReader(bindings)));
        StringRoot root = new StringRoot();
        root.map.put("a", "b");
        assertEquals(root.map, copy(root, "<key>A</key><value>B</value>", context).map);
    }

    /**
     * Such a map has no entries, its values are written directly.
     */
    public void testVariableNode() throws Exception {
        VariableRoot root = new VariableRoot();
        root.map.put("first", new Named("first"));
        assertEquals(root.map, copy(root, "<first", createContext(VariableRoot.class)).map);
    }

    public void testOverloadedMarshal() throws Exception {
        OverloadedRoot root = new OverloadedRoot();
        root.map.put("a", new Overloaded(1));
        OverloadedRoot copy = copy(root, "<value>1</value>", createContext(OverloadedRoot.class));
        assertEquals(root.map, copy.map);
    }

    public void testInheritedListType() throws Exception {
        InheritedListRoot root = new InheritedListRoot();
        root.map.put("a", new InheritedList(1));
        InheritedListRoot copy = copy(root, "<value><item>1</item></value>", createContext(InheritedListRoot.class));
        assertEquals(root.map, copy.map);
    }

    public void testInheritedArrayType() throws Exception {
        InheritedArrayRoot root = new InheritedArrayRoot();
        root.map.put("a", new InheritedArray(1));
        InheritedArrayRoot copy = copy(root, "<value><item>1</item></value>", createContext(InheritedArrayRoot.class));
        assertEquals(root.map, copy.map);
    }

    public void testMapOfLists() throws Exception {
        NestedRoot root = new NestedRoot();
        root.map.put("a", new Nested(1));
        NestedRoot copy = copy(root, "<value><entry><key>n</key><value>1</value></entry></value>", createContext(NestedRoot.class));
        assertEquals(root.map, copy.map);
    }

    public void testNavigableMap() throws Exception {
        NavigableRoot root = new NavigableRoot();
        root.map.put("a", new Navigable(1));
        NavigableRoot copy = copy(root, "<value><entry><key>n</key><value>1</value></entry></value>", createContext(NavigableRoot.class));
        assertEquals(root.map, copy.map);
    }

    public void testBytes() throws Exception {
        BytesRoot root = new BytesRoot();
        root.map.put("a", new Bytes(1));
        BytesRoot copy = copy(root, "<value>AQI=</value>", createContext(BytesRoot.class));
        assertEquals(root.map, copy.map);
    }

    /**
     * A dynamic context has another class loader.
     */
    public void testDynamicContext() throws Exception {
        String bindings = """
                <xml-bindings xmlns="http://www.eclipse.org/eclipselink/xsds/persistence/oxm" package-name="dynamic">
                    <java-types>
                        <java-type name="Holder">
                            <xml-root-element name="holder"/>
                            <java-attributes>
                                <xml-element java-attribute="root" type="%s"/>
                            </java-attributes>
                        </java-type>
                    </java-types>
                </xml-bindings>""".formatted(NestedRoot.class.getName());
        DynamicJAXBContext context = DynamicJAXBContextFactory.createContextFromOXM(getClass().getClassLoader(),
                Map.of(JAXBContextProperties.OXM_METADATA_SOURCE, new StringReader(bindings)));
        NestedRoot root = new NestedRoot();
        root.map.put("a", new Nested(1));
        DynamicEntity holder = context.newDynamicEntity("dynamic.Holder");
        holder.set("root", root);
        DynamicEntity copy = copy(holder, "<key>n</key><value>1</value>", context);
        assertEquals(root.map, copy.<NestedRoot>get("root").map);
    }

    private static JAXBContext createContext(Class<?> type) throws JAXBException {
        return JAXBContextFactory.createContext(new Class<?>[] {type}, null);
    }

    @SuppressWarnings("unchecked")
    private static <T> T copy(T root, String expected, JAXBContext context) throws JAXBException {
        StringWriter writer = new StringWriter();
        Marshaller marshaller = context.createMarshaller();
        marshaller.setProperty(Marshaller.JAXB_FRAGMENT, true);
        marshaller.marshal(root, writer);
        assertTrue(writer.toString(), writer.toString().contains(expected));
        return (T) context.createUnmarshaller().unmarshal(new StringReader(writer.toString()));
    }

    @XmlRootElement
    public static class StringRoot {
        public Map<String, String> map = new HashMap<>();
    }

    public static class UpperCaseAdapter extends XmlAdapter<String, String> {

        @Override
        public String unmarshal(String value) {
            return value == null ? null : value.toLowerCase();
        }

        @Override
        public String marshal(String value) {
            return value == null ? null : value.toUpperCase();
        }
    }

    @XmlRootElement
    public static class CounterRoot {
        public Map<String, Counter> map = new HashMap<>();
        public Map<String, List<Counter>> lists = new HashMap<>();
    }

    @XmlJavaTypeAdapter(CounterAdapter.class)
    public static class Counter {

        public int number;

        public Counter() {
        }

        public Counter(int number) {
            this.number = number;
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof Counter other && number == other.number;
        }

        @Override
        public int hashCode() {
            return number;
        }
    }

    public static class CounterAdapter extends XmlAdapter<Counter, Counter> {

        @Override
        public Counter unmarshal(Counter value) {
            return value == null ? null : new Counter(value.number - 100);
        }

        @Override
        public Counter marshal(Counter value) {
            return value == null ? null : new Counter(value.number + 100);
        }
    }

    @XmlRootElement
    public static class VariableRoot {
        @XmlVariableNode("name")
        public Map<String, Named> map = new HashMap<>();
    }

    @XmlJavaTypeAdapter(NamedAdapter.class)
    public static class Named {

        @XmlAttribute
        public String name;

        public Named() {
        }

        public Named(String name) {
            this.name = name;
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof Named other && Objects.equals(name, other.name);
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(name);
        }
    }

    public static class NamedAdapter extends XmlAdapter<String, Named> {

        @Override
        public Named unmarshal(String value) {
            return new Named(value);
        }

        @Override
        public String marshal(Named value) {
            return value.name;
        }
    }

    public abstract static class GenericAdapter<T, B> extends XmlAdapter<T, B> {

        protected abstract B from(T value);

        protected abstract T to(B value);

        @Override
        public B unmarshal(T value) {
            return value == null ? null : from(value);
        }

        @Override
        public T marshal(B value) {
            return value == null ? null : to(value);
        }
    }

    public abstract static class ArrayAdapter<T, B> extends XmlAdapter<T[], B> {

        protected abstract B from(T[] value);

        protected abstract T[] to(B value);

        @Override
        public B unmarshal(T[] value) {
            return value == null ? null : from(value);
        }

        @Override
        public T[] marshal(B value) {
            return value == null ? null : to(value);
        }
    }

    @XmlJavaTypeAdapter(InheritedListAdapter.class)
    public record InheritedList(int number) {
    }

    public static class InheritedListAdapter extends GenericAdapter<List<Integer>, InheritedList> {

        @Override
        protected InheritedList from(List<Integer> value) {
            return new InheritedList(value.get(0));
        }

        @Override
        protected List<Integer> to(InheritedList value) {
            return List.of(value.number);
        }
    }

    @XmlJavaTypeAdapter(InheritedArrayAdapter.class)
    public record InheritedArray(int number) {
    }

    public static class InheritedArrayAdapter extends ArrayAdapter<Integer, InheritedArray> {

        @Override
        protected InheritedArray from(Integer[] value) {
            return new InheritedArray(value[0]);
        }

        @Override
        protected Integer[] to(InheritedArray value) {
            return new Integer[] {value.number};
        }
    }

    @XmlJavaTypeAdapter(NestedAdapter.class)
    public record Nested(int number) {
    }

    public static class NestedAdapter extends XmlAdapter<Map<String, List<Integer>>, Nested> {

        @Override
        public Nested unmarshal(Map<String, List<Integer>> value) {
            return value == null ? null : new Nested(value.get("n").get(0));
        }

        @Override
        public Map<String, List<Integer>> marshal(Nested value) {
            return value == null ? null : Map.of("n", List.of(value.number));
        }
    }

    @XmlJavaTypeAdapter(NavigableAdapter.class)
    public record Navigable(int number) {
    }

    public static class NavigableAdapter extends XmlAdapter<NavigableMap<String, Integer>, Navigable> {

        @Override
        public Navigable unmarshal(NavigableMap<String, Integer> value) {
            return value == null ? null : new Navigable(value.firstEntry().getValue());
        }

        @Override
        public NavigableMap<String, Integer> marshal(Navigable value) {
            return value == null ? null : new TreeMap<>(Map.of("n", value.number));
        }
    }

    @XmlJavaTypeAdapter(BytesAdapter.class)
    public record Bytes(int number) {
    }

    public static class BytesAdapter extends XmlAdapter<byte[], Bytes> {

        @Override
        public Bytes unmarshal(byte[] value) {
            return value == null ? null : new Bytes(value[0]);
        }

        @Override
        public byte[] marshal(Bytes value) {
            return value == null ? null : new byte[] {(byte) value.number, 2};
        }
    }

    @XmlJavaTypeAdapter(OverloadedAdapter.class)
    public record Overloaded(int number) {
    }

    public static class OverloadedAdapter extends XmlAdapter<String, Overloaded> {

        @Override
        public Overloaded unmarshal(String value) {
            return value == null ? null : new Overloaded(Integer.parseInt(value));
        }

        @Override
        public String marshal(Overloaded value) {
            return value == null ? null : Integer.toString(value.number);
        }

        public List<String> marshal(Collection<Overloaded> values) {
            return values.stream().map(this::marshal).toList();
        }
    }

    @XmlRootElement
    public static class InheritedListRoot {
        public Map<String, InheritedList> map = new HashMap<>();
    }

    @XmlRootElement
    public static class InheritedArrayRoot {
        public Map<String, InheritedArray> map = new HashMap<>();
    }

    @XmlRootElement
    public static class NestedRoot {
        public Map<String, Nested> map = new HashMap<>();
    }

    @XmlRootElement
    public static class NavigableRoot {
        public Map<String, Navigable> map = new HashMap<>();
    }

    @XmlRootElement
    public static class BytesRoot {
        public Map<String, Bytes> map = new HashMap<>();
    }

    @XmlRootElement
    public static class OverloadedRoot {
        public Map<String, Overloaded> map = new HashMap<>();
    }
}
