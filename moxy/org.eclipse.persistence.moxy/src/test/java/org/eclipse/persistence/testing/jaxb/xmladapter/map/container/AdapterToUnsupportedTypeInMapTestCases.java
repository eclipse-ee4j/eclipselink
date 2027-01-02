/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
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

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;

import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlTransient;
import jakarta.xml.bind.annotation.adapters.XmlAdapter;
import jakarta.xml.bind.annotation.adapters.XmlJavaTypeAdapter;

import org.eclipse.persistence.testing.jaxb.xmladapter.AdapterRoundTripTestCases;

/**
 * A class level adapter is not applied to the keys and values of a map if it converts to a type which cannot be
 * mapped in an entry. The class is mapped without the adapter, so that no data is lost.
 */
public class AdapterToUnsupportedTypeInMapTestCases extends AdapterRoundTripTestCases {

    public AdapterToUnsupportedTypeInMapTestCases(String name) {
        super(name);
    }

    public void testYearMonthKeysAndValues() throws Exception {
        BillingRoot root = new BillingRoot();
        root.map.put(new BillingMonth("2026-12"), new BillingMonth("2027-01"));
        String xml = "<billingRoot><map><entry><key><text>2026-12</text></key>"
                + "<value><text>2027-01</text></value></entry></map></billingRoot>";
        assertEquals(root.map, roundTrip(xml, root).map);
    }

    public void testOffsetDateTimeKeysAndValues() throws Exception {
        BillingTimeRoot root = new BillingTimeRoot();
        root.map.put(new BillingTime("2026-12-31T10:20:30+05:45"), new BillingTime("2027-01-01T10:20:30-03:30"));
        String xml = "<billingTimeRoot><map><entry><key><text>2026-12-31T10:20:30+05:45</text></key>"
                + "<value><text>2027-01-01T10:20:30-03:30</text></value></entry></map></billingTimeRoot>";
        assertEquals(root.map, roundTrip(xml, root).map);
    }

    public void testLocalDateKeysAndValues() throws Exception {
        DateRoot root = new DateRoot();
        root.map.put(new BillingDate("2026-12-31"), new BillingDate("2027-01-01"));
        String xml = "<dateRoot><map><entry><key>2026-12-31</key><value>2027-01-01</value></entry></map></dateRoot>";
        assertEquals(root.map, roundTrip(xml, root).map);
    }

    public void testCells() throws Exception {
        CellsRoot root = new CellsRoot();
        root.map.put("one", new Cells("A"));
        assertEquals(root.map, roundTrip(xml("cellsRoot"), root).map);
    }

    public void testChoiceMap() throws Exception {
        ChoiceMapRoot root = new ChoiceMapRoot();
        root.map.put("one", new ChoiceMap("A"));
        assertEquals(root.map, roundTrip(xml("choiceMapRoot"), root).map);
    }

    public void testDictionary() throws Exception {
        DictionaryRoot root = new DictionaryRoot();
        root.map.put("one", new Dictionary("A"));
        assertEquals(root.map, roundTrip(xml("dictionaryRoot"), root).map);
    }

    public void testFlags() throws Exception {
        FlagsRoot root = new FlagsRoot();
        root.map.put("one", new Flags("A"));
        assertEquals(root.map, roundTrip(xml("flagsRoot"), root).map);
    }

    public void testGroupKeys() throws Exception {
        GroupKeysRoot root = new GroupKeysRoot();
        root.map.put("one", new GroupKeys("A"));
        assertEquals(root.map, roundTrip(xml("groupKeysRoot"), root).map);
    }

    public void testGroups() throws Exception {
        GroupsRoot root = new GroupsRoot();
        root.map.put("one", new Groups("A"));
        assertEquals(root.map, roundTrip(xml("groupsRoot"), root).map);
    }

    public void testName() throws Exception {
        NameRoot root = new NameRoot();
        root.map.put("one", new Name("A"));
        assertEquals(root.map, roundTrip(xml("nameRoot"), root).map);
    }

    public void testOptionalText() throws Exception {
        OptionalTextRoot root = new OptionalTextRoot();
        root.map.put("one", new OptionalText("A"));
        assertEquals(root.map, roundTrip(xml("optionalTextRoot"), root).map);
    }

    public void testPoint() throws Exception {
        PointRoot root = new PointRoot();
        root.map.put("one", new Point("A"));
        assertEquals(root.map, roundTrip(xml("pointRoot"), root).map);
    }

