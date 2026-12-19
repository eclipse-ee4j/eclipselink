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
//     EclipseLink contributors - initial API and implementation
package example.model;

import java.io.Serializable;

/**
 * Loaded by the filter test through a separate class loader.
 * Referencing this class from the test would initialize the receiver's copy.
 */
public final class SerialFilterMarker implements Serializable {
    private static final long serialVersionUID = 1L;

    static {
        System.setProperty("eclipselink.serial.filter.marker", "yes");
    }
}
