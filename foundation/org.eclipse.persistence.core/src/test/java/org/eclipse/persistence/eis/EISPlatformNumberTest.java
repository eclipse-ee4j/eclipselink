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
package org.eclipse.persistence.eis;

import java.math.BigDecimal;

import org.eclipse.persistence.internal.oxm.XMLConversionManager;
import org.eclipse.persistence.oxm.platform.SAXPlatform;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EISPlatformNumberTest {

    /**
     * Entities on platforms with XML records were always stored after a conversion through double, unlike the XML of MOXy.
     */
    @Test
    void testNumberOfEntityIsConvertedThroughDouble() {
        EISPlatform platform = new EISPlatform();
        platform.setIsDOMRecordSupported(true);

        for (Number value : new Number[] {9007199254740993L, new BigDecimal("0.1")}) {
            assertEquals(new BigDecimal(value.doubleValue()), platform.getConversionManager().convertObject(value, Number.class));
            // an adapter can bring its own manager
            assertEquals(new BigDecimal(value.doubleValue()), new XMLConversionManager().convertObject(value, Number.class));
            assertEquals(new BigDecimal(value.toString()), new SAXPlatform().getConversionManager().convertObject(value, Number.class));
        }
    }
}
