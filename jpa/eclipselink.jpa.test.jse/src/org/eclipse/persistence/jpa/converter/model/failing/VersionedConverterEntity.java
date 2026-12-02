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
//       - 1439: Versioned entity for converter failure tests with refreshOnlyIfNewer
package org.eclipse.persistence.jpa.converter.model.failing;

import javax.persistence.Convert;
import javax.persistence.Entity;
import javax.persistence.Id;
import javax.persistence.Version;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.jpa.converter.converters.FailingConverter;

@Entity
@Cache(refreshOnlyIfNewer = true)
public class VersionedConverterEntity {
    @Id
    private long id;

    @Version
    private long changeNumber;

    @Convert(converter = FailingConverter.class)
    private String failingProperty;

    public long getChangeNumber() {
        return changeNumber;
    }

    public String getFailingProperty() {
        return failingProperty;
    }
}
