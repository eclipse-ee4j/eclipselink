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
import java.io.OutputStream;

/**
 * Test double for {@code com.esotericsoftware.kryo.io.Output}.
 */
public class Output extends OutputStream {

    private final OutputStream output;

    public Output(OutputStream output) {
        this.output = output;
    }

    @Override
    public void write(int value) throws IOException {
        this.output.write(value);
    }

    @Override
    public void write(byte[] bytes, int offset, int length) throws IOException {
        this.output.write(bytes, offset, length);
    }

    @Override
    public void flush() throws IOException {
        this.output.flush();
    }

    @Override
    public void close() throws IOException {
        this.output.close();
    }
}
