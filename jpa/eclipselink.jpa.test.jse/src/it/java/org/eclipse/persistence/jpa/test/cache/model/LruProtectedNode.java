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

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.QueryHint;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.annotations.CacheIsolationType;
import org.eclipse.persistence.annotations.CacheType;
import org.eclipse.persistence.config.QueryHints;

@Entity
@Cache(type = CacheType.CACHE, size = LruProtectedNode.CACHE_SIZE, isolation = CacheIsolationType.PROTECTED)
@NamedQuery(name = "LruProtectedNode.byName", query = "SELECT n FROM LruProtectedNode n WHERE n.name = :name", hints = {
        @QueryHint(name = QueryHints.QUERY_RESULTS_CACHE, value = "true"),
        @QueryHint(name = QueryHints.QUERY_RESULTS_CACHE_SIZE, value = "3") })
public class LruProtectedNode extends LruNode {
    public static final int CACHE_SIZE = 10;

    @ManyToOne(fetch = FetchType.EAGER)
    private LruProtectedNode previous;

    @Override
    public LruProtectedNode getPrevious() {
        return previous;
    }

    @Override
    public void setPrevious(LruNode previous) {
        this.previous = (LruProtectedNode) previous;
    }
}
