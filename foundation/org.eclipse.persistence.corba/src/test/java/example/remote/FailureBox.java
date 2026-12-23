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
package example.remote;

import java.io.Serializable;

/**
 * Holds a registered application exception so a rewritten exception cannot be assigned.
 */
public final class FailureBox implements Serializable {
    private static final long serialVersionUID = 1L;

    public RegisteredFailure failure;
}
