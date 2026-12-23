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
 * A node of an eager ring or chain in a size-limited cache (issues 3166 and 3250). It uses property
 * access so that a test can slow down the build of one node: while a thread builds a node named
 * {@link #SLOW}, it counts down the latch set for that thread and waits, so its cache entry stays in use.
 */
@Entity
@Table(name = "LRU_RING_NODE")
@Cache(type = CacheType.CACHE, size = LruRingNode.CACHE_SIZE)
public class LruRingNode implements RingNode {
    public static final int CACHE_SIZE = 10;
    public static final String SLOW = "slow";
    public static final long SLOW_MILLIS = 1000;

    /** Set by a test on the thread whose build of the slow node is to pause. */
    public static final ThreadLocal<CountDownLatch> BUILDING_SLOW = new ThreadLocal<>();

    private long id;
    private String name;
    private LruRingNode next;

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
        CountDownLatch started = BUILDING_SLOW.get();
        if (SLOW.equals(name) && started != null) {
            BUILDING_SLOW.remove();
            started.countDown();
            try {
                Thread.sleep(SLOW_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "NEXT_ID")
    public LruRingNode getNext() {
        return next;
    }

    public void setNext(LruRingNode next) {
        this.next = next;
    }

    @Override
    public RingNode nextNode() {
        return getNext();
    }
}