    public void testRows() throws Exception {
        RowsRoot root = new RowsRoot();
        root.map.put("one", new Rows("A"));
        assertEquals(root.map, roundTrip(xml("rowsRoot"), root).map);
    }

    public void testSettings() throws Exception {
        SettingsRoot root = new SettingsRoot();
        root.map.put("one", new Settings("A"));
        assertEquals(root.map, roundTrip(xml("settingsRoot"), root).map);
    }

    public void testTable() throws Exception {
        TableRoot root = new TableRoot();
        root.map.put("one", new Table("A"));
        assertEquals(root.map, roundTrip(xml("tableRoot"), root).map);
    }

    /**
     * The name of the class generated for the list must not collide with the one of a mapped class.
     */
    public void testGeneratedNameOfMappedClass() throws Exception {
        for (Class<?>[] classes : new Class<?>[][] {{ListRoot.class, ListOfString.class}, {ListOfString.class, ListRoot.class}}) {
            ListRoot root = new ListRoot();
            root.map.put("one", new Items("A"));
            assertEquals(root.map, roundTrip("<listRoot><map><entry><key>one</key><value><item>A</item></value></entry></map></listRoot>", root, classes).map);
        }
    }

    private static String xml(String root) {
        return "<" + root + "><map><entry><key>one</key><value><text>A</text></value></entry></map></" + root + ">";
    }

    private static Properties properties(String value) {
        Properties properties = new Properties();
        properties.setProperty("k", value);
        return properties;
    }

    public enum Flag {A, B}

    public static class ListOfString {

        public String note;
    }

    public static class Labels extends LinkedHashMap<String, String> {

        public Labels() {
        }

        public Labels(Map<String, String> source) {
            super(source);
        }
    }

    public record Coordinate(String name) {
    }

    @XmlTransient
    public abstract static class Text {

        public String text;

        @Override
        public boolean equals(Object other) {
            return other != null && other.getClass() == getClass() && text.equals(((Text) other).text);
        }

        @Override
        public int hashCode() {
            return text.hashCode();
        }
    }

    public abstract static class GenericAdapter<T> extends XmlAdapter<Map<String, T[]>, Cells> {
    }

    @XmlJavaTypeAdapter(BillingMonthAdapter.class)
    public static class BillingMonth extends Text {

        public BillingMonth() {
        }

        BillingMonth(String text) {
            this.text = text;
        }
    }

    public static class BillingMonthAdapter extends XmlAdapter<YearMonth, BillingMonth> {

        @Override
        public YearMonth marshal(BillingMonth value) {
            return value == null ? null : YearMonth.parse(value.text);
        }

        @Override
        public BillingMonth unmarshal(YearMonth value) {
            return value == null ? null : new BillingMonth(value.toString());
        }
    }

    @XmlRootElement
    public static class BillingRoot {

        public Map<BillingMonth, BillingMonth> map = new LinkedHashMap<>();
    }

    @XmlJavaTypeAdapter(BillingTimeAdapter.class)
    public static class BillingTime extends Text {

        public BillingTime() {
        }

        BillingTime(String text) {
            this.text = text;
        }
    }

    public static class BillingTimeAdapter extends XmlAdapter<OffsetDateTime, BillingTime> {

        @Override
        public OffsetDateTime marshal(BillingTime value) {
            return value == null ? null : OffsetDateTime.parse(value.text);
        }

        @Override
        public BillingTime unmarshal(OffsetDateTime value) {
            return value == null ? null : new BillingTime(value.toString());
        }
    }

    @XmlRootElement
    public static class BillingTimeRoot {

        public Map<BillingTime, BillingTime> map = new LinkedHashMap<>();
    }

    @XmlJavaTypeAdapter(BillingDateAdapter.class)
    public static class BillingDate extends Text {

        public BillingDate() {
        }

        BillingDate(String text) {
            this.text = text;
        }
    }

    public static class BillingDateAdapter extends XmlAdapter<LocalDate, BillingDate> {

        @Override
        public LocalDate marshal(BillingDate value) {
            return value == null ? null : LocalDate.parse(value.text);
        }

        @Override
        public BillingDate unmarshal(LocalDate value) {
            return value == null ? null : new BillingDate(value.toString());
        }
    }

    @XmlRootElement
    public static class DateRoot {

        public Map<BillingDate, BillingDate> map = new LinkedHashMap<>();
    }

    @XmlJavaTypeAdapter(CellsAdapter.class)
    public static class Cells extends Text {

        public Cells() {
        }

