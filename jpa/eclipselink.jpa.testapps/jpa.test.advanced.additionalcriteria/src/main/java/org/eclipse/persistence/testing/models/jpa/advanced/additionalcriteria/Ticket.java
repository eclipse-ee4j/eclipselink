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
 * The criteria have a parameter and an attribute in a list.
 */
@Entity
@Table(name="JPA_AC_TICKET")
@AdditionalCriteria("this.color IN (:NUT_COLOR, 'White') AND this.color IN (this.color, 'White')")
public class Ticket {
    @Id
    @GeneratedValue
    public Integer id;

    public String color;

    public Ticket() {
    }

    public Ticket(String color) {
        this.color = color;
    }
}
