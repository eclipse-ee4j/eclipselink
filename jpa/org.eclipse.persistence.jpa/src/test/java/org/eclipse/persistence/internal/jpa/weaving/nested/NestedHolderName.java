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
package org.eclipse.persistence.internal.jpa.weaving.nested;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToOne;

/**
 * The attribute {@code owner_vh} has the name of the value holder which is woven for {@code owner}, so there are two
 * methods named {@code _persistence_get_owner_vh}.
 */
@Entity
public class NestedHolderName {

    @Id
    private long id;

    @OneToOne(fetch = FetchType.LAZY)
    private NestedOwner owner;

    private String owner_vh;

    public static class Access {

        public static String getText(NestedHolderName entity) {
            return entity.owner_vh;
        }

        public static void setText(NestedHolderName entity, String value) {
            entity.owner_vh = value;
        }
    }
}
