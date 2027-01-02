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
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.AdditionalCriteria;

/**
 * The additional criteria navigate to the same entity.
 */
@Entity
@Table(name="JPA_AC_HELPER")
@AdditionalCriteria("this.boss.active = true")
public class Helper {
    @Id
    @GeneratedValue
    public Integer id;

    public boolean active;

    @ManyToOne
    public Helper boss;

    public Helper() {
    }

    public Helper(boolean active, Helper boss) {
        this.active = active;
        this.boss = boss;
    }
}
