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

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.AdditionalCriteria;

import java.util.Date;

/**
 * The criteria have a parameter for an attribute with a converter that changes the value it is given.
 */
@Entity
@Table(name="JPA_AC_INSPECTION")
@AdditionalCriteria("this.day = :INSPECTION_DAY")
public class Inspection {
    @Id
    @GeneratedValue
    public Integer id;

    @Convert(converter=DayConverter.class)
    @Column(name="INSPECTION_DAY")
    public Date day;

    public Inspection() {
    }

    public Inspection(Date day) {
        this.day = day;
    }
}
