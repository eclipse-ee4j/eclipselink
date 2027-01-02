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

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.xml.bind.annotation.XmlEnumValue;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlType;
import jakarta.xml.bind.annotation.adapters.XmlAdapter;
import jakarta.xml.bind.annotation.adapters.XmlJavaTypeAdapter;

import org.eclipse.persistence.jaxb.JAXBContextProperties;
import org.eclipse.persistence.testing.jaxb.xmladapter.AdapterRoundTripTestCases;

/**
 * Keys and values of maps with class level adapters to arrays, anonymous types and maps of containers.
 */
public class AdapterToMapOfContainersTestCases extends AdapterRoundTripTestCases {

    public AdapterToMapOfContainersTestCases(String name) {
        super(name);
    }

    public void testMapOfStringArrays() throws Exception {
        RowsHolder holder = new RowsHolder();
        holder.map.put("a", text(new Rows(), "42"));
        assertEquals("42", roundTrip("<rowsHolder><map><entry><key>a</key><value><entry><key>k</key><value>42</value></entry></value></entry></map></rowsHolder>", holder).map.get("a").text);
    }

    public void testMapOfByteArrays() throws Exception {
        BytesHolder holder = new BytesHolder();
        holder.map.put("a", text(new Bytes(), "1"));
        assertEquals("1", roundTrip("<bytesHolder><map><entry><key>a</key><value><entry><key>k</key><value>MQ==</value></entry></value></entry></map></bytesHolder>", holder).map.get("a").text);
    }

    public void testMapOfPrimitiveArrays() throws Exception {
        NumbersHolder holder = new NumbersHolder();
        holder.map.put("a", text(new Numbers(), "1"));
        assertEquals("1", roundTrip("<numbersHolder><map><entry><key>a</key><value><entry><key>1</key><value>1</value><value>2</value></entry></value></entry></map></numbersHolder>", holder).map.get("a").text);
    }

    public void testMapOfItemArrays() throws Exception {
        ItemArraysHolder holder = new ItemArraysHolder();
        holder.map.put("a", text(new ItemArrays(), "42"));
        assertEquals("42", roundTrip("<itemArraysHolder><map><entry><key>a</key><value><entry><key>k</key><value><text>42</text></value></entry></value></entry></map></itemArraysHolder>", holder).map.get("a").text);
    }

    public void testMapOfItemLists() throws Exception {
        ItemListsHolder holder = new ItemListsHolder();
        holder.map.put("a", text(new ItemLists(), "42"));
        assertEquals("42", roundTrip("<itemListsHolder><map><entry><key>a</key><value><entry><key>k</key><value><text>42</text></value></entry></value></entry></map></itemListsHolder>", holder).map.get("a").text);
    }

    public void testMapOfEnumLists() throws Exception {
        ColorListsHolder holder = new ColorListsHolder();
        holder.map.put("a", text(new ColorLists(), "BLUE"));
        assertEquals("BLUE", roundTrip("<colorListsHolder><map><entry><key>a</key><value><entry><key>red</key><value>blue</value></entry></value></entry></map></colorListsHolder>", holder).map.get("a").text);
    }

    public void testMapOfAnonymousType() throws Exception {
        AnonymousHolder holder = new AnonymousHolder();
        holder.map.put("a", text(new Anonymous(), "42"));
        assertEquals("42", roundTrip("<anonymousHolder><map><entry><key>a</key><value><entry><key>k</key><value><text>42</text></value></entry></value></entry></map></anonymousHolder>", holder).map.get("a").text);
    }

    public void testPrimitiveAndBoxedArrays() throws Exception {
        ArraysHolder holder = new ArraysHolder();
        holder.map.put(text(new Primitives(), "1"), text(new Boxes(), "2"));
        ArraysHolder copy = roundTrip("<arraysHolder><map><entry><key><item>1</item></key><value><item>2</item></value></entry></map></arraysHolder>", holder);
        Map.Entry<Primitives, Boxes> entry = copy.map.entrySet().iterator().next();
        assertEquals("1", entry.getKey().text);
        assertEquals("2", entry.getValue().text);
    }

    public void testAnonymousType() throws Exception {
        PricesHolder holder = new PricesHolder();
        holder.map.put("a", text(new Price(), "42"));
        assertEquals("42", roundTrip("<pricesHolder><map><entry><key>a</key><value><text>42</text></value></entry></map></pricesHolder>", holder).map.get("a").text);
    }

