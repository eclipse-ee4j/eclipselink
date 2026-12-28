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
//     Contributors to the Eclipse Foundation
package org.eclipse.persistence.testing.tests.junit.sessionsxml;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import org.eclipse.persistence.testing.tests.sessionsxml.SessionsXMLSchemaWriteTest;
import org.junit.Test;

/**
 * Runs the sessions XML schema write case with the external encryptor key set.
 */
public class SessionsXMLSchemaWriteRoundTripTest {

    @Test
    public void schemaWriteRoundTrip() throws Exception {
        SessionsXMLSchemaWriteTest write = new SessionsXMLSchemaWriteTest();
        try {
            invoke(write, "setup");
            write.test();
            invoke(write, "verify");
        } finally {
            write.reset();
        }
    }

    private static void invoke(SessionsXMLSchemaWriteTest write, String name) throws Exception {
        Method method = SessionsXMLSchemaWriteTest.class.getDeclaredMethod(name);
        method.setAccessible(true);
        try {
            method.invoke(write);
        } catch (InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw exception;
        }
    }
}
