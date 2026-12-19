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
//     12/19/2026: Doug Clarke
//       - #3184: an attribute override of an element collection does not apply to the columns of its collection table
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.jpa.test.mapping.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/**
 * The names of the columns only differ in the delimiters, so they are different columns.
 * Like OverrideMixedEmbeddable, but the metadata processes the attributes in the opposite order.
 */
@Embeddable
public class OverrideQuotedEmbeddable {

    @Column(name = "\"partValue\"")
    private int quoted;

    @Column(name = "partValue")
    private int unquoted;

    public OverrideQuotedEmbeddable() { }

    public OverrideQuotedEmbeddable(int quoted, int unquoted) {
        this.quoted = quoted;
        this.unquoted = unquoted;
    }

    public int getQuoted() {
        return quoted;
    }

    public int getUnquoted() {
        return unquoted;
    }
}
