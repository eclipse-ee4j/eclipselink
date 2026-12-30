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
package org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.AdditionalCriteria;

import static jakarta.persistence.ConstraintMode.NO_CONSTRAINT;

/**
 * The additional criteria need a subquery.
 */
@Entity
@Table(name="JPA_AC_POUCH")
@AdditionalCriteria("this.contents IS EMPTY")
public class Pouch {
    @Id
    @GeneratedValue
    public Integer id;

    @ManyToMany
    @JoinTable(name="JPA_AC_POUCH_NUT", inverseForeignKey=@ForeignKey(NO_CONSTRAINT))
    public List<Nut> contents = new ArrayList<>();
}
