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

package org.eclipse.persistence.internal.queries;

/**
 * INTERNAL:
 * A row of a query result which is not an array, but packages the selected values. The core can't refer to a JPA
 * tuple, the API is optional there.
 */
public interface ResultRow {

    /** Return the selected values in the order of the select items. */
    Object[] toArray();
}
