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
package org.eclipse.persistence.testing.jaxb.xmladapter.inheritance.override;

import java.util.ArrayList;
import java.util.List;

import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.annotation.XmlAttribute;
import jakarta.xml.bind.annotation.XmlElement;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlType;
import jakarta.xml.bind.annotation.XmlValue;
import jakarta.xml.bind.annotation.adapters.XmlAdapter;
import jakarta.xml.bind.annotation.adapters.XmlJavaTypeAdapter;

import org.eclipse.persistence.jaxb.JAXBContextFactory;
import org.eclipse.persistence.testing.jaxb.xmladapter.AdapterRoundTripTestCases;

/**
 * Getters overridden with an adapter, while the setter is inherited.
 */
public class OverriddenGetterRoundTripTestCases extends AdapterRoundTripTestCases {

    public OverriddenGetterRoundTripTestCases(String name) {
        super(name);
    }

    public void testSubclassAsXsiType() throws Exception {
        Envelope envelope = new Envelope();
        envelope.item = new Child();
        envelope.item.setCode("A");
        Envelope copy = roundTrip("<envelope><item xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:type=\"child\"><code>wire-A</code></item></envelope>",
                envelope, Envelope.class, Child.class);
        assertEquals(Child.class, copy.item.getClass());
        assertEquals("A", copy.item.getCode());
    }

    public void testAnonymousSubclass() throws Exception {
        assertEquals("A", roundTrip("<leaf><code>wire-A</code></leaf>", withCode(new Leaf())).getCode());
    }

    public void testAnonymousSubclassOfRenamedElement() throws Exception {
        assertEquals("A", roundTrip("<renamedLeaf><adapted>wire-A</adapted></renamedLeaf>", withCode(new RenamedLeaf())).getCode());
    }

    public void testSetterOfGenericSuperclass() throws Exception {
        Text text = new Text();
        text.setValue("5");
        assertEquals("5", roundTrip("<text><value>5</value></text>", text).getValue());
    }

    public void testSetterOfGenericSuperclassInAnonymousSubclass() throws Exception {
        AnonymousText text = new AnonymousText();
        text.setValue("5");
        assertEquals("5", roundTrip("<anonymousText><value>5</value></anonymousText>", text).getValue());
    }

    public void testSetterWithSupertype() throws Exception {
        Names names = new Names();
        names.setNames(new ArrayList<>(List.of("a", "b")));
        assertEquals(List.of("a", "b"), roundTrip("<names><names>wire-a</names><names>wire-b</names></names>", names).getNames());
    }

    public void testAttributeWithInheritedText() throws Exception {
        assertLocalized(roundTrip("<label language=\"wire-5\">6</label>", localized(new Label())));
    }

    public void testRenamedAttributeWithInheritedText() throws Exception {
        assertLocalized(roundTrip("<renamedLabel lang=\"wire-5\">6</renamedLabel>", localized(new RenamedLabel())));
        assertLocalized(roundTrip("<anonymousLabel lang=\"wire-5\">6</anonymousLabel>", localized(new AnonymousLabel())));
    }

    /**
     * The specification doesn't allow XmlValue in a class which extends another one.
     */
    public void testText() throws Exception {
        try {
            JAXBContextFactory.createContext(new Class<?>[] {AdaptedText.class}, null);
            fail("An exception was expected.");
        } catch (JAXBException e) {
            assertTrue(e.toString(), e.toString().contains("EclipseLink-50011"));
        }
    }

    private static <T extends Base> T withCode(T object) {
        object.setCode("A");
        return object;
    }

    private static <T extends Localized> T localized(T object) {
        object.setLanguage("5");
        object.setText("6");
        return object;
    }

    private static void assertLocalized(Localized localized) {
        assertEquals("5", localized.getLanguage());
        assertEquals("6", localized.getText());
    }

    public static class IntegerAdapter extends XmlAdapter<Integer, String> {

        @Override
        public Integer marshal(String value) {
            return value == null ? null : Integer.valueOf(value);
        }

        @Override
        public String unmarshal(Integer value) {
            return value == null ? null : value.toString();
        }
    }

    public static class Base {

        private String code;

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }
    }

    @XmlRootElement
    public static class Child extends Base {

        @Override
        @XmlJavaTypeAdapter(PrefixAdapter.class)
        public String getCode() {
            return super.getCode();
        }
    }

    @XmlRootElement
    public static class Envelope {
        public Base item;
    }

    @XmlRootElement
    @XmlType(name = "")
    public static class Leaf extends Child {
    }

    public static class Renamed extends Base {

        @Override
        @XmlElement(name = "adapted")
        @XmlJavaTypeAdapter(PrefixAdapter.class)
        public String getCode() {
            return super.getCode();
        }
    }

    @XmlRootElement
    @XmlType(name = "")
    public static class RenamedLeaf extends Renamed {
    }

    public static class Generic<T> {

        private T value;

        public T getValue() {
            return value;
        }

        public void setValue(T value) {
            this.value = value;
        }
    }

    @XmlRootElement
    public static class Text extends Generic<String> {

        @Override
        @XmlJavaTypeAdapter(IntegerAdapter.class)
        public String getValue() {
            return super.getValue();
        }
    }

    @XmlRootElement
    @XmlType(name = "")
    public static class AnonymousText extends Text {
    }

    public static class GenericNames<T> {

        private List<T> names;

        public List<T> getNames() {
            return names;
        }

        public void setNames(List<T> names) {
            this.names = names;
        }
    }

    @XmlRootElement
    public static class Names extends GenericNames<String> {

        @Override
        @XmlJavaTypeAdapter(PrefixAdapter.class)
        public ArrayList<String> getNames() {
            return (ArrayList<String>) super.getNames();
        }
    }

    public static class Localized {

        private String text;
        private String language;

        @XmlValue
        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }

        @XmlAttribute
        public String getLanguage() {
            return language;
        }

        public void setLanguage(String language) {
            this.language = language;
        }
    }

    @XmlRootElement
    public static class Label extends Localized {

        @Override
        @XmlAttribute
        @XmlJavaTypeAdapter(PrefixAdapter.class)
        public String getLanguage() {
            return super.getLanguage();
        }
    }

    @XmlRootElement
    public static class RenamedLabel extends Localized {

        @Override
        @XmlAttribute(name = "lang")
        @XmlJavaTypeAdapter(PrefixAdapter.class)
        public String getLanguage() {
            return super.getLanguage();
        }
    }

    @XmlRootElement
    @XmlType(name = "")
    public static class AnonymousLabel extends RenamedLabel {
    }

    @XmlRootElement
    public static class AdaptedText extends Localized {

        @Override
        @XmlValue
        @XmlJavaTypeAdapter(PrefixAdapter.class)
        public String getText() {
            return super.getText();
        }
    }
}
