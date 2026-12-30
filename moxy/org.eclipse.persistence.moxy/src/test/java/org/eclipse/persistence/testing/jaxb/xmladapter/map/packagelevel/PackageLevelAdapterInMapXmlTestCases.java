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
package org.eclipse.persistence.testing.jaxb.xmladapter.map.packagelevel;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import javax.xml.transform.stream.StreamSource;

import org.eclipse.persistence.jaxb.JAXBContextProperties;
import org.eclipse.persistence.testing.jaxb.JAXBWithJSONTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.map.classlevel.Sku;
import org.eclipse.persistence.testing.jaxb.xmladapter.map.packagelevel.external.Plan;

/**
 * The bindings of the package have adapters for the types of the keys and values of maps.
 */
public class PackageLevelAdapterInMapXmlTestCases extends JAXBWithJSONTestCases {

    private static final String RESOURCES = "org/eclipse/persistence/testing/jaxb/xmladapter/map/packagelevel/";

    public PackageLevelAdapterInMapXmlTestCases(String name) throws Exception {
        super(name);
        setClasses(new Class<?>[] {Plan.class});
        setControlDocument(RESOURCES + "plan.xml");
        setControlJSON(RESOURCES + "plan.json");
    }

    @Override
    protected Object getControlObject() {
        Plan plan = new Plan();
        plan.starts.put(new Room(1), Instant.ofEpochSecond(1));
        plan.rooms.put(Instant.ofEpochSecond(2), new Room(2));
        plan.breaks.put("short", List.of(Instant.ofEpochSecond(3), Instant.ofEpochSecond(4)));
        plan.items.put("chair", new Sku(5));
        return plan;
    }

    @Override
    public Map<String, Object> getProperties() {
        return Map.of(JAXBContextProperties.OXM_METADATA_SOURCE,
                new StreamSource(ClassLoader.getSystemResourceAsStream(RESOURCES + "plan-oxm.xml")));
    }

    public void testSchemaGen() throws Exception {
        testSchemaGen(List.of(ClassLoader.getSystemResourceAsStream(RESOURCES + "schema.xsd")));
    }
}
