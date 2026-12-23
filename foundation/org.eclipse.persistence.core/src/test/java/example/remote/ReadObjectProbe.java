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

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;

/**
 * Unregistered application type. readObject must not run when the filter rejects.
 */
public final class ReadObjectProbe implements Serializable {
    private static final long serialVersionUID = 1L;
    public static int callbacks;

    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
        callbacks++;
        in.defaultReadObject();
    }
}