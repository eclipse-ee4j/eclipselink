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
package org.eclipse.persistence.jpa.rs.resources.common;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

import jakarta.ws.rs.core.Response.Status;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.rs.exceptions.JPARSErrorCodes;
import org.eclipse.persistence.jpa.rs.exceptions.JPARSException;
import org.eclipse.persistence.jpa.rs.resources.PersistenceResource;
import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

public class SessionBeanCallGateTest {

    private String previous;

    @After
    public void restoreProperty() {
        if (previous == null) {
            System.clearProperty(PersistenceUnitProperties.JPARS_SESSION_BEAN_CALL);
        } else {
            System.setProperty(PersistenceUnitProperties.JPARS_SESSION_BEAN_CALL, previous);
        }
    }

    @Test
    public void disabledByDefaultDoesNotReadTheBody() {
        setProperty(null);
        assertDisabled(new BodyThatMustNotBeRead());
    }

    @Test
    public void falseValueDoesNotReadTheBody() {
        setProperty("false");
        assertDisabled(new BodyThatMustNotBeRead());
    }

    @Test
    public void trueValuePassesTheGate() {
        setProperty("true");
        try {
            new Call().invoke(new ByteArrayInputStream(new byte[0]));
            fail("an empty body must not complete a session bean call");
        } catch (JPARSException exception) {
            if (exception.getErrorCode() == JPARSErrorCodes.SESSION_BEAN_CALL_DISABLED) {
                fail("the call stayed disabled after the property was set");
            }
        } catch (NullPointerException exception) {
            // The original method reads the request headers after the gate.
            if (exception.getMessage() == null || !exception.getMessage().contains("getMediaType")) {
                throw exception;
            }
        }
    }

    private void setProperty(String value) {
        previous = System.getProperty(PersistenceUnitProperties.JPARS_SESSION_BEAN_CALL);
        if (value == null) {
            System.clearProperty(PersistenceUnitProperties.JPARS_SESSION_BEAN_CALL);
        } else {
            System.setProperty(PersistenceUnitProperties.JPARS_SESSION_BEAN_CALL, value);
        }
    }

    private static void assertDisabled(InputStream body) {
        try {
            new Call().invoke(body);
            fail("session bean calls must be off");
        } catch (JPARSException exception) {
            assertEquals(JPARSErrorCodes.SESSION_BEAN_CALL_DISABLED, exception.getErrorCode());
            assertEquals(Status.FORBIDDEN, exception.getHttpStatusCode());
        }
    }

    private static final class Call extends PersistenceResource {
        private void invoke(InputStream body) {
            callSessionBeanInternal("v1.0", null, null, body);
        }
    }

    private static final class BodyThatMustNotBeRead extends InputStream {
        @Override
        public int read() throws IOException {
            throw new IOException("the request body was read");
        }
    }
}
