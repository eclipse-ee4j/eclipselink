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
package org.eclipse.persistence.jpa.test.query.model;

import jakarta.persistence.ColumnResult;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.NamedNativeQuery;
import jakarta.persistence.QueryHint;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

@Entity
@Table(name = "NATIVE_OBJECT_ITEM")
@NamedNativeQuery(name = "NativeObjectItem.column",
        query = "SELECT NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID")
@NamedNativeQuery(name = "NativeObjectItem.columns",
        query = "SELECT ID, NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID")
@NamedNativeQuery(name = "NativeObjectItem.parameter",
        query = "SELECT NAME FROM NATIVE_OBJECT_ITEM WHERE ID = ?1")
@NamedNativeQuery(name = "NativeObjectItem.hint",
        query = "SELECT NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID",
        hints = @QueryHint(name = "eclipselink.jdbc.max-rows", value = "1"))
@NamedNativeQuery(name = "NativeObjectItem.object",
        query = "SELECT NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID", resultClass = Object.class)
@NamedNativeQuery(name = "NativeObjectItem.objects",
        query = "SELECT ID, NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID", resultClass = Object.class)
@NamedNativeQuery(name = "NativeObjectItem.entity",
        query = "SELECT ID, NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID", resultClass = NativeObjectItem.class)
@NamedNativeQuery(name = "NativeObjectItem.record",
        query = "SELECT ID, NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID", resultClass = NativeObjectResults.Row.class)
@NamedNativeQuery(name = "NativeObjectItem.child",
        query = "SELECT ID, NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID", resultClass = NativeObjectResults.Child.class)
@NamedNativeQuery(name = "NativeObjectItem.string",
        query = "SELECT NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID", resultClass = String.class)
@NamedNativeQuery(name = "NativeObjectItem.characters",
        query = "SELECT NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID", resultClass = Character[].class)
@NamedNativeQuery(name = "NativeObjectItem.long",
        query = "SELECT ID FROM NATIVE_OBJECT_ITEM ORDER BY ID", resultClass = Long.class)
@NamedNativeQuery(name = "NativeObjectItem.int",
        query = "SELECT ID FROM NATIVE_OBJECT_ITEM ORDER BY ID", resultClass = int.class)
@NamedNativeQuery(name = "NativeObjectItem.decimalAsInteger",
        query = "SELECT CAST(1.75 AS DECIMAL(5, 2)) FROM NATIVE_OBJECT_ITEM WHERE ID = 1", resultClass = Integer.class)
@NamedNativeQuery(name = "NativeObjectItem.decimalAsInt",
        query = "SELECT CAST(1.75 AS DECIMAL(5, 2)) FROM NATIVE_OBJECT_ITEM WHERE ID = 1", resultClass = int.class)
@NamedNativeQuery(name = "NativeObjectItem.offset",
        query = "SELECT CAST('2024-06-03 12:15:30+02:00' AS TIMESTAMP WITH TIME ZONE) FROM NATIVE_OBJECT_ITEM WHERE ID = 1",
        resultClass = LocalDateTime.class)
@NamedNativeQuery(name = "NativeObjectItem.cached",
        query = "SELECT ID, NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID",
        hints = @QueryHint(name = "eclipselink.query-results-cache", value = "true"))
@NamedNativeQuery(name = "NativeObjectItem.cachedEntity",
        query = "SELECT ID, NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID", resultClass = NativeObjectItem.class,
        hints = @QueryHint(name = "eclipselink.query-results-cache", value = "true"))
@NamedNativeQuery(name = "NativeObjectItem.mapping",
        query = "SELECT ID, NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID",
        columns = @ColumnResult(name = "NAME", type = String.class))
public class NativeObjectItem extends NativeObjectResults.Base implements NativeObjectResults.Named {

    @Id
    private int id;

    private String name;

    protected NativeObjectItem() {
    }

    public NativeObjectItem(int id, String name) {
        this.id = id;
        this.name = name;
    }

    @Override
    public String getName() {
        return name;
    }
}
