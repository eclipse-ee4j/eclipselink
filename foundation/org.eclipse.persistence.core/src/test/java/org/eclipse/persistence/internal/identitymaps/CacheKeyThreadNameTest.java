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

package org.eclipse.persistence.internal.identitymaps;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/** Every managed entity has up to two cache keys, a name of their own takes 40 bytes or more each. */
public class CacheKeyThreadNameTest {

    @Test
    public void keysShareTheNameOfTheirThread() throws Exception {
        CacheKey[] keys = new CacheKey[2];
        Thread thread = new Thread(() -> {
            keys[0] = new CacheKey(1);
            keys[1] = new CacheKey(2);
        }, "creator");
        thread.start();
        thread.join();
        thread.setName("renamed");

        assertEquals("creator", keys[0].CREATION_THREAD_NAME);
        assertSame(keys[0].CREATION_THREAD_NAME, keys[1].CREATION_THREAD_NAME);
    }
}