    /**
     * Maps without adapters use the same mappings.
     */
    public void testPlainMaps() throws Exception {
        PlainHolder holder = new PlainHolder();
        holder.arrays.put("a", new Item[] {text(new Item(), "1"), text(new Item(), "2")});
        holder.lists.put("b", List.of(text(new Item(), "3")));
        holder.colors.put("c", new Color[] {Color.BLUE});
        holder.numbers.put("d", new int[] {4});
        PlainHolder copy = roundTrip("<plainHolder><arrays><entry><key>a</key><value><text>1</text></value><value><text>2</text></value></entry></arrays>"
                + "<colors><entry><key>c</key><value>blue</value></entry></colors>"
                + "<lists><entry><key>b</key><value><text>3</text></value></entry></lists>"
                + "<numbers><entry><key>d</key><value>4</value></entry></numbers></plainHolder>", holder);
        assertEquals("2", copy.arrays.get("a")[1].text);
        assertEquals("3", copy.lists.get("b").get(0).text);
        assertEquals(Color.BLUE, copy.colors.get("c")[0]);
        assertEquals(4, copy.numbers.get("d")[0]);
    }

    public void testValueTypeInBindings() throws Exception {
        checkBindings("");
        checkBindings("value-type=\"java.util.List\"");
    }

    private static void checkBindings(String valueType) throws Exception {
        String bindings = """
                <xml-bindings xmlns="http://www.eclipse.org/eclipselink/xsds/persistence/oxm" package-name="%s">
                    <java-types>
                        <java-type name="%s">
                            <xml-java-type-adapter value="%s" %s/>
                        </java-type>
                    </java-types>
                </xml-bindings>""".formatted(Notes.class.getPackageName(), "AdapterToMapOfContainersTestCases$Notes", NotesAdapter.class.getName(), valueType);
        NotesHolder holder = new NotesHolder();
        holder.map.put("a", text(new Notes(), "42"));
        NotesHolder copy = roundTrip("<notesHolder><map><entry><key>a</key><value><item>42</item></value></entry></map></notesHolder>", holder,
                Map.of(JAXBContextProperties.OXM_METADATA_SOURCE, new StringReader(bindings)), NotesHolder.class, Notes.class);
        assertEquals("42", copy.map.get("a").text);
    }

    private static <T extends Text> T text(T object, String text) {
        object.text = text;
        return object;
    }

    public static class Text {
        public String text;
    }

    public static class Item extends Text {
    }

    @XmlType(name = "")
    public static class AnonymousItem extends Text {
    }

    public enum Color {
        @XmlEnumValue("red") RED,
        @XmlEnumValue("blue") BLUE
    }

    @XmlRootElement
    public static class PlainHolder {
        public Map<String, Item[]> arrays = new HashMap<>();
        public Map<String, Color[]> colors = new HashMap<>();
        public Map<String, List<Item>> lists = new HashMap<>();
        public Map<String, int[]> numbers = new HashMap<>();
    }

    @XmlRootElement
    public static class ArraysHolder {
        public Map<Primitives, Boxes> map = new HashMap<>();
    }

    @XmlRootElement
    public static class PricesHolder {
        public Map<String, Price> map = new HashMap<>();
    }

    @XmlRootElement
    public static class NotesHolder {
        public Map<String, Notes> map = new HashMap<>();
    }

    @XmlRootElement
    public static class RowsHolder {
        public Map<String, Rows> map = new HashMap<>();
    }

    @XmlRootElement
    public static class BytesHolder {
        public Map<String, Bytes> map = new HashMap<>();
    }

    @XmlRootElement
    public static class NumbersHolder {
        public Map<String, Numbers> map = new HashMap<>();
    }

    @XmlRootElement
    public static class ItemArraysHolder {
        public Map<String, ItemArrays> map = new HashMap<>();
    }

    @XmlRootElement
    public static class ItemListsHolder {
        public Map<String, ItemLists> map = new HashMap<>();
    }

    @XmlRootElement
    public static class ColorListsHolder {
        public Map<String, ColorLists> map = new HashMap<>();
    }

    @XmlRootElement
    public static class AnonymousHolder {
        public Map<String, Anonymous> map = new HashMap<>();
    }

    @XmlJavaTypeAdapter(RowsAdapter.class)
    public static class Rows extends Text {
    }

    public static class RowsAdapter extends XmlAdapter<Map<String, String[]>, Rows> {

        @Override
        public Map<String, String[]> marshal(Rows value) {
            return Map.of("k", new String[] {value.text});
        }

        @Override
        public Rows unmarshal(Map<String, String[]> value) {
            return text(new Rows(), value.get("k")[0]);
        }
    }

    @XmlJavaTypeAdapter(BytesAdapter.class)
    public static class Bytes extends Text {
    }

    public static class BytesAdapter extends XmlAdapter<Map<String, byte[]>, Bytes> {

