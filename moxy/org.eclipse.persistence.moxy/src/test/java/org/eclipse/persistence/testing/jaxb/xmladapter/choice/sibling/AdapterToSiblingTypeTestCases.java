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

import java.util.List;

import org.eclipse.persistence.testing.jaxb.JAXBWithJSONTestCases;

/**
 * The adapter of one choice converts to the type of another choice.
 */
public class AdapterToSiblingTypeTestCases extends JAXBWithJSONTestCases {

    private static final String RESOURCES = "org/eclipse/persistence/testing/jaxb/xmladapter/choice/sibling/";

    public AdapterToSiblingTypeTestCases(String name) throws Exception {
        super(name);
        setClasses(new Class<?>[] {Item.class});
        setControlDocument(RESOURCES + "item.xml");
        setControlJSON(RESOURCES + "item.json");
    }

    @Override
    protected Object getControlObject() {
        Item item = new Item();
        item.first = "plain";
        item.second = new Code(2);
        item.adapterFirst.addAll(List.of(new Code(3), "a"));
        item.adapterLast.addAll(List.of("b", new Code(4)));
        return item;
    }
}
