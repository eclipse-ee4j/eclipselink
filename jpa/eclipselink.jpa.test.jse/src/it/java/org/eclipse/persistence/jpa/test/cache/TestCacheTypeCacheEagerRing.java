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
//     12/22/2026-6.0 Doug Clarke
//       - initial API and implementation (issues 3166 and 3250), developed with assistance from Claude Code
//         (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.test.cache;

import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.jpa.test.cache.model.LruRingNode;
import org.eclipse.persistence.jpa.test.cache.model.RingNode;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * The ring checks with the eager reference read during the build of each node, which holds a build lock on
 * every node until the outermost build is complete. A ring or chain longer than the cache must work too
 * (issue 3250); the cache is then larger than its size until the read is complete.
 */
@RunWith(EmfRunner.class)
public class TestCacheTypeCacheEagerRing extends CacheTypeCacheRingChecks {
    @Emf(createTables = DDLGen.DROP_CREATE, classes = { LruRingNode.class })
    private EntityManagerFactory emf;

    @Override
    protected EntityManagerFactory emf() {
        return emf;
    }

    @Override
    protected Class<? extends RingNode> nodeClass() {
        return LruRingNode.class;
    }

    @Override
    protected String table() {
        return "LRU_RING_NODE";
    }

    @Test
    public void longerChainWithConcurrentLoad() throws Exception {
        check(2 * SIZE, false, true);
    }

    // Issue 3250: a ring longer than the cache, in one thread and with an unrelated entry in use.
    @Test
    public void ringLongerThanTheCache() throws Exception {
        check(SIZE + 1, true, false);
        check(2 * SIZE, true, false);
    }

    @Test
    public void ringLongerThanTheCacheWithConcurrentLoad() throws Exception {
        check(SIZE + 1, true, true);
    }
}
