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
package org.eclipse.persistence.testing.jaxb.xmladapter.map.packagelevel;

import jakarta.xml.bind.annotation.adapters.XmlAdapter;

import org.eclipse.persistence.testing.jaxb.xmladapter.map.classlevel.Sku;

/**
 * The class level adapter of the type takes precedence.
 */
public class UnusedSkuAdapter extends XmlAdapter<String, Sku> {

    @Override
    public Sku unmarshal(String value) {
        throw new IllegalStateException();
    }

    @Override
    public String marshal(Sku sku) {
        throw new IllegalStateException();
    }
}
