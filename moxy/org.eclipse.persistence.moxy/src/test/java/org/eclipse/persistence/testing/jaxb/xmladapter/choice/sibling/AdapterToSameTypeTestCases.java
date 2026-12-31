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
package org.eclipse.persistence.testing.jaxb.xmladapter.choice.sibling;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import jakarta.xml.bind.annotation.XmlElement;
import jakarta.xml.bind.annotation.XmlElements;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlType;

import org.eclipse.persistence.jaxb.JAXBContextProperties;
import org.eclipse.persistence.testing.jaxb.xmladapter.AdapterRoundTripTestCases;

/**
 * An adapter which changes the value of a choice, but not its type.
 */
public class AdapterToSameTypeTestCases extends AdapterRoundTripTestCases {

    public AdapterToSameTypeTestCases(String name) {
        super(name);
    }

    public void testStringAdapter() throws Exception {
        String bindings = """
                <xml-bindings xmlns="http://www.eclipse.org/eclipselink/xsds/persistence/oxm" package-name="java.lang">
                    <java-types>
                        <java-type name="String">
                            <xml-java-type-adapter value="%s"/>
                        </java-type>
                    </java-types>
                </xml-bindings>""".formatted(PrefixAdapter.class.getName());
        Choices choices = new Choices();
        choices.plain = "a";
        choices.single = "b";
        choices.many.addAll(List.of("c", 1));
        Choices copy = roundTrip("<choices><plain>wire-a</plain><string>wire-b</string><text>wire-c</text><number>1</number></choices>", choices,
                Map.of(JAXBContextProperties.OXM_METADATA_SOURCE, new StringReader(bindings)), Choices.class);
        assertEquals("a", copy.plain);
        assertEquals("b", copy.single);
        assertEquals(List.of("c", 1), copy.many);
    }

    @XmlRootElement
    @XmlType(propOrder = {"plain", "single", "many"})
    public static class Choices {

        public String plain;

        @XmlElements({
            @XmlElement(name = "string", type = String.class),
            @XmlElement(name = "integer", type = Integer.class)
        })
        public Object single;

        @XmlElements({
            @XmlElement(name = "text", type = String.class),
            @XmlElement(name = "number", type = Integer.class)
        })
        public List<Object> many = new ArrayList<>();
    }
}
