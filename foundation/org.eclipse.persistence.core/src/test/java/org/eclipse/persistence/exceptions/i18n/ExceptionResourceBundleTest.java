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
//     12/30/2026 - Doug Clarke
//       - #3577: tests for the exception resource bundles of the core module,
//         generated with the assistance of Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.exceptions.i18n;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import jakarta.transaction.TransactionManager;

import org.eclipse.persistence.eis.EISConnectionSpec;
import org.eclipse.persistence.eis.EISException;
import org.eclipse.persistence.eis.EISLogin;
import org.eclipse.persistence.exceptions.CommunicationException;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.exceptions.ConversionException;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.exceptions.DescriptorException;
import org.eclipse.persistence.exceptions.EclipseLinkException;
import org.eclipse.persistence.exceptions.JPQLException;
import org.eclipse.persistence.exceptions.OptimisticLockException;
import org.eclipse.persistence.exceptions.QueryException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.oxm.exceptions.XMLConversionException;
import org.eclipse.persistence.oxm.exceptions.XMLMarshalException;
import org.eclipse.persistence.platform.server.ServerPlatformException;
import org.eclipse.persistence.platform.xml.XMLPlatformException;
import org.eclipse.persistence.sessions.coordination.DiscoveryException;
import org.eclipse.persistence.sessions.coordination.RemoteCommandManagerException;
import org.eclipse.persistence.sessions.factories.SessionLoaderException;
import org.eclipse.persistence.transaction.JTA11TransactionController;
import org.eclipse.persistence.transaction.TransactionException;
import org.eclipse.persistence.transaction.glassfish.GlassfishTransactionController11;
import org.eclipse.persistence.transaction.jboss.JBossTransactionController11;
import org.eclipse.persistence.transaction.wildfly.WildFlyTransactionController11;
import org.eclipse.persistence.transaction.wls.WebLogicTransactionController11;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the exception resource bundles of the core module against the way
 * {@link ExceptionMessageGenerator} uses them: every error code constant of an
 * exception class has a message (or is a known exception to that rule), and every
 * message survives {@link MessageFormat} as written.
 */
class ExceptionResourceBundleTest {

    /** What ExceptionMessageGenerator appends when a bundle has no message for a code. */
    private static final String NO_TRANSLATION = "There is no translation for this exception";

    /** The core exception classes that have a bundle {@code <package>.i18n.<Name>Resource}. */
    private static final List<Class<? extends EclipseLinkException>> EXCEPTIONS = List.of(
            CommunicationException.class, ConcurrencyException.class, ConversionException.class,
            DatabaseException.class, DescriptorException.class, DiscoveryException.class,
            EISException.class, JPQLException.class, OptimisticLockException.class, QueryException.class,
            RemoteCommandManagerException.class, ServerPlatformException.class, SessionLoaderException.class,
            TransactionException.class, ValidationException.class, XMLConversionException.class,
            XMLMarshalException.class, XMLPlatformException.class);

    /**
     * Error code constants with no bundle message, and why. Keep this list short: a code
     * that is thrown through ExceptionMessageGenerator needs a message instead.
     */
    private static final Map<String, Set<Integer>> NO_MESSAGE = Map.of(
            // the message of the wrapped exception
            EISException.class.getSimpleName(), Set.of(90000, 91000),
            DatabaseException.class.getSimpleName(), Set.of(4002),
            // the message is built in code
            DescriptorException.class.getSimpleName(), Set.of(180),
            ValidationException.class.getSimpleName(), Set.of(
                    // never thrown
                    7034, 7035, 7036, 7037, 7041, 7057, 7069, 7070, 7078, 7082, 7083, 7085,
                    // never thrown, and its factory method reads the QueryException bundle
                    7138,
                    // the message is passed in, or comes from ExceptionLocalization
                    7094, 7365));