        Cells(String text) {
            this.text = text;
        }
    }

    public static class CellsAdapter extends GenericAdapter<String> {

        @Override
        public Map<String, String[]> marshal(Cells value) {
            return value == null ? null : Map.of("k", new String[] {value.text});
        }

        @Override
        public Cells unmarshal(Map<String, String[]> value) {
            return value == null ? null : new Cells(value.get("k")[0]);
        }
    }

    @XmlRootElement
    public static class CellsRoot {

        public Map<String, Cells> map = new LinkedHashMap<>();
    }

    @XmlJavaTypeAdapter(ChoiceMapAdapter.class)
    public static class ChoiceMap extends Text {

        public ChoiceMap() {
        }

        ChoiceMap(String text) {
            this.text = text;
        }
    }

    public static class ChoiceMapAdapter extends XmlAdapter<EnumMap<Flag, String>, ChoiceMap> {

        @Override
        public EnumMap<Flag, String> marshal(ChoiceMap value) {
            return value == null ? null : new EnumMap<>(Map.of(Flag.A, value.text));
        }

        @Override
        public ChoiceMap unmarshal(EnumMap<Flag, String> value) {
            return value == null ? null : new ChoiceMap(value.get(Flag.A));
        }
    }

    @XmlRootElement
    public static class ChoiceMapRoot {

        public Map<String, ChoiceMap> map = new LinkedHashMap<>();
    }

    @XmlJavaTypeAdapter(DictionaryAdapter.class)
    public static class Dictionary extends Text {

        public Dictionary() {
        }

        Dictionary(String text) {
            this.text = text;
        }
    }

    public static class DictionaryAdapter extends XmlAdapter<Labels, Dictionary> {

        @Override
        public Labels marshal(Dictionary value) {
            return value == null ? null : new Labels(Map.of("k", value.text));
        }

        @Override
        public Dictionary unmarshal(Labels value) {
            return value == null ? null : new Dictionary(value.get("k"));
        }
    }

    @XmlRootElement
    public static class DictionaryRoot {

        public Map<String, Dictionary> map = new LinkedHashMap<>();
    }

    @XmlJavaTypeAdapter(FlagsAdapter.class)
    public static class Flags extends Text {

        public Flags() {
        }

        Flags(String text) {
            this.text = text;
        }
    }

    public static class FlagsAdapter extends XmlAdapter<EnumSet<Flag>, Flags> {

        @Override
        public EnumSet<Flag> marshal(Flags value) {
            return value == null ? null : EnumSet.of(Flag.valueOf(value.text));
        }

        @Override
        public Flags unmarshal(EnumSet<Flag> value) {
            return value == null ? null : new Flags(value.iterator().next().name());
        }
    }

    @XmlRootElement
    public static class FlagsRoot {

        public Map<String, Flags> map = new LinkedHashMap<>();
    }

    @XmlJavaTypeAdapter(GroupKeysAdapter.class)
    public static class GroupKeys extends Text {

        public GroupKeys() {
        }

        GroupKeys(String text) {
            this.text = text;
        }
    }

    public static class GroupKeysAdapter extends XmlAdapter<Map<List<String>, String>, GroupKeys> {

        @Override
        public Map<List<String>, String> marshal(GroupKeys value) {
            return value == null ? null : Map.of(List.of(value.text), "v");
        }

        @Override
        public GroupKeys unmarshal(Map<List<String>, String> value) {
            return value == null ? null : new GroupKeys(value.keySet().iterator().next().get(0));
        }
    }

    @XmlRootElement
    public static class GroupKeysRoot {

        public Map<String, GroupKeys> map = new LinkedHashMap<>();
    }

    @XmlJavaTypeAdapter(GroupsAdapter.class)
    public static class Groups extends Text {

        public Groups() {
        }

        Groups(String text) {
            this.text = text;
        }
    }

    public static class GroupsAdapter extends XmlAdapter<List<Set<String>>, Groups> {

        @Override
        public List<Set<String>> marshal(Groups value) {
            return value == null ? null : List.of(Set.of(value.text));
        }

        @Override
        public Groups unmarshal(List<Set<String>> value) {
            return value == null ? null : new Groups(value.get(0).iterator().next());
        }
    }

    @XmlRootElement
    public static class GroupsRoot {

        public Map<String, Groups> map = new LinkedHashMap<>();
    }

    @XmlJavaTypeAdapter(NameAdapter.class)
    public static class Name extends Text {

        public Name() {
        }