        @Override
        public Map<String, byte[]> marshal(Bytes value) {
            return Map.of("k", value.text.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public Bytes unmarshal(Map<String, byte[]> value) {
            return text(new Bytes(), new String(value.get("k"), StandardCharsets.UTF_8));
        }
    }

    @XmlJavaTypeAdapter(NumbersAdapter.class)
    public static class Numbers extends Text {
    }

    public static class NumbersAdapter extends XmlAdapter<Map<Integer, int[]>, Numbers> {

        @Override
        public Map<Integer, int[]> marshal(Numbers value) {
            return Map.of(1, new int[] {Integer.parseInt(value.text), 2});
        }

        @Override
        public Numbers unmarshal(Map<Integer, int[]> value) {
            return text(new Numbers(), String.valueOf(value.get(1)[0]));
        }
    }

    @XmlJavaTypeAdapter(ItemArraysAdapter.class)
    public static class ItemArrays extends Text {
    }

    public static class ItemArraysAdapter extends XmlAdapter<Map<String, Item[]>, ItemArrays> {

        @Override
        public Map<String, Item[]> marshal(ItemArrays value) {
            return Map.of("k", new Item[] {text(new Item(), value.text)});
        }

        @Override
        public ItemArrays unmarshal(Map<String, Item[]> value) {
            return text(new ItemArrays(), value.get("k")[0].text);
        }
    }

    @XmlJavaTypeAdapter(ItemListsAdapter.class)
    public static class ItemLists extends Text {
    }

    public static class ItemListsAdapter extends XmlAdapter<Map<String, List<Item>>, ItemLists> {

        @Override
        public Map<String, List<Item>> marshal(ItemLists value) {
            return Map.of("k", List.of(text(new Item(), value.text)));
        }

        @Override
        public ItemLists unmarshal(Map<String, List<Item>> value) {
            return text(new ItemLists(), value.get("k").get(0).text);
        }
    }

    @XmlJavaTypeAdapter(ColorListsAdapter.class)
    public static class ColorLists extends Text {
    }

    public static class ColorListsAdapter extends XmlAdapter<Map<Color, List<Color>>, ColorLists> {

        @Override
        public Map<Color, List<Color>> marshal(ColorLists value) {
            return Map.of(Color.RED, List.of(Color.valueOf(value.text)));
        }

        @Override
        public ColorLists unmarshal(Map<Color, List<Color>> value) {
            return text(new ColorLists(), value.get(Color.RED).get(0).name());
        }
    }

    @XmlJavaTypeAdapter(AnonymousAdapter.class)
    public static class Anonymous extends Text {
    }

    public static class AnonymousAdapter extends XmlAdapter<Map<String, AnonymousItem>, Anonymous> {

        @Override
        public Map<String, AnonymousItem> marshal(Anonymous value) {
            return Map.of("k", text(new AnonymousItem(), value.text));
        }

        @Override
        public Anonymous unmarshal(Map<String, AnonymousItem> value) {
            return text(new Anonymous(), value.get("k").text);
        }
    }

    @XmlJavaTypeAdapter(PrimitivesAdapter.class)
    public static class Primitives extends Text {
    }

    public static class PrimitivesAdapter extends XmlAdapter<int[], Primitives> {

        @Override
        public int[] marshal(Primitives value) {
            return new int[] {Integer.parseInt(value.text)};
        }

        @Override
        public Primitives unmarshal(int[] value) {
            return text(new Primitives(), String.valueOf(value[0]));
        }
    }

    @XmlJavaTypeAdapter(BoxesAdapter.class)
    public static class Boxes extends Text {
    }

    public static class BoxesAdapter extends XmlAdapter<Integer[], Boxes> {

        @Override
        public Integer[] marshal(Boxes value) {
            return new Integer[] {Integer.valueOf(value.text)};
        }

        @Override
        public Boxes unmarshal(Integer[] value) {
            return text(new Boxes(), value[0].toString());
        }
    }

    @XmlJavaTypeAdapter(PriceAdapter.class)
    public static class Price extends Text {
    }

    public static class PriceAdapter extends XmlAdapter<AnonymousItem, Price> {

        @Override
        public AnonymousItem marshal(Price value) {
            return text(new AnonymousItem(), value.text);
        }

        @Override
        public Price unmarshal(AnonymousItem value) {
            return text(new Price(), value.text);
        }
    }

    public static class Notes extends Text {
    }

    public static class NotesAdapter extends XmlAdapter<List<String>, Notes> {

        @Override
        public List<String> marshal(Notes value) {
            return List.of(value.text);
        }

        @Override
        public Notes unmarshal(List<String> value) {
            return text(new Notes(), value.get(0));
        }
    }
}
