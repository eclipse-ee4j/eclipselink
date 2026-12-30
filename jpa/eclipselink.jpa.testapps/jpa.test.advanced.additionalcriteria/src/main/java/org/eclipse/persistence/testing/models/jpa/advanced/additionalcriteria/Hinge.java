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
 * The additional criteria navigate to an entity whose own criteria have literals.
 */
@Entity
@Table(name="JPA_AC_HINGE")
@AdditionalCriteria("this.lid.state = org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Lid.State.GOOD")
public class Hinge {
    @Id
    @GeneratedValue
    public Integer id;

    @ManyToOne
    public Lid lid;
}