    @Test
    void everyErrorCodeConstantHasAMessage() throws Exception {
        List<String> problems = new ArrayList<>();
        for (Class<? extends EclipseLinkException> type : EXCEPTIONS) {
            ResourceBundle bundle = bundle(type);
            Set<Integer> expected = NO_MESSAGE.getOrDefault(type.getSimpleName(), Set.of());
            Set<Integer> missing = new TreeSet<>();
            Map<Integer, String> constants = new TreeMap<>();
            for (Field f : type.getDeclaredFields()) {
                int m = f.getModifiers();
                if (f.getType() == int.class && Modifier.isStatic(m) && Modifier.isFinal(m) && Modifier.isPublic(m)) {
                    int code = f.getInt(null);
                    String other = constants.put(code, f.getName());
                    if (other != null && !other.equals(f.getName())) {
                        // two names for one code are fine, but note them so that a typo can't hide
                        constants.put(code, other + "/" + f.getName());
                    }
                    if (!bundle.containsKey(String.valueOf(code))) {
                        missing.add(code);
                    }
                }
            }
            for (int code : missing) {
                if (!expected.contains(code)) {
                    problems.add(type.getSimpleName() + "." + constants.get(code) + " = " + code
                            + " has no message in " + bundleName(type));
                }
            }
            for (int code : expected) {
                if (!missing.contains(code)) {
                    problems.add(type.getSimpleName() + " " + code + (constants.containsKey(code)
                            ? " now has a message: remove it from NO_MESSAGE"
                            : " is no longer a constant: remove it from NO_MESSAGE"));
                }
            }
        }
        assertTrue(problems.isEmpty(), String.join(System.lineSeparator(), problems));
    }

    @Test
    void everyBundleMessageSurvivesMessageFormat() {
        List<String> problems = new ArrayList<>();
        List<String> bundles = new ArrayList<>();
        for (Class<? extends EclipseLinkException> type : EXCEPTIONS) {
            bundles.add(bundleName(type));
        }
        // the generic bundle with the headers and the "no translation" text
        bundles.add(ExceptionResource.class.getName());
        int messages = 0;
        for (String name : bundles) {
            ResourceBundle bundle = ResourceBundle.getBundle(name, Locale.ROOT, getClass().getClassLoader());
            assertTrue(bundle.getKeys().hasMoreElements(), name + " is empty");
            for (String key : Collections.list(bundle.getKeys())) {
                messages++;
                String pattern = bundle.getString(key);
                // a single quote starts quoted text: the quote is lost, and so is every parameter up to the next one
                if (pattern.replace("''", "").indexOf('\'') >= 0) {
                    problems.add(name + " " + key + ": write the apostrophe as '': " + pattern);
                }
                try {
                    new MessageFormat(pattern);
                } catch (IllegalArgumentException e) {
                    problems.add(name + " " + key + ": not a valid MessageFormat pattern (" + e.getMessage() + "): " + pattern);
                }
            }
        }
        assertTrue(messages > 900, "only " + messages + " messages found");
        assertTrue(problems.isEmpty(), String.join(System.lineSeparator(), problems));
    }

    @Test
    void apostropheIsKeptInEISMessages() {
        EISException operation = EISException.operationPropertyIsNotSet();
        assertEquals(EISException.OPERATION_PROPERTY_IS_NOT_SET, operation.getErrorCode());
        assertTrue(operation.getMessage().contains("Operation property must be set on the query's interaction."),
                operation.getMessage());

        EISException table = EISException.tableNameIsNotSet();
        assertEquals(EISException.TABLE_NAME_IS_NOT_SET, table.getErrorCode());
        assertTrue(table.getMessage().contains("Target table name is not set. It must be set on the query's descriptor."),
                table.getMessage());
    }

    @Test
    void incorrectEISLoginHasAMessage() {
        EISException ex = EISException.incorrectLoginInstanceProvided(EISLogin.class);
        assertEquals(EISException.INCORRECT_LOGIN_INSTANCE_PROVIDED, ex.getErrorCode());
        assertTrue(ex.getMessage().contains(
                "Incorrect login instance provided. A org.eclipse.persistence.eis.EISLogin must be provided."), ex.getMessage());
        assertFalse(ex.getMessage().contains(NO_TRANSLATION), ex.getMessage());

        // a null class doesn't break the message
        EISException none = EISException.incorrectLoginInstanceProvided(null);
        assertTrue(none.getMessage().contains("A null must be provided."), none.getMessage());
    }

    @Test
    void eisConnectionSpecRefusesAJdbcConnection() {
        // what a DatabaseLogin does with its connector
        EISException ex = assertThrows(EISException.class, () -> new EISConnectionSpec().connect(new java.util.Properties(), null));
        assertEquals(EISException.INCORRECT_LOGIN_INSTANCE_PROVIDED, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("A org.eclipse.persistence.eis.EISLogin must be provided."), ex.getMessage());
    }

