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
package org.eclipse.persistence.testing.jaxb.xmladapter.map.classlevel;

import jakarta.xml.bind.annotation.adapters.XmlJavaTypeAdapter;

/**
 * Converted to a simple type. It has no default constructor, so it can't be mapped without the adapter.
 */
@XmlJavaTypeAdapter(SkuAdapter.class)
public record Sku(int number) {
}
