/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.jpa.test.query.methodnative;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.Transient;
import jakarta.persistence.query.JakartaQuery;
import jakarta.persistence.query.NativeQuery;

@Access(AccessType.PROPERTY)
public class MethodNativeInvalidProperty {
    private Integer id;

    @Id
    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    @Column
    @NativeQuery("SELECT TITLE FROM JPA_METHOD_NATIVE_BOOK WHERE ID = ?1")
    public String invalidMappedMethod(Integer id) {
        throw new AssertionError("An invalid property mapping must be rejected");
    }

    public static class TransientConflict {
        private Integer id;

        @Id
        public Integer getId() {
            return id;
        }

        public void setId(Integer id) {
            this.id = id;
        }

        @Transient
        @Column
        @JakartaQuery("SELECT p.id FROM TransientConflict p")
        public Integer getConflict() {
            throw new AssertionError("A mapping on a transient property must be rejected");
        }

        public void setConflict(Integer id) {
            throw new AssertionError("A transient property must not be written");
        }
    }
}