    @Test
    void entityTransactionNotActiveHasAMessage() {
        TransactionException ex = TransactionException.entityTransactionNotActive();
        assertEquals(TransactionException.ERROR_NO_ENTITY_TRANSACTION_ACTIVE, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("No entity transaction is currently active."), ex.getMessage());
        assertFalse(ex.getMessage().contains(NO_TRANSLATION), ex.getMessage());
    }

    @Test
    void errorObtainingTsrHasAMessageAndKeepsTheCause() {
        IllegalStateException cause = new IllegalStateException("no registry");
        TransactionException ex = TransactionException.errorObtainingTsr(cause);
        assertEquals(TransactionException.ERROR_OBTAINING_TSR, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("Error obtaining the Transaction Synchronization Registry"), ex.getMessage());
        assertFalse(ex.getMessage().contains(NO_TRANSLATION), ex.getMessage());
        assertSame(cause, ex.getInternalException());
    }

    /**
     * The JTA 1.1 controllers of the server platforms look the registry up in JNDI.
     * Without a naming service the lookup fails (23001) and the constructor throws 23018.
     */
    @Test
    void serverControllersReport23018WhenTheRegistryLookupFails() {
        for (Runnable create : List.<Runnable>of(GlassfishNoTm::new, JBossNoTm::new, WildFlyNoTm::new, WebLogicNoTm::new)) {
            TransactionException ex = assertThrows(TransactionException.class, create::run);
            assertEquals(TransactionException.ERROR_OBTAINING_TSR, ex.getErrorCode(), ex.getMessage());
            assertTrue(ex.getMessage().contains("Error obtaining the Transaction Synchronization Registry"), ex.getMessage());
            assertFalse(ex.getMessage().contains(NO_TRANSLATION), ex.getMessage());
            TransactionException lookup = assertInstanceOf(TransactionException.class, ex.getInternalException());
            assertEquals(TransactionException.ERROR_DOING_JNDI_LOOKUP, lookup.getErrorCode());
        }
    }

    /** The base controller logs a failed lookup instead, and has no registry. */
    @Test
    void baseControllerDoesNotThrowWhenTheRegistryLookupFails() {
        assertNull(new BaseNoTm().getTransactionSynchronizationRegistry());
    }

    @Test
    void baseControllerReports23018WhenAcquiringTheRegistryThrows() {
        TransactionException ex = assertThrows(TransactionException.class, FailingTsr::new);
        assertEquals(TransactionException.ERROR_OBTAINING_TSR, ex.getErrorCode());
        assertEquals("registry failed", ex.getInternalException().getMessage());
    }

    private static ResourceBundle bundle(Class<?> type) {
        return ResourceBundle.getBundle(bundleName(type), Locale.ROOT, type.getClassLoader());
    }

    /** The bundle name that ExceptionMessageGenerator uses. */
    private static String bundleName(Class<?> type) {
        return type.getPackageName() + ".i18n." + type.getSimpleName() + "Resource";
    }

    // the transaction manager lookups would fail first without a naming service

    static final class GlassfishNoTm extends GlassfishTransactionController11 {
        @Override
        protected TransactionManager acquireTransactionManager() {
            return null;
        }
    }

    static final class JBossNoTm extends JBossTransactionController11 {
        @Override
        protected TransactionManager acquireTransactionManager() {
            return null;
        }
    }

    static final class WildFlyNoTm extends WildFlyTransactionController11 {
        @Override
        protected TransactionManager acquireTransactionManager() {
            return null;
        }
    }

    static final class WebLogicNoTm extends WebLogicTransactionController11 {
        @Override
        protected TransactionManager acquireTransactionManager() {
            return null;
        }
    }

    static final class BaseNoTm extends JTA11TransactionController {
        @Override
        protected TransactionManager acquireTransactionManager() {
            return null;
        }
    }

    static final class FailingTsr extends JTA11TransactionController {
        @Override
        protected TransactionManager acquireTransactionManager() {
            return null;
        }

        @Override
        protected jakarta.transaction.TransactionSynchronizationRegistry acquireTransactionSynchronizationRegistry() {
            throw new IllegalStateException("registry failed");
        }
    }
}
