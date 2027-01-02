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
package org.eclipse.persistence.testing.jaxb.externalizedmetadata.xmladapter.builtin;

import java.time.Instant;

import jakarta.xml.bind.annotation.adapters.XmlAdapter;

public class InstantAdapter extends XmlAdapter<Long, Instant> {

    @Override
    public Instant unmarshal(Long value) {
        return value == null ? null : Instant.ofEpochSecond(value);
    }

    @Override
    public Long marshal(Instant value) {
        return value == null ? null : value.getEpochSecond();
    }
}
