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
package org.eclipse.persistence.testing.jaxb.xmladapter.inheritance.override;

import java.util.ArrayList;
import java.util.List;

import javax.xml.namespace.QName;

import jakarta.xml.bind.JAXBElement;
import jakarta.xml.bind.annotation.XmlAttribute;
import jakarta.xml.bind.annotation.XmlElement;
import jakarta.xml.bind.annotation.XmlElementDecl;
import jakarta.xml.bind.annotation.XmlElements;
import jakarta.xml.bind.annotation.XmlEnumValue;
import jakarta.xml.bind.annotation.XmlRegistry;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlTransient;
import jakarta.xml.bind.annotation.XmlType;
import jakarta.xml.bind.annotation.XmlValue;
import jakarta.xml.bind.annotation.adapters.XmlAdapter;
import jakarta.xml.bind.annotation.adapters.XmlJavaTypeAdapter;

import org.eclipse.persistence.testing.jaxb.xmladapter.AdapterRoundTripTestCases;

/**
 * Tests adapters of overridden getters and of choices together with arrays, enums, transient classes and anonymous types.
 */
public class AdapterVariantsRoundTripTestCases extends AdapterRoundTripTestCases {

    public AdapterVariantsRoundTripTestCases(String name) {
        super(name);
    }

    public void testArrayItems() throws Exception {
        TokenCodes codes = new TokenCodes();
        codes.setCodes(new String[] {"A", "B"});
        TokenCodes copy = roundTrip("<tokenCodes><codes><text>A</text></codes><codes><text>B</text></codes></tokenCodes>", codes);
        assertEquals(List.of("A", "B"), List.of(copy.getCodes()));
    }

    public void testWholeArray() throws Exception {
        JoinedCodes codes = new JoinedCodes();
        codes.setCodes(new String[] {"A", "B"});
        JoinedCodes copy = roundTrip("<joinedCodes><codes><text>A,B</text></codes></joinedCodes>", codes);
        assertEquals(List.of("A", "B"), List.of(copy.getCodes()));
    }

    public void testUnorderedTypeWithInheritedList() throws Exception {
        Unordered object = new Unordered();
        object.setCode("A");
        object.tags.addAll(List.of("1", "2"));
        Unordered copy = roundTrip("<unordered><renamed>wire-A</renamed><tags>1</tags><tags>2</tags></unordered>", object);
        assertEquals("A", copy.getCode());
        assertEquals(object.tags, copy.tags);
    }

    public void testOverrideInTransientClass() throws Exception {
        Leaf leaf = new Leaf();
        leaf.setCode("A");
        assertEquals("A", roundTrip("<leaf><wireCode>wire-A</wireCode></leaf>", leaf).getCode());
    }

    public void testAnonymousTypeOfFactory() throws Exception {
        Label label = new Label();
        label.text = "Hello";
        label.setLanguage("en");
        JAXBElement<Label> copy = roundTrip("<label lang=\"wire-en\">Hello</label>", new ObjectFactory().createLabel(label), ObjectFactory.class, Label.class);
        assertEquals("Hello", copy.getValue().text);
        assertEquals("en", copy.getValue().getLanguage());
    }

    public void testEnumChoice() throws Exception {
        Choices choices = new Choices();
        choices.choice = Color.RED;
        choices.choices.add(Color.BLUE);
        choices.choices.add(3);
        Choices copy = roundTrip("<choices><color>red</color><a>blue</a><b>3</b></choices>", choices);
        assertEquals(Color.RED, copy.choice);
        assertEquals(choices.choices, copy.choices);
    }

    public static class Codes {

        private String[] codes;

        public String[] getCodes() {
            return codes;
        }

        public void setCodes(String[] codes) {
            this.codes = codes;
        }
    }

    public static class Token {

        public String text;

        public Token() {
        }

        Token(String text) {
            this.text = text;
        }
    }

    public static class TokenAdapter extends XmlAdapter<Token, String> {

        @Override
        public Token marshal(String value) {
            return value == null ? null : new Token(value);
        }

        @Override
        public String unmarshal(Token value) {
            return value == null ? null : value.text;
        }
    }

    public static class JoiningAdapter extends XmlAdapter<Token, String[]> {

        @Override
        public Token marshal(String[] value) {
            return value == null ? null : new Token(String.join(",", value));
        }

        @Override
        public String[] unmarshal(Token value) {
            return value == null ? null : value.text.split(",");
        }
    }

    @XmlRootElement
    public static class TokenCodes extends Codes {

        @Override
        @XmlJavaTypeAdapter(TokenAdapter.class)
        public String[] getCodes() {
            return super.getCodes();
        }
    }

    @XmlRootElement
    public static class JoinedCodes extends Codes {

        @Override
        @XmlJavaTypeAdapter(JoiningAdapter.class)
        public String[] getCodes() {
            return super.getCodes();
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

    public static class BaseWithList extends Base {

        public List<String> tags = new ArrayList<>();
    }

    @XmlRootElement
    @XmlType(propOrder = {})
    public static class Unordered extends BaseWithList {

        @Override
        @XmlElement(name = "renamed")
        @XmlJavaTypeAdapter(PrefixAdapter.class)
        public String getCode() {
            return super.getCode();
        }
    }

    @XmlTransient
    public static class Intermediate extends Base {

        @Override
        @XmlElement(name = "wireCode")
        @XmlJavaTypeAdapter(PrefixAdapter.class)
        public String getCode() {
            return super.getCode();
        }
    }

    @XmlRootElement
    public static class Leaf extends Intermediate {
    }

    public static class Data {

        @XmlValue
        public String text;
        private String language;

        @XmlAttribute
        public String getLanguage() {
            return language;
        }

        public void setLanguage(String language) {
            this.language = language;
        }
    }

    @XmlType(name = "")
    public static class Label extends Data {

        @Override
        @XmlAttribute(name = "lang")
        @XmlJavaTypeAdapter(PrefixAdapter.class)
        public String getLanguage() {
            return super.getLanguage();
        }
    }

    @XmlRegistry
    public static class ObjectFactory {

        @XmlElementDecl(name = "label")
        public JAXBElement<Label> createLabel(Label label) {
            return new JAXBElement<>(new QName("label"), Label.class, label);
        }
    }

    @XmlJavaTypeAdapter(ColorAdapter.class)
    public enum Color {
        @XmlEnumValue("red") RED,
        @XmlEnumValue("blue") BLUE
    }

    public static class ColorAdapter extends XmlAdapter<Color, Color> {

        @Override
        public Color marshal(Color value) {
            return value;
        }

        @Override
        public Color unmarshal(Color value) {
            return value;
        }
    }

    @XmlRootElement
    public static class Choices {

        @XmlElements({@XmlElement(name = "color", type = Color.class), @XmlElement(name = "n", type = Integer.class)})
        public Object choice;
        @XmlElements({@XmlElement(name = "a", type = Color.class), @XmlElement(name = "b", type = Integer.class)})
        public List<Object> choices = new ArrayList<>();
    }
}
