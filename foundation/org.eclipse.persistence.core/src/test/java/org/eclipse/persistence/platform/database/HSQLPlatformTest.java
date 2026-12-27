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
//     12/23/2026-5.0 Doug Clarke
//       - Issue 3049: print a LocalTime or OffsetTime as a TIME if a function disables binding
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.platform.database;

import java.time.LocalTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class HSQLPlatformTest {

    /** HSQLDB rejects the comparison of a TIME with a TIMESTAMP literal, but converts a TIMESTAMP parameter. */
    @Test
    public void testTimeLiteral() {
        LocalTime time = LocalTime.of(14, 30, 25);
        for (Object value : new Object[] {time, time.atOffset(ZoneOffset.UTC)}) {
            assertEquals("TIME '14:30:25'", H2PlatformTest.printLiteral(new HSQLPlatform(), null, value));
            assertEquals("{ts '1970-01-01 14:30:25.0'}", H2PlatformTest.printLiteral(new HSQLPlatform(), false, value));
        }
        assertEquals("TIME '14:30:25.345678'", H2PlatformTest.printLiteral(new HSQLPlatform(), null, time.plusNanos(345_678_000)));
    }
}
