/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.jpa.metamodel.model;

import jakarta.persistence.ColumnResult;
import jakarta.persistence.ConstructorResult;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityResult;
import jakarta.persistence.FetchType;
import jakarta.persistence.FieldResult;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.NamedAttributeNode;
import jakarta.persistence.NamedEntityGraph;
import jakarta.persistence.NamedNativeQuery;
import jakarta.persistence.NamedNativeStatement;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.NamedStatement;
import jakarta.persistence.NamedStoredProcedureQuery;
import jakarta.persistence.PessimisticLockScope;
import jakarta.persistence.QueryFlushMode;
import jakarta.persistence.QueryHint;
import jakarta.persistence.SqlResultSetMapping;
import jakarta.persistence.StatementReference;
import jakarta.persistence.Table;
import jakarta.persistence.TypedQueryReference;
import jakarta.persistence.Version;
import jakarta.persistence.metamodel.SingularAttribute;
import jakarta.persistence.metamodel.StaticMetamodel;
import jakarta.persistence.sql.ResultSetMapping;

/** Entities with named queries, statements, entity graphs and result set mappings, and their metamodel classes. */
public final class NamedDeclarationModels {

    private NamedDeclarationModels() {
    }

    @MappedSuperclass
    @NamedQuery(name = "nd.inherited", query = "SELECT i FROM NdItem i ORDER BY i.id", resultClass = Item.class)
    public abstract static class Base {
        @Id
        public int id;
        public String name;
    }

    @Entity(name = "NdItem")
    @Table(name = "JPA_ND_ITEM")
    @NamedQuery(name = "nd.typed", query = "SELECT i FROM NdItem i WHERE i.name = :name", resultClass = Item.class,
            hints = @QueryHint(name = "jakarta.persistence.query.timeout", value = "5000"))
    @NamedQuery(name = "nd-untyped", query = "SELECT i FROM NdItem i ORDER BY i.id")
    @NamedQuery(name = "nd.pairs", query = "SELECT i.id, i.name FROM NdItem i ORDER BY i.id")
    @NamedQuery(name = "nd.count", query = "SELECT i.id FROM NdItem i ORDER BY i.id", resultClass = Integer.class)
    @NamedNativeQuery(name = "nd.nativeRow", query = "SELECT ID, NAME FROM JPA_ND_ITEM ORDER BY ID", resultSetMapping = "nd.row")
    @NamedNativeQuery(name = "nd.nativeAny", query = "SELECT ID, NAME FROM JPA_ND_ITEM ORDER BY ID")
    @NamedNativeQuery(name = "nd.nativeSingle", query = "SELECT NAME FROM JPA_ND_ITEM ORDER BY ID")
    @NamedStatement(name = "nd.rename", statement = "UPDATE NdItem i SET i.name = :name WHERE i.id = :id",
            hints = @QueryHint(name = "jakarta.persistence.query.timeout", value = "6000"))
    @NamedNativeStatement(name = "nd.nativeRename", statement = "UPDATE JPA_ND_ITEM SET NAME = 'native' WHERE ID = ?1")
    @NamedQuery(name = "nd.options", query = "SELECT i FROM NdItem i ORDER BY i.id", resultClass = Item.class, entityGraph = "nd.parent",
            lockMode = LockModeType.PESSIMISTIC_READ, lockScope = PessimisticLockScope.EXTENDED, flush = QueryFlushMode.NO_FLUSH)
    @NamedQuery(name = "nd.hints", query = "SELECT i FROM NdItem i ORDER BY i.id", resultClass = Item.class, entityGraph = "NdItem",
            flush = QueryFlushMode.FLUSH, hints = {@QueryHint(name = "jakarta.persistence.fetchgraph", value = "nd.parent"),
                    @QueryHint(name = "eclipselink.flush", value = "false")})
    @NamedQuery(name = "nd.graph", query = "SELECT i FROM NdItem i ORDER BY i.id", resultClass = Item.class, entityGraph = "nd.parent")
    @NamedNativeQuery(name = "nd.nativeOptions", query = "SELECT NAME FROM JPA_ND_ITEM ORDER BY ID", resultClass = String.class,
            flush = QueryFlushMode.NO_FLUSH)
    @NamedQuery(name = "nd.delete", query = "DELETE FROM NdItem i")
    @NamedStatement(name = "nd-delete", statement = "DELETE FROM NdItem i WHERE i.id = 2")
    @NamedNativeStatement(name = "nd-remove", statement = "DELETE FROM JPA_ND_ITEM WHERE ID = 2")
    @NamedNativeQuery(name = "nd_remove", query = "DELETE FROM JPA_ND_ITEM")
    @NamedEntityGraph(name = "nd.parent", attributeNodes = @NamedAttributeNode("parent"))
    @NamedEntityGraph
    @SqlResultSetMapping(name = "nd.row", classes = @ConstructorResult(targetClass = Row.class,
            columns = {@ColumnResult(name = "ID", type = Integer.class), @ColumnResult(name = "NAME", type = String.class)}))
    @SqlResultSetMapping(name = "nd.entity", entities = @EntityResult(entityClass = Item.class))
    @SqlResultSetMapping(name = "nd.fields", entities = @EntityResult(entityClass = Item.class, fields = {
            @FieldResult(name = "id", column = "I"), @FieldResult(name = "name", column = "N"),
            @FieldResult(name = "parent", column = "P"), @FieldResult(name = "size.width", column = "W")}))
    @SqlResultSetMapping(name = "nd.name", columns = @ColumnResult(name = "NAME", type = String.class))
    @SqlResultSetMapping(name = "nd.several", entities = @EntityResult(entityClass = Item.class), columns = @ColumnResult(name = "NAME"))
    public static class Item extends Base {
        @ManyToOne(fetch = FetchType.LAZY)
        public Item parent;
        @Embedded
        public Size size = new Size();

