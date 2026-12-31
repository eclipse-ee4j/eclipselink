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
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.AdditionalCriteria;
import org.eclipse.persistence.annotations.Multitenant;
import org.eclipse.persistence.annotations.TenantDiscriminatorColumn;

/**
 * The additional criteria have a subquery on the same entity, which is restricted to the current tenant:
 * only the latest edition of the tenant is visible.
 */
@Entity
@Table(name="JPA_AC_VOLUME")
@Multitenant
@TenantDiscriminatorColumn(name="OWNER_TAG", contextProperty="additional-criteria.owner")
@AdditionalCriteria("this.edition = (SELECT MAX(v.edition) FROM Volume v WHERE v.title = this.title)")
public class Volume {
    @Id
    @GeneratedValue
    public Integer id;

    public String title;

    public int edition;

    public Volume() {
    }

    public Volume(String title, int edition) {
        this.title = title;
        this.edition = edition;
    }
}
