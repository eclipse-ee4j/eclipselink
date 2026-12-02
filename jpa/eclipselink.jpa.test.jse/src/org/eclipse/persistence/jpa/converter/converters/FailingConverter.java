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
//       - 1439: Converter that fails to convert the FAIL value to the entity attribute
package org.eclipse.persistence.jpa.converter.converters;

import javax.persistence.AttributeConverter;
import javax.persistence.Converter;

@Converter
public class FailingConverter implements AttributeConverter<String, String> {
    public static final String FAIL = "fail";

    @Override
    public String convertToDatabaseColumn(String attribute) {
        return attribute;
    }

    @Override
    public String convertToEntityAttribute(String dbData) {
        if (FAIL.equals(dbData)) {
            throw new ConversionFailure();
        }
        return dbData;
    }

    public static final class ConversionFailure extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}
