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
//     12/23/2026-6.0 Doug Clarke
//       - initial API and implementation (issue 3166), developed with assistance from Claude Code (Anthropic), per
//         the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.test.cache.model;

import java.util.concurrent.CountDownLatch;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.annotations.CacheType;

/**
 * The same node as {@link LruRingNode}, with its eager reference woven with a value holder
 * ({@code eclipselink.weaving.eager}, see META-INF/lru-eager-ring/META-INF/persistence.xml): the reference is
 * read after the node's build is complete, not during it (issue 3166 review). It uses the size, the slow node
 * and the latch of {@link LruRingNode}.
 */
@Entity
@Table(name = "LRU_EAGER_RING_NODE")
@Cache(type = CacheType.CACHE, size = LruRingNode.CACHE_SIZE)
public class LruEagerRingNode implements RingNode {
    private long id;
    private String name;
    private LruEagerRingNode next;

    @Id
    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
        CountDownLatch started = LruRingNode.BUILDING_SLOW.get();
        if (LruRingNode.SLOW.equals(name) && started != null) {
            LruRingNode.BUILDING_SLOW.remove();
            started.countDown();
            try {
                Thread.sleep(LruRingNode.SLOW_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "NEXT_ID")
    public LruEagerRingNode getNext() {
        return next;
    }

    public void setNext(LruEagerRingNode next) {
        this.next = next;
    }

    @Override
    public RingNode nextNode() {
        return getNext();
    }
}
