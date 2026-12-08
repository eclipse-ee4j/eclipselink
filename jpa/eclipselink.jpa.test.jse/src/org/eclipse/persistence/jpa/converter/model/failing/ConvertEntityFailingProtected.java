/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

// Contributors:
//     12/02/2026 - Jonathan S. Fisher
//       - 1439: Protected entity with an attribute that fails to convert
package org.eclipse.persistence.jpa.converter.model.failing;

import javax.persistence.Convert;
import javax.persistence.Entity;
import javax.persistence.Id;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.config.CacheIsolationType;
import org.eclipse.persistence.jpa.converter.converters.FailingConverter;

@Entity
@Cache(isolation = CacheIsolationType.PROTECTED)
public class ConvertEntityFailingProtected {
    @Id
    private long id;

    private String someProperty;

    @Convert(converter = FailingConverter.class)
    private String failingProperty;

    public ConvertEntityFailingProtected() {

    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public String getSomeProperty() {
        return someProperty;
    }

    public void setSomeProperty(String someProperty) {
        this.someProperty = someProperty;
    }

    public String getFailingProperty() {
        return failingProperty;
    }

    public void setFailingProperty(String failingProperty) {
        this.failingProperty = failingProperty;
    }
}
