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
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.AdditionalCriteria;

/**
 * The additional criteria compare an enum, and an attribute of an embeddable, with a literal.
 */
@Entity
@Table(name="JPA_AC_LID")
@AdditionalCriteria("this.state = org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Lid.State.GOOD AND this.paint.color = 'Red'")
public class Lid {
    public enum State { BROKEN, GOOD }

    @Id
    @GeneratedValue
    public Integer id;

    @Enumerated(EnumType.STRING)
    @Column(name="LID_STATE")
    public State state;

    @Embedded
    public Paint paint;

    public Lid() {
    }

    public Lid(State state, String color) {
        this.state = state;
        this.paint = new Paint();
        this.paint.color = color;
    }

    @Embeddable
    public static class Paint {
        @Column(name="PAINT_COLOR")
        public String color;
    }
}
