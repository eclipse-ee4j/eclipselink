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
package org.eclipse.persistence.testing.tests.serializers.kryo;

import com.esotericsoftware.kryo.Kryo;

import org.eclipse.persistence.sessions.serializers.kryo.KryoSerializer;
import org.junit.Assert;
import org.junit.Test;

/**
 * KryoSerializer must turn on Kryo registration before it reads a class name.
 */
public class KryoSerializerTest {

    /**
     * Application type that the stand-in Kryo does not register.
     */
    public static class UnregisteredPayload {
        public UnregisteredPayload() {
        }
    }

    @Test
    public void testDeserializeDoesNotReturnUnregisteredClass() {
        KryoSerializer serializer = new KryoSerializer();
        Kryo kryo = (Kryo) serializer.getKryo();
        Assert.assertFalse(kryo.wasReadClassAndObjectCalled());
        Assert.assertTrue(kryo.wasRegistrationRequiredSetTrue());

        byte[] bytes = (byte[]) serializer.serialize(new UnregisteredPayload(), null);
        try {
            Object result = serializer.deserialize(bytes, null);
            Assert.fail("unregistered class came back from deserialize: " + result);
        } catch (RuntimeException expected) {
            // Registration required: readClassAndObject rejects the class.
        }
    }
}
