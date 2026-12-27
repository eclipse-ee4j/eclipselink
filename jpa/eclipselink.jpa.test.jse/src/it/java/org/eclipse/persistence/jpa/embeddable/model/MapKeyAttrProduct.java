/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

// Contributors:
//     12/06/2026: Doug Clarke
//       - #2856: map-keyed element collections of embeddables with equal values
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.jpa.embeddable.model;

import java.util.HashMap;
import java.util.Map;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Convert;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.Table;

@Entity
@Table(name = "MKA_PRODUCT")
public class MapKeyAttrProduct {

    @Id
    private long id;

    private String name;

    @ElementCollection
    @CollectionTable(name = "MKA_PRODUCT_ATTR", joinColumns = @JoinColumn(name = "PRODUCT_ID"))
    @MapKeyColumn(name = "ATTR_KEY")
    private Map<String, MapKeyAttr> attributes = new HashMap<>();

    @ElementCollection
    @CollectionTable(name = "MKA_PRODUCT_CAT_ATTR", joinColumns = @JoinColumn(name = "PRODUCT_ID"))
    @MapKeyJoinColumn(name = "CATEGORY_ID")
    private Map<MapKeyAttrCategory, MapKeyAttr> categoryAttributes = new HashMap<>();

    @ElementCollection
    @CollectionTable(name = "MKA_PRODUCT_CODE_ATTR", joinColumns = @JoinColumn(name = "PRODUCT_ID"))
    private Map<MapKeyAttrCode, MapKeyAttr> codeAttributes = new HashMap<>();

    @ElementCollection
    @CollectionTable(name = "MKA_PRODUCT_BIN_ATTR", joinColumns = @JoinColumn(name = "PRODUCT_ID"))
    @MapKeyColumn(name = "BIN_KEY")
    @Convert(attributeName = "key", converter = MapKeyAttrBinaryConverter.class)
    private Map<String, MapKeyAttr> binaryKeyAttributes = new HashMap<>();

    public MapKeyAttrProduct() {
    }

    public MapKeyAttrProduct(long id, String name) {
        this.id = id;
        this.name = name;
    }

    public long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Map<String, MapKeyAttr> getAttributes() {
        return attributes;
    }

    public Map<MapKeyAttrCategory, MapKeyAttr> getCategoryAttributes() {
        return categoryAttributes;
    }

    public Map<MapKeyAttrCode, MapKeyAttr> getCodeAttributes() {
        return codeAttributes;
    }

    public Map<String, MapKeyAttr> getBinaryKeyAttributes() {
        return binaryKeyAttributes;
    }
}
