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
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.ddl.model.mapping;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import jakarta.persistence.TableGenerator;
import jakarta.persistence.UniqueConstraint;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Root of a JOINED hierarchy in schema SM3076_MAPA, with a secondary table, a table generator, a unique
 * constraint, an index, a collection table, a join table, and a foreign key to a table in SM3076_MAPB.
 */
@Entity
@Inheritance(strategy = InheritanceType.JOINED)
@Table(name = "SM_MAP_OWNER", schema = MapSchemas.A,
        uniqueConstraints = @UniqueConstraint(name = "SM_MAP_OWNER_CODE_UQ", columnNames = "CODE"),
        indexes = @Index(name = "SM_MAP_OWNER_NAME_IX", columnList = "NAME"))
@SecondaryTable(name = "SM_MAP_OWNER_EXT", schema = MapSchemas.A)
public class MapOwner {
    @Id
    @GeneratedValue(strategy = GenerationType.TABLE, generator = "SM_MAP_TABLE_GEN")
    @TableGenerator(name = "SM_MAP_TABLE_GEN", table = "SM_MAP_SEQ", schema = MapSchemas.A,
            pkColumnName = "SEQ_NAME", valueColumnName = "SEQ_COUNT", allocationSize = 1)
    @Column(name = "ID")
    public long id;

    @Column(name = "CODE")
    public String code;

    @Column(name = "NAME")
    public String name;

    @Column(name = "NOTE", table = "SM_MAP_OWNER_EXT")
    public String note;

    @ElementCollection
    @CollectionTable(name = "SM_MAP_TAGS", schema = MapSchemas.A, joinColumns = @JoinColumn(name = "OWNER_ID"))
    @Column(name = "TAG")
    public Set<String> tags = new HashSet<>();

    @ManyToMany
    @JoinTable(name = "SM_MAP_OWNER_PART", schema = MapSchemas.A,
            joinColumns = @JoinColumn(name = "OWNER_ID"), inverseJoinColumns = @JoinColumn(name = "PART_ID"))
    public List<MapPart> parts = new ArrayList<>();

    @ManyToOne
    @JoinColumn(name = "REF_ID")
    public MapRef ref;
}
