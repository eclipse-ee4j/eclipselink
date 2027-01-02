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
package org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.JoinFetch;
import org.eclipse.persistence.annotations.JoinFetchType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static jakarta.persistence.ConstraintMode.NO_CONSTRAINT;

/**
 * Has relationships to entities with different kinds of additional criteria.
 * There are no foreign keys to the tables that AdvancedTableCreator replaces. They would keep the tests of other modules
 * from dropping these tables if they use the same database.
 */
@Entity
@Table(name="JPA_AC_TOOLBOX")
public class Toolbox {
    @Id
    @GeneratedValue
    public Integer id;

    /** The criteria of the target uses a relationship. */
    @OneToMany(fetch=FetchType.EAGER)
    @JoinFetch(JoinFetchType.OUTER)
    @JoinColumn(name="TOOLBOX_ID")
    public List<Bolt> bolts = new ArrayList<>();

    /** The target is joined with a relation table. */
    @ManyToMany
    @JoinTable(name="JPA_AC_TOOLBOX_USER", inverseForeignKey=@ForeignKey(NO_CONSTRAINT))
    public List<Student> users = new ArrayList<>();

    /** The key and the target are joined with a relation table. */
    @ManyToMany
    @JoinTable(name="JPA_AC_TOOLBOX_BORROWER", inverseForeignKey=@ForeignKey(NO_CONSTRAINT))
    @MapKeyJoinColumn(name="NUT_ID", foreignKey=@ForeignKey(NO_CONSTRAINT))
    public Map<Nut, Student> borrowers = new HashMap<>();

    /** The criteria of the target has a subquery. */
    @ManyToOne(fetch=FetchType.LAZY)
    @JoinColumn(foreignKey=@ForeignKey(NO_CONSTRAINT))
    public Rabbit mascot;

    /** The criteria of the target uses a field of its second table. */
    @ManyToOne(fetch=FetchType.LAZY)
    @JoinColumn(foreignKey=@ForeignKey(NO_CONSTRAINT))
    public Sandwich lunch;

    /** The criteria of the target have literals. */
    @OneToMany
    @JoinColumn(name="TOOLBOX_ID")
    public List<Lid> lids = new ArrayList<>();

    /** The criteria of the target navigate to an entity whose own criteria have literals. */
    @OneToMany
    @JoinColumn(name="TOOLBOX_ID")
    public List<Hinge> hinges = new ArrayList<>();

    /** The criteria of the target have a parameter for an attribute with a converter. */
    @OneToMany
    @JoinColumn(name="TOOLBOX_ID")
    public List<Latch> latches = new ArrayList<>();

    /** The criteria of the target lead back to the same entity. */
    @OneToMany
    @JoinColumn(name="TOOLBOX_ID")
    public List<Helper> helpers = new ArrayList<>();

    /** The criteria of the targets have a subquery. */
    @ManyToOne
    public Pouch emptyPouch;

    @ManyToOne
    public Pouch fullPouch;

    /** The criteria of the target have a subquery on the same entity. */
    @OneToMany
    @JoinColumn(name="TOOLBOX_ID")
    public List<Manual> manuals = new ArrayList<>();

    /** The criteria of the target have a parameter in a subquery. */
    @OneToMany
    @JoinColumn(name="TOOLBOX_ID")
    public List<Permit> permits = new ArrayList<>();

    /** The criteria of the target have a parameter in a subquery of another subquery. */
    @OneToMany
    @JoinColumn(name="TOOLBOX_ID")
    public List<Licence> licences = new ArrayList<>();

    /** The target belongs to a tenant. */
    @OneToMany
    @JoinColumn(name="TOOLBOX_ID")
    public List<Volume> volumes = new ArrayList<>();

    /** The criteria of the target have a parameter and an attribute in a list. */
    @OneToMany
    @JoinColumn(name="TOOLBOX_ID")
    public List<Ticket> tickets = new ArrayList<>();

    /** The criteria of the target refer to it in the ON clause of a subquery. */
    @OneToMany
    @JoinColumn(name="TOOLBOX_ID")
    public List<Voucher> vouchers = new ArrayList<>();

    /** The criteria of the target refer to it in the HAVING clause of a subquery. */
    @OneToMany
    @JoinColumn(name="TOOLBOX_ID")
    @OrderColumn(name="RECEIPT_ORDER")
    public List<Receipt> receipts = new ArrayList<>();

    /** The criteria of the target have a parameter for an attribute with a converter that changes the value. */
    @OneToMany
    @JoinColumn(name="TOOLBOX_ID")
    public List<Inspection> inspections = new ArrayList<>();

    /** Used by the criteria of Voucher. */
    @ManyToOne(fetch=FetchType.LAZY)
    @JoinColumn(foreignKey=@ForeignKey(NO_CONSTRAINT))
    public Nut spareNut;
}
