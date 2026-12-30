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

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.AdditionalCriteria;

/**
 * The additional criteria compare an attribute with a converter with a parameter.
 */
@Entity
@Table(name="JPA_AC_LATCH")
@AdditionalCriteria("this.locked = :LATCH_LOCKED")
public class Latch {
    @Id
    @GeneratedValue
    public Integer id;

    @Column(name="IS_LOCKED")
    @Convert(converter=YesNoConverter.class)
    public Boolean locked;

    public Latch() {
    }

    public Latch(Boolean locked) {
        this.locked = locked;
    }
}
