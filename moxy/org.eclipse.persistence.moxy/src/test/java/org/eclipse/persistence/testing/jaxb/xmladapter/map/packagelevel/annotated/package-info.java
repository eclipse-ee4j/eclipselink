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
@XmlJavaTypeAdapters({
    @XmlJavaTypeAdapter(type = Instant.class, value = InstantAdapter.class),
    @XmlJavaTypeAdapter(type = Room.class, value = RoomAdapter.class),
    @XmlJavaTypeAdapter(type = Sku.class, value = UnusedSkuAdapter.class)
})
package org.eclipse.persistence.testing.jaxb.xmladapter.map.packagelevel.annotated;

import java.time.Instant;

import jakarta.xml.bind.annotation.adapters.XmlJavaTypeAdapter;
import jakarta.xml.bind.annotation.adapters.XmlJavaTypeAdapters;

import org.eclipse.persistence.testing.jaxb.externalizedmetadata.xmladapter.builtin.InstantAdapter;
import org.eclipse.persistence.testing.jaxb.xmladapter.map.classlevel.Sku;
import org.eclipse.persistence.testing.jaxb.xmladapter.map.packagelevel.Room;
import org.eclipse.persistence.testing.jaxb.xmladapter.map.packagelevel.RoomAdapter;
import org.eclipse.persistence.testing.jaxb.xmladapter.map.packagelevel.UnusedSkuAdapter;
