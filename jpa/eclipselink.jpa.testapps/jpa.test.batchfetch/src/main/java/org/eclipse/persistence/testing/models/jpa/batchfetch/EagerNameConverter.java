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

// Contributors:
//     12/27/2026 - Andreas Lemmer
//       - 2885: objects changed while an eager batch is read must not be cached outdated
package org.eclipse.persistence.testing.models.jpa.batchfetch;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.function.Consumer;

/**
 * Notifies a test when the name of an owner or item is read, which is before its relationship is.
 */
@Converter
public class EagerNameConverter implements AttributeConverter<String, String> {
    private static volatile Consumer<String> readListener;

    public static void setReadListener(Consumer<String> listener) {
        readListener = listener;
    }

    @Override
    public String convertToDatabaseColumn(String name) {
        return name;
    }

    @Override
    public String convertToEntityAttribute(String name) {
        Consumer<String> listener = readListener;
        if (listener != null) {
            listener.accept(name);
        }
        return name;
    }
}
