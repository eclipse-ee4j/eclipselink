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

import jakarta.persistence.Entity;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.AdditionalCriteria;

import static jakarta.persistence.ConstraintMode.NO_CONSTRAINT;

/**
 * The additional criteria have a parameter in a subquery.
 */
@Entity
@Table(name="JPA_AC_PERMIT")
@AdditionalCriteria("EXISTS (SELECT n.id FROM Nut n WHERE n.id = this.nut.id AND n.color = :NUT_COLOR)")
public class Permit {
    @Id
    @GeneratedValue
    public Integer id;

    @ManyToOne
    @JoinColumn(foreignKey=@ForeignKey(NO_CONSTRAINT))
    public Nut nut;

    public Permit() {
    }

    public Permit(Nut nut) {
        this.nut = nut;
    }
}
