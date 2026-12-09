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

// Contributors:
//     12/08/2026: Renat Safiullin
//       - 2759: Model whose schema is created by external DDL for truncate() tests
package org.eclipse.persistence.testing.models.jpa.persistence32;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Entities whose tables are created by the tests with plain DDL, not by schema
 * generation, so that the foreign key constraints of the schema differ from
 * what the mappings would produce:
 * <ul>
 * <li>{@link TruncateChild#parent} is referenced by a constraint with a name
 * assigned outside of EclipseLink and with {@code ON DELETE CASCADE}, which the
 * mapping does not declare;</li>
 * <li>{@link TruncateLinked#parent} has no database constraint at all;</li>
 * <li>{@link TruncateNode#parent} is a nullable self reference;</li>
 * <li>the {@code PERSISTENCE32_T_OUTSIDE} table is not mapped: it references
 * {@link TruncateParent} from outside of the persistence unit.</li>
 * </ul>
 */
public class TruncateSchemaModel {

    private TruncateSchemaModel() {
    }

    /**
     * Referenced by foreign keys declared in the schema of the other entities.
     */
    @Entity
    @Table(name = "PERSISTENCE32_T_PARENT")
    public static class TruncateParent {

        @Id
        @Column(name = "ID")
        private int id;

        @Column(name = "NAME")
        private String name;

        public TruncateParent() {
        }

        public TruncateParent(int id, String name) {
            this.id = id;
            this.name = name;
        }

        public int getId() {
            return id;
        }

        public String getName() {
            return name;
        }
    }

    /**
     * References the parent with the constraint {@code FK_T_CHILD_PARENT},
     * {@code ON DELETE CASCADE} in the schema while the mapping has no cascade.
     */
    @Entity
    @Table(name = "PERSISTENCE32_T_CHILD")
    public static class TruncateChild {

        @Id
        @Column(name = "ID")
        private int id;

        @ManyToOne
        @JoinColumn(name = "PARENT_ID")
        private TruncateParent parent;

        public TruncateChild() {
        }

        public TruncateChild(int id, TruncateParent parent) {
            this.id = id;
            this.parent = parent;
        }

        public int getId() {
            return id;
        }

        public TruncateParent getParent() {
            return parent;
        }
    }

    /**
     * References the parent in the mapping only: the schema declares no foreign
     * key for {@code OTHER_ID}.
     */
    @Entity
    @Table(name = "PERSISTENCE32_T_LINKED")
    public static class TruncateLinked {

        @Id
        @Column(name = "ID")
        private int id;

        @ManyToOne
        @JoinColumn(name = "OTHER_ID")
        private TruncateParent parent;

        public TruncateLinked() {
        }

        public TruncateLinked(int id, TruncateParent parent) {
            this.id = id;
            this.parent = parent;
        }

        public int getId() {
            return id;
        }

        public TruncateParent getParent() {
            return parent;
        }
    }

    /**
     * References itself with the constraint {@code FK_T_NODE_PARENT} declared on
     * the nullable column {@code PARENT_ID}.
     */
    @Entity
    @Table(name = "PERSISTENCE32_T_NODE")
    public static class TruncateNode {

        @Id
        @Column(name = "ID")
        private int id;

        @ManyToOne(optional = true)
        @JoinColumn(name = "PARENT_ID")
        private TruncateNode parent;

        public TruncateNode() {
        }

        public TruncateNode(int id, TruncateNode parent) {
            this.id = id;
            this.parent = parent;
        }

        public int getId() {
            return id;
        }

        public TruncateNode getParent() {
            return parent;
        }
    }

}
