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

package org.eclipse.persistence.internal.jpa.weaving.nested;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Calls the nested classes. Used through a class loader which weaves the classes of this package.
 */
public final class NestedCases {

    private NestedCases() {
    }

    /** Each one writes the value to the attribute with the name after the colon. */
    public static Map<String, BiConsumer<Object, String>> writers() {
        Map<String, BiConsumer<Object, String>> cases = new LinkedHashMap<>();
        cases.put("static nested class:name", (item, value) -> new NestedItem.Editor((NestedItem) item).all(value));
        cases.put("constructor:name", (item, value) -> new NestedItem.Editor((NestedItem) item, value));
        cases.put("lambda in a nested class:name", (item, value) -> new NestedItem.Editor((NestedItem) item).lambda(value).run());
        cases.put("two levels:name", (item, value) -> new NestedItem.Editor((NestedItem) item).new Deeper().name(value));
        cases.put("inherited field:code", (item, value) -> new NestedItem.Editor((NestedItem) item).inherited(value));
        cases.put("nested in a mapped superclass:code", (item, value) -> NestedBase.BaseEditor.code((NestedItem) item, value));
        cases.put("private field of a mapped superclass:secret", (item, value) -> NestedBase.BaseEditor.secret((NestedItem) item, value));
        cases.put("anonymous class:name", (item, value) -> ((NestedItem) item).anonymousClass().accept(value));
        cases.put("local class:name", (item, value) -> ((NestedItem) item).localClass().accept(value));
        cases.put("inner class:name", (item, value) -> ((NestedItem) item).new Inner().name(value));
        cases.put("record:name", (item, value) -> new NestedItem.View((NestedItem) item, value).write());
        cases.put("interface:name", (item, value) -> NestedItem.Renamer.rename((NestedItem) item, value));
        cases.put("default method:name", (item, value) -> new NestedItem.Renamer() { }.renameDefault((NestedItem) item, value));
        cases.put("enum:name", (item, value) -> NestedItem.Mode.UPPER.write((NestedItem) item, value));
        cases.put("nested entity:name", (item, value) -> NestedItem.Part.item((NestedItem) item, value));
        return cases;
    }

    public static Map<String, BiConsumer<Object, String>> addressWriters() {
        return Map.of(
                "entity:street", (item, value) -> ((NestedItem) item).street(value),
                "nested in the embeddable:street", (item, value) ->
                        NestedItem.Address.AddressEditor.street(((NestedItem) item).getAddress(), value));
    }

    public static Map<String, BiConsumer<Object, String>> contentWriters() {
        return Map.of(
                "outer class:name", (content, value) -> NestedContainer.name((NestedContainer.Content) content, value),
                "class next to it:name", (content, value) -> NestedContainer.Sibling.name((NestedContainer.Content) content, value));
    }

    public static Map<String, BiConsumer<Object, String>> propertyWriters() {
        return Map.of("property access:name", (property, value) -> NestedProperty.Editor.name((NestedProperty) property, value));
    }

    public static Function<Object, Object> ownerReader() {
        return item -> NestedItem.Reader.owner((NestedItem) item);
    }

    public static Function<Object, Object> ownerRecordReader() {
        return item -> new NestedItem.View(null, null).apply((NestedItem) item);
    }

    public static Function<Object, Object> noteReader() {
        return item -> NestedItem.Reader.note((NestedItem) item);
    }

    public static Object build(String name) {
        return new NestedItem.Builder().name(name).owner(new NestedOwner()).build();
    }
}