        public Item() {
        }

        public Item(int id, String name, Item parent) {
            this.id = id;
            this.name = name;
            this.parent = parent;
        }
    }

    @Embeddable
    @NamedQuery(name = "nd.sized", query = "SELECT i FROM NdItem i WHERE i.size.width > 0", resultClass = Item.class)
    @NamedStatement(name = "nd.shrink", statement = "UPDATE NdItem i SET i.size.width = 0")
    @SqlResultSetMapping(name = "nd.width", columns = @ColumnResult(name = "WIDTH", type = Integer.class))
    public static class Size {
        private int width;

        public int getWidth() {
            return width;
        }

        public void setWidth(int width) {
            this.width = width;
        }
    }

    /** Has a query and a graph whose fields have the same names as those of Item. */
    @Entity(name = "NdOther")
    @Table(name = "JPA_ND_OTHER")
    @NamedQuery(name = "nd_typed", query = "SELECT o FROM NdOther o", resultClass = Other.class)
    @NamedEntityGraph(name = "nd_parent")
    public static class Other {
        @Id
        public int id;
    }

    /** Is not in the persistence unit of the other entities, its queries are added by the tests. */
    @Entity(name = "NdVersioned")
    @Table(name = "JPA_ND_VERSIONED")
    public static class Versioned {
        @Id
        public int id;
        public String name;
        @Version
        public int version;
    }

    /** Is not a managed class, but belongs to the persistence unit. */
    @NamedQuery(name = "nd.unmanaged", query = "SELECT i FROM NdItem i ORDER BY i.id", resultClass = Item.class)
    @NamedStatement(name = "nd.unmanagedDelete", statement = "DELETE FROM NdItem i WHERE i.id = 2")
    @NamedStoredProcedureQuery(name = "nd.unmanagedProcedure", procedureName = "JPA_ND_PROCEDURE")
    @NamedStoredProcedureQuery(name = "nd.procedureRows", procedureName = "JPA_ND_ROWS", resultClasses = Item.class)
    @NamedStoredProcedureQuery(name = "nd.procedureNames", procedureName = "JPA_ND_NAMES", resultSetMappings = "nd.unmanagedName")
    @NamedStoredProcedureQuery(name = "nd.procedureArrays", procedureName = "JPA_ND_NAMES")
    @NamedStoredProcedureQuery(name = "nd.procedureRename", procedureName = "JPA_ND_RENAME")
    @SqlResultSetMapping(name = "nd.unmanagedName", columns = @ColumnResult(name = "NAME", type = String.class))
    public interface Queries {
    }

    public record Row(Integer id, String name) {
    }

    @StaticMetamodel(Base.class)
    public abstract static class Base_ {
        public static volatile TypedQueryReference<Item> _nd_inherited_;
    }

    @StaticMetamodel(Item.class)
    public abstract static class Item_ extends Base_ {
        public static volatile SingularAttribute<Item, Item> parent;
        public static volatile TypedQueryReference<Item> _nd_typed_;
        public static volatile TypedQueryReference<Object> _nd_untyped_;
        public static volatile TypedQueryReference<Object[]> _nd_pairs_;
        public static volatile TypedQueryReference<Integer> _nd_count_;
        public static volatile TypedQueryReference<Row> _nd_nativeRow_;
        public static volatile TypedQueryReference<Object> _nd_nativeAny_;
        public static volatile TypedQueryReference<Object> _nd_nativeSingle_;
        public static volatile TypedQueryReference<Item> _nd_options_;
        public static volatile TypedQueryReference<Item> _nd_hints_;
        public static volatile TypedQueryReference<Item> _nd_graph_;
        public static volatile TypedQueryReference<String> _nd_nativeOptions_;
        public static volatile StatementReference _nd_delete_;
        public static volatile StatementReference _nd_remove_;
        public static volatile StatementReference _nd_rename_;
        public static volatile StatementReference _nd_nativeRename_;
        public static volatile EntityGraph<Item> _nd_parent;
        public static volatile EntityGraph<Item> _NdItem;
        public static volatile ResultSetMapping<Row> _nd_row;
        public static volatile ResultSetMapping<Item> _nd_entity;
        public static volatile ResultSetMapping<Item> _nd_fields;
        public static volatile ResultSetMapping<String> _nd_name;
        public static volatile ResultSetMapping<Object[]> _nd_several;
    }

    @StaticMetamodel(Size.class)
    public abstract static class Size_ {
        public static volatile TypedQueryReference<Item> _nd_sized_;
        public static volatile StatementReference _nd_shrink_;
        public static volatile ResultSetMapping<Integer> _nd_width;
    }

    @StaticMetamodel(Queries.class)
    public abstract static class Queries_ {
        public static final String QUERY_ND_UNMANAGED = "nd.unmanaged";
        public static volatile TypedQueryReference<Item> _nd_unmanaged_;
        public static volatile TypedQueryReference<Item> _nd_procedureRows_;
        public static volatile TypedQueryReference<String> _nd_procedureNames_;
        public static volatile TypedQueryReference<Object[]> _nd_procedureArrays_;
        public static volatile StatementReference _nd_unmanagedDelete_;
        public static volatile ResultSetMapping<String> _nd_unmanagedName;
    }

    @StaticMetamodel(Other.class)
    public abstract static class Other_ {
        public static volatile TypedQueryReference<Other> _nd_typed_;
        public static volatile EntityGraph<Other> _nd_parent;
    }
}
