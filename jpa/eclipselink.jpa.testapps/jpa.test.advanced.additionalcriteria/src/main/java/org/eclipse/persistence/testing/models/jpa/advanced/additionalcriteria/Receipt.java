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
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.AdditionalCriteria;

/**
 * The HAVING clause of the criteria refers to this entity and to a parameter.
 */
@Entity
@Table(name="JPA_AC_RECEIPT")
@AdditionalCriteria("EXISTS (SELECT n.id FROM Nut n GROUP BY n.id HAVING n.id = this.nutId AND MAX(n.color) = :NUT_COLOR)")
public class Receipt {
    @Id
    @GeneratedValue
    public Integer id;

    /** Not a relationship. Its join in the subquery would need a GROUP BY too. */
    public Integer nutId;

    public Receipt() {
    }

    public Receipt(Integer nutId) {
        this.nutId = nutId;
    }
}
