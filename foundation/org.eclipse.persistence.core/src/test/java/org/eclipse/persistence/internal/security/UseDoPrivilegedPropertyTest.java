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
//     12/29/2026 - Doug Clarke
//       - #3512: tests for SystemProperties.SECURITY_USE_DO_PRIVILEGED,
//         generated with the assistance of Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.internal.security;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.Permission;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.platform.server.glassfish.GlassfishPlatform;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Checks the {@link SystemProperties#SECURITY_USE_DO_PRIVILEGED} constant and how
 * {@link PrivilegedAccessHelper#shouldUsePrivilegedAccess()} reads the property.
 * <p>
 * The cases with a Security Manager run in a child JVM started with
 * {@code -Djava.security.manager=allow}, which only JDK 23 and earlier accept (JEP 486).
 */
class UseDoPrivilegedPropertyTest {

    private static final String NAME = "eclipselink.security.usedoprivileged";
    private static final String RESULT = "RESULT:";

    @AfterEach
    void reset() {
        System.clearProperty(SystemProperties.SECURITY_USE_DO_PRIVILEGED);
        // also makes the helper read the property again on its next call
        PrivilegedAccessHelper.setDefaultUseDoPrivilegedValue(false);
    }

    @Test
    void constantHasThePropertyName() {
        assertEquals(NAME, SystemProperties.SECURITY_USE_DO_PRIVILEGED);
    }

    @Test
    void ignoredWithoutSecurityManager() {
        assumeTrue(System.getSecurityManager() == null, "a Security Manager is installed");
        System.setProperty(SystemProperties.SECURITY_USE_DO_PRIVILEGED, "true");
        PrivilegedAccessHelper.setDefaultUseDoPrivilegedValue(false);
        assertFalse(PrivilegedAccessHelper.shouldUsePrivilegedAccess(), "property true");
        PrivilegedAccessHelper.setDefaultUseDoPrivilegedValue(true);
        assertFalse(PrivilegedAccessHelper.shouldUsePrivilegedAccess(), "property true, server default true");
        System.clearProperty(SystemProperties.SECURITY_USE_DO_PRIVILEGED);
        PrivilegedAccessHelper.setDefaultUseDoPrivilegedValue(true);
        assertFalse(PrivilegedAccessHelper.shouldUsePrivilegedAccess(), "unset, server default true");
    }

    @Test
    void glassFishPlatformChangesTheDefault() throws Exception {
        assumeTrue(Runtime.version().feature() < 24, "the Security Manager can't be enabled on JDK 24 and later");
        // Loading GlassfishPlatform runs its static initializer, which sets the default to true.
        String out = runWithSecurityManager(GlassFishChild.class, null);
        assertEquals("unset=true false=false", out.strip());
    }

    @Test
    void readWithSecurityManager() throws Exception {
        assumeTrue(Runtime.version().feature() < 24, "the Security Manager can't be enabled on JDK 24 and later");
        // value -> expected result with default false, then with default true
        assertEquals("false true", runWithSecurityManager(Child.class, null).strip(), "unset");
        assertEquals("true true", runWithSecurityManager(Child.class, "true").strip(), "true");
        assertEquals("true true", runWithSecurityManager(Child.class, "TRUE").strip(), "TRUE");
        assertEquals("true true", runWithSecurityManager(Child.class, "True").strip(), "True");
        assertEquals("false false", runWithSecurityManager(Child.class, "false").strip(), "false");
        assertEquals("false false", runWithSecurityManager(Child.class, "yes").strip(), "yes");
        assertEquals("false false", runWithSecurityManager(Child.class, "1").strip(), "1");
        assertEquals("false false", runWithSecurityManager(Child.class, "").strip(), "empty");
        assertEquals("false false", runWithSecurityManager(Child.class, " true").strip(), "leading space");
    }

    @Test
    void securityManagerCannotBeEnabledOnJdk24AndLater() throws Exception {
        assumeTrue(Runtime.version().feature() >= 24, "JDK 23 or earlier");
        // JEP 486: the JVM refuses to start, so the property can't take effect.
        Process process = start(Child.class, "true");
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), "child JVM timed out");
        assertTrue(process.exitValue() != 0, "child JVM started with a Security Manager");
    }

    private static String runWithSecurityManager(Class<?> main, String value) throws Exception {
        Process process = start(main, value);
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), "child JVM timed out");
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.exitValue(), out);
        // the JVM can print warnings and notes of its own; the result is on the marked line
        return out.lines().filter(line -> line.startsWith(RESULT)).map(line -> line.substring(RESULT.length()))
                .reduce((first, last) -> last).orElseThrow(() -> new AssertionError("no result: " + out));
    }

    private static Process start(Class<?> main, String value) throws IOException, URISyntaxException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.add("-Djava.security.manager=allow");
        if (value != null) {
            command.add("-D" + NAME + "=" + value);
        }
        command.add("-cp");
        command.add(location(PrivilegedAccessHelper.class) + File.pathSeparator + location(UseDoPrivilegedPropertyTest.class));
        command.add(main.getName());
        return new ProcessBuilder(command).redirectErrorStream(true).start();
    }

    private static String location(Class<?> type) throws URISyntaxException {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    @SuppressWarnings("removal")
    private static void installPermissiveSecurityManager() {
        System.setSecurityManager(new SecurityManager() {
            @Override
            public void checkPermission(Permission perm) {
                // allow everything; only the presence of a Security Manager matters here
            }
        });
    }

    /** Prints the result with the default false, then with the default true. */
    public static final class Child {
        public static void main(String[] args) {
            installPermissiveSecurityManager();
            PrivilegedAccessHelper.setDefaultUseDoPrivilegedValue(false);
            boolean withFalse = PrivilegedAccessHelper.shouldUsePrivilegedAccess();
            PrivilegedAccessHelper.setDefaultUseDoPrivilegedValue(true);
            boolean withTrue = PrivilegedAccessHelper.shouldUsePrivilegedAccess();
            System.out.println(RESULT + withFalse + " " + withTrue);
        }
    }

    /** Prints the result after loading GlassfishPlatform, unset and then with the property false. */
    public static final class GlassFishChild {
        public static void main(String[] args) throws Exception {
            installPermissiveSecurityManager();
            Class.forName(GlassfishPlatform.class.getName(), true, GlassFishChild.class.getClassLoader());
            boolean unset = PrivilegedAccessHelper.shouldUsePrivilegedAccess();
            System.setProperty(NAME, "false");
            PrivilegedAccessHelper.setDefaultUseDoPrivilegedValue(true); // as a server platform would
            boolean withFalse = PrivilegedAccessHelper.shouldUsePrivilegedAccess();
            System.out.println(RESULT + "unset=" + unset + " false=" + withFalse);
        }
    }
}
