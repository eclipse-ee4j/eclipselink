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

import java.io.Serializable;

import org.eclipse.persistence.queries.AttributeGroup;

/**
 * INTERNAL:
 * The key of a cached query result that was loaded with an entity graph. Queries with the same name can
 * have different graphs, because a graph can be replaced under its name and set for a single query.
 *
 * @param key the key of the result without the graph
 * @param graph the graph, compared by identity because its equals method ignores some of its settings
 * @param fetch true for a fetch graph, false for a load graph
 */
public record GraphResultKey(Object key, AttributeGroup graph, boolean fetch) implements Serializable {
    /** The query property with the fetch graph of the query. A query has either this one or a load graph. */
    public static final String FETCH_GRAPH_PROPERTY = "eclipselink.query.fetch-graph";
    /** The query property with the load graph of the query. */
    public static final String LOAD_GRAPH_PROPERTY = "eclipselink.query.load-graph";

    private static final long serialVersionUID = 1L;

    @Override
    public boolean equals(Object other) {
        return other instanceof GraphResultKey that && graph == that.graph && fetch == that.fetch && key.equals(that.key);
    }

    @Override
    public int hashCode() {
        return 31 * key.hashCode() + System.identityHashCode(graph);
    }
}
