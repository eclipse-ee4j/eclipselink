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
//     02/21/2022 - AlphaBeth
//       - 1439: Original reproducer, https://github.com/eclipse-ee4j/eclipselink/issues/1439
//     12/02/2026 - Jonathan S. Fisher
//       - 1439: Entity with an attribute that fails to convert
package org.eclipse.persistence.jpa.converter.model.failing;

import javax.persistence.Convert;
import javax.persistence.Entity;
import javax.persistence.Id;

import org.eclipse.persistence.jpa.converter.converters.FailingConverter;

@Entity
public class ConvertEntityFailing {
    @Id
    private long id;

    private String someProperty;

    @Convert(converter = FailingConverter.class)
    private String failingProperty;

    public ConvertEntityFailing() {

    }

    public ConvertEntityFailing(long id, String someProperty, String failingProperty) {
        this.id = id;
        this.someProperty = someProperty;
        this.failingProperty = failingProperty;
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
