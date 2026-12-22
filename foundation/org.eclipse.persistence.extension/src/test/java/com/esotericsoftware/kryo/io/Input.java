/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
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
//     Oracle - initial API and implementation
package com.esotericsoftware.kryo.io;

import java.io.IOException;
import java.io.InputStream;

/**
 * Test double for {@code com.esotericsoftware.kryo.io.Input}.
 */
public class Input extends InputStream {

    private final InputStream input;

    public Input(InputStream input) {
        this.input = input;
    }

    @Override
    public int read() throws IOException {
        return this.input.read();
    }

    @Override
    public int read(byte[] bytes, int offset, int length) throws IOException {
        return this.input.read(bytes, offset, length);
    }

    @Override
    public void close() throws IOException {
        this.input.close();
    }
}
