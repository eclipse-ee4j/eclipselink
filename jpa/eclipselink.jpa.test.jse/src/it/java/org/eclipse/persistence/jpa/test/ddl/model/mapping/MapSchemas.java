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
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.ddl.model.mapping;

import java.util.List;
import java.util.Map;

/**
 * The two schemas of the mapping-coverage model, and the tables in each. The test refuses to run if either
 * schema already exists, and drops them only when it created them.
 */
public final class MapSchemas {
    public static final String A = "SM3076_MAPA";
    public static final String B = "SM3076_MAPB";

    public static final Map<String, List<String>> TABLES = Map.of(
            A, List.of("SM_MAP_OWNER", "SM_MAP_OWNER_EXT", "SM_MAP_OWNER_SUB", "SM_MAP_TAGS", "SM_MAP_OWNER_PART",
                    "SM_MAP_SEQ"),
            B, List.of("SM_MAP_PART", "SM_MAP_REF"));

    private MapSchemas() {
    }
}
