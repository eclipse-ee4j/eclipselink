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
package com.esotericsoftware.kryo;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Set;

import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;

/**
 * Test double for the optional Kryo library. Registration stays off until
 * {@link #setRegistrationRequired(boolean)} is called, matching Kryo's default.
 * {@link #readClassAndObject(Input)} then refuses a class that was not registered
 * so a serializer that never closes that default still returns the object.
 */
public class Kryo {

    private final Set<String> registeredClasses = Set.of();
    private boolean registrationRequired;
    private boolean registrationRequiredSetTrue;
    private boolean readClassAndObjectCalled;

    public void setRegistrationRequired(boolean registrationRequired) {
        this.registrationRequired = registrationRequired;
        if (registrationRequired) {
            this.registrationRequiredSetTrue = true;
        }
    }

    public boolean wasRegistrationRequiredSetTrue() {
        return this.registrationRequiredSetTrue;
    }

    public boolean wasReadClassAndObjectCalled() {
        return this.readClassAndObjectCalled;
    }

    public void writeClassAndObject(Output output, Object object) throws IOException {
        if (object == null) {
            throw new IllegalArgumentException("object is null");
        }
        DataOutputStream data = new DataOutputStream(output);
        data.writeUTF(object.getClass().getName());
        data.flush();
    }

    public Object readClassAndObject(Input input) throws Exception {
        this.readClassAndObjectCalled = true;
        String className = new DataInputStream(input).readUTF();
        if (this.registrationRequired && !this.registeredClasses.contains(className)) {
            throw new IllegalArgumentException("Class is not registered: " + className);
        }
        Class<?> type = Class.forName(className);
        return type.getDeclaredConstructor().newInstance();
    }
}
