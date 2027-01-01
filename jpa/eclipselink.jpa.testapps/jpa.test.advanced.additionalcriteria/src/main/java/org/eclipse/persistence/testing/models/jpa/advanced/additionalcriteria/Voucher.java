/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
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
 * The criteria have a subquery with a join. Its ON clause refers to this entity, and has a subquery that leads back to the join.
 */
@Entity
@Table(name="JPA_AC_VOUCHER")
@AdditionalCriteria("EXISTS (SELECT t.id FROM Toolbox t JOIN t.spareNut s ON s.id = this.nut.id "
        + "AND EXISTS (SELECT n.id FROM Nut n WHERE n.id = s.id AND n.color IN (:NUT_COLOR, 'White')))")
public class Voucher {
    @Id
    @GeneratedValue
    public Integer id;

    @ManyToOne
    @JoinColumn(foreignKey=@ForeignKey(NO_CONSTRAINT))
    public Nut nut;

    public Voucher() {
    }

    public Voucher(Nut nut) {
        this.nut = nut;
    }
}