        Name(String text) {
            this.text = text;
        }
    }

    public static class NameAdapter extends XmlAdapter<CharSequence, Name> {

        @Override
        public CharSequence marshal(Name value) {
            return value == null ? null : value.text;
        }

        @Override
        public Name unmarshal(CharSequence value) {
            return value == null ? null : new Name(value.toString());
        }
    }

    @XmlRootElement
    public static class NameRoot {

        public Map<String, Name> map = new LinkedHashMap<>();
    }

    @XmlJavaTypeAdapter(OptionalTextAdapter.class)
    public static class OptionalText extends Text {

        public OptionalText() {
        }

        OptionalText(String text) {
            this.text = text;
        }
    }

    public static class OptionalTextAdapter extends XmlAdapter<Optional<String>, OptionalText> {

        @Override
        public Optional<String> marshal(OptionalText value) {
            return value == null ? null : Optional.of(value.text);
        }

        @Override
        public OptionalText unmarshal(Optional<String> value) {
            return value == null ? null : new OptionalText(value.get());
        }
    }

    @XmlRootElement
    public static class OptionalTextRoot {

        public Map<String, OptionalText> map = new LinkedHashMap<>();
    }

    @XmlJavaTypeAdapter(PointAdapter.class)
    public static class Point extends Text {

        public Point() {
        }

        Point(String text) {
            this.text = text;
        }
    }

    public static class PointAdapter extends XmlAdapter<Coordinate, Point> {

        @Override
        public Coordinate marshal(Point value) {
            return value == null ? null : new Coordinate(value.text);
        }

        @Override
        public Point unmarshal(Coordinate value) {
            return value == null ? null : new Point(value.name());
        }
    }

    @XmlRootElement
    public static class PointRoot {

        public Map<String, Point> map = new LinkedHashMap<>();
    }

    @XmlJavaTypeAdapter(RowsAdapter.class)
    public static class Rows extends Text {

        public Rows() {
        }

        Rows(String text) {
            this.text = text;
        }
    }

    public static class RowsAdapter extends XmlAdapter<List<Map<String, String>>, Rows> {

        @Override
        public List<Map<String, String>> marshal(Rows value) {
            return value == null ? null : List.of(Map.of("k", value.text));
        }

        @Override
        public Rows unmarshal(List<Map<String, String>> value) {
            return value == null ? null : new Rows(value.get(0).get("k"));
        }
    }

    @XmlRootElement
    public static class RowsRoot {

        public Map<String, Rows> map = new LinkedHashMap<>();
    }

    @XmlJavaTypeAdapter(SettingsAdapter.class)
    public static class Settings extends Text {

        public Settings() {
        }

        Settings(String text) {
            this.text = text;
        }
    }

    public static class SettingsAdapter extends XmlAdapter<Properties, Settings> {

        @Override
        public Properties marshal(Settings value) {
            return value == null ? null : properties(value.text);
        }

        @Override
        public Settings unmarshal(Properties value) {
            return value == null ? null : new Settings(value.getProperty("k"));
        }
    }

    @XmlRootElement
    public static class SettingsRoot {

        public Map<String, Settings> map = new LinkedHashMap<>();
    }

    @XmlJavaTypeAdapter(TableAdapter.class)
    public static class Table extends Text {

        public Table() {
        }

        Table(String text) {
            this.text = text;
        }
    }

    public static class TableAdapter extends XmlAdapter<Map<String, Map<String, String>>, Table> {

        @Override
        public Map<String, Map<String, String>> marshal(Table value) {
            return value == null ? null : Map.of("k", Map.of("b", value.text));
        }

        @Override
        public Table unmarshal(Map<String, Map<String, String>> value) {
            return value == null ? null : new Table(value.get("k").get("b"));
        }
    }

    @XmlRootElement
    public static class TableRoot {

        public Map<String, Table> map = new LinkedHashMap<>();
    }

    @XmlJavaTypeAdapter(ItemsAdapter.class)
    public static class Items extends Text {

        public Items() {
        }

        Items(String text) {
            this.text = text;
        }
    }

    public static class ItemsAdapter extends XmlAdapter<List<String>, Items> {

        @Override
        public List<String> marshal(Items value) {
            return value == null ? null : List.of(value.text);
        }

        @Override
        public Items unmarshal(List<String> value) {
            return value == null ? null : new Items(value.get(0));
        }
    }

    @XmlRootElement
    public static class ListRoot {

        public Map<String, Items> map = new LinkedHashMap<>();
    }
}
