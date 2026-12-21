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
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Hashtable;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.naming.Context;
import javax.naming.spi.InitialContextFactory;

import jakarta.persistence.PersistenceException;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;
import jakarta.ws.rs.core.UriInfo;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.rs.exceptions.JPARSErrorCodes;
import org.eclipse.persistence.jpa.rs.exceptions.JPARSException;
import org.eclipse.persistence.jpa.rs.exceptions.JPARSExceptionMapper;
import org.eclipse.persistence.jpa.rs.resources.PersistenceResource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

public class SessionBeanCallGateTest {

    private static final AtomicInteger LOOKUPS = new AtomicInteger();
    private static final AtomicInteger CALLS = new AtomicInteger();

    private String previous;
    private String previousFactory;
    private boolean captured;

    @Before
    public void resetCounts() {
        LOOKUPS.set(0);
        CALLS.set(0);
    }

    @After
    public void restoreProperty() {
        if (!captured) {
            return;
        }
        restore(PersistenceUnitProperties.JPARS_SESSION_BEAN_CALL, previous);
        restore(Context.INITIAL_CONTEXT_FACTORY, previousFactory);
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
    public void unknownValueStaysDisabled() {
        setProperty("yes");
        assertDisabled(new BodyThatMustNotBeRead());
    }

    @Test
    public void trueValueReachesJndiNameValidation() {
        setProperty("true");
        useLocalNaming();
        JPARSException exception = post("unsupported:TestBean");
        assertEquals(JPARSErrorCodes.JNDI_NAME_IS_INVALID, exception.getErrorCode());
        assertEquals(0, LOOKUPS.get());
        assertEquals(0, CALLS.get());
        assertEquals(Status.BAD_REQUEST.getStatusCode(), mappedStatus(exception));
    }

    @Test
    public void trueIgnoresCaseAndStillValidatesTheName() {
        setProperty("TRUE");
        JPARSException exception = post("unsupported:TestBean");
        assertEquals(JPARSErrorCodes.JNDI_NAME_IS_INVALID, exception.getErrorCode());
    }

    @Test
    public void emptyBodyIsNotReportedAsDisabled() {
        setProperty("true");
        try {
            new Call().invoke(new ByteArrayInputStream(new byte[0]));
            fail("an empty body must not complete a session bean call");
        } catch (JPARSException exception) {
            if (exception.getErrorCode() == JPARSErrorCodes.SESSION_BEAN_CALL_DISABLED) {
                fail("the call stayed disabled after the property was set");
            }
        }
    }

    @Test
    public void enabledNamesAreLookedUpAndInvoked() {
        setProperty("true");
        useLocalNaming();
        for (String name : new String[] {
                "TestBean",
                "java:comp/env/TestBean",
                "ejb:TestBean",
                "Java:comp/env/TestBean"}) {
            LOOKUPS.set(0);
            CALLS.set(0);
            Response response = new Call().invoke(json(name));
            assertEquals(name, Status.OK.getStatusCode(), response.getStatus());
            assertEquals(name, 1, LOOKUPS.get());
            assertEquals(name, 1, CALLS.get());
        }
    }

    @Test
    public void laterCallReadsThePropertyAgain() {
        setProperty("true");
        assertEquals(JPARSErrorCodes.JNDI_NAME_IS_INVALID, post("unsupported:TestBean").getErrorCode());
        System.clearProperty(PersistenceUnitProperties.JPARS_SESSION_BEAN_CALL);
        assertDisabled(new BodyThatMustNotBeRead());
    }

    @Test
    public void disabledResponseStaysForbidden() {
        JPARSException exception = JPARSException.sessionBeanCallDisabled();
        assertEquals(Status.FORBIDDEN.getStatusCode(), mappedStatus(exception));
    }

    @Test
    public void disabledStatusSurvivesACauseThatMapsTo500() {
        JPARSException exception = JPARSException.sessionBeanCallDisabled();
        exception.initCause(new PersistenceException("db"));
        assertEquals(Status.FORBIDDEN.getStatusCode(), mappedStatus(exception));
    }

    @Test
    public void disabledWithoutAStatusUsesTheCauseMapping() {
        JPARSException exception = JPARSException.sessionBeanCallDisabled();
        exception.setHttpStatusCode(null);
        assertEquals(Status.BAD_REQUEST.getStatusCode(), mappedStatus(exception));
    }

    @Test
    public void explicitStatusOnAnotherErrorIsStillReplaced() {
        JPARSException exception = JPARSException.objectReferredByLinkDoesNotExist("Employee", "1");
        assertEquals(Status.NOT_FOUND, exception.getHttpStatusCode());
        assertEquals(Status.BAD_REQUEST.getStatusCode(), mappedStatus(exception));
    }

    @Test
    public void persistenceFailureStillMapsFromTheCause() {
        JPARSException exception = JPARSException.exceptionOccurred(new PersistenceException("db"));
        assertEquals(Status.INTERNAL_SERVER_ERROR.getStatusCode(), mappedStatus(exception));
    }

    private void setProperty(String value) {
        if (!captured) {
            previous = System.getProperty(PersistenceUnitProperties.JPARS_SESSION_BEAN_CALL);
            previousFactory = System.getProperty(Context.INITIAL_CONTEXT_FACTORY);
            captured = true;
        }
        restore(PersistenceUnitProperties.JPARS_SESSION_BEAN_CALL, value);
    }

    private void useLocalNaming() {
        System.setProperty(Context.INITIAL_CONTEXT_FACTORY, Factory.class.getName());
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private static void assertDisabled(InputStream body) {
        try {
            new Call().invoke(body);
            fail("session bean calls must be off");
        } catch (JPARSException exception) {
            assertEquals(JPARSErrorCodes.SESSION_BEAN_CALL_DISABLED, exception.getErrorCode());
            assertEquals(Status.FORBIDDEN, exception.getHttpStatusCode());
            assertEquals(Status.FORBIDDEN.getStatusCode(), mappedStatus(exception));
        }
    }

    private static JPARSException post(String jndiName) {
        try {
            new Call().invoke(json(jndiName));
            fail("the call completed");
            return null;
        } catch (JPARSException exception) {
            return exception;
        }
    }

    private static int mappedStatus(JPARSException exception) {
        return new JPARSExceptionMapper().toResponse(exception).getStatus();
    }

    private static InputStream json(String jndiName) {
        String body = "{\"jndiName\":\"" + jndiName + "\",\"methodName\":\"ping\",\"parameters\":[]}";
        return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
    }

    private static HttpHeaders headers() {
        return proxy(HttpHeaders.class, method -> {
            if ("getMediaType".equals(method)) {
                return MediaType.APPLICATION_JSON_TYPE;
            }
            if ("getAcceptableMediaTypes".equals(method)) {
                return List.of(MediaType.APPLICATION_JSON_TYPE);
            }
            return null;
        });
    }

    private static UriInfo uri() {
        return proxy(UriInfo.class, method -> {
            if ("getRequestUri".equals(method) || "getBaseUri".equals(method)) {
                return URI.create("http://localhost/v1.0/");
            }
            return null;
        });
    }

    private static <T> T proxy(Class<T> type, java.util.function.Function<String, Object> values) {
        Object instance = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxyObject, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                if ("toString".equals(method.getName())) {
                    return type.getSimpleName();
                }
                if ("hashCode".equals(method.getName())) {
                    return System.identityHashCode(proxyObject);
                }
                if ("equals".equals(method.getName())) {
                    return proxyObject == args[0];
                }
            }
            Object value = values.apply(method.getName());
            if (value != null || method.getReturnType() == Void.TYPE) {
                return value;
            }
            Class<?> returned = method.getReturnType();
            if (returned == boolean.class) {
                return false;
            }
            if (returned == int.class) {
                return 0;
            }
            if (returned == long.class) {
                return 0L;
            }
            return null;
        });
        return type.cast(instance);
    }

    private static final class Call extends PersistenceResource {
        private Response invoke(InputStream body) {
            return callSessionBeanInternal("v1.0", headers(), uri(), body);
        }
    }

    private static final class BodyThatMustNotBeRead extends InputStream {
        @Override
        public int read() throws IOException {
            throw new IOException("the request body was read");
        }
    }

    public static final class Factory implements InitialContextFactory {
        public Factory() {
        }

        @Override
        public Context getInitialContext(Hashtable<?, ?> environment) {
            return proxy(Context.class, method -> {
                if ("lookup".equals(method)) {
                    LOOKUPS.incrementAndGet();
                    return new PingBean();
                }
                return null;
            });
        }
    }

    public static final class PingBean {
        public PingBean() {
        }

        public String ping() {
            CALLS.incrementAndGet();
            return "pong";
        }
    }
}
