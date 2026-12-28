/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2023, 2024 Oracle and/or its affiliates. All rights reserved.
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
package org.eclipse.persistence.asm.internal.platform.ow2;

import org.objectweb.asm.Opcodes;

import java.lang.System.Logger.Level;
import java.lang.reflect.Field;
import java.security.AccessController;
import java.security.PrivilegedAction;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Java SE versions known to the ASM library.
 */
public final class JavaVersions {

    private JavaVersions() {
    }

    /**
     * Only created for a message: it starts the logging of the JDK, and the weaving agent runs before an application
     * can configure that.
     */
    private static System.Logger log() {
        return System.getLogger("org.eclipse.persistence.asm");
    }

    /**
     * Newest Java SE version known to ASM.
     */
    public static String getLatestJavaVersion() {
        List<String> versions = new ArrayList<>(getVersionMap().keySet());
        return versions.get(versions.size() - 1);
    }

    /**
     * Newest class file version which is known to ASM and can be used on the running JVM.
     */
    public static int getLatestClassVersion() {
        final Map<String, Integer> versionMap = getVersionMap();
        final List<String> versions = new ArrayList<>(versionMap.keySet());
        final String oldest = versions.get(0);
        final String latest = versions.get(versions.size() - 1);

        // let's default to oldest supported Java SE version
        String v = oldest;
        if (System.getSecurityManager() == null) {
            v = System.getProperty("java.specification.version");
        } else {
            try {
                v = AccessController.doPrivileged(new PrivilegedAction<>() {
                    @Override
                    public String run() {
                        return System.getProperty("java.specification.version");
                    }
                });
            } catch (Throwable t) {
                // ie SecurityException
                log().log(Level.WARNING, "Cannot read 'java.specification.version' property.", t);
                if (log().isLoggable(Level.DEBUG)) {
                    log().log(Level.DEBUG, "Generating bytecode for Java SE ''{0}''.", v);
                }
            }
        }
        Integer version = versionMap.get(v);
        if (version == null) {
            // current JDK is either too new
            if (latest.compareTo(v) < 0) {
                log().log(Level.WARNING, "Java SE ''{0}'' is not fully supported yet. Report this error to the EclipseLink open source project.", v);
                if (log().isLoggable(Level.DEBUG)) {
                    log().log(Level.DEBUG, "Generating bytecode for Java SE ''{0}''.", latest);
                }
                version = versionMap.get(latest);
            } else {
                // or too old
                String key = oldest;
                log().log(Level.WARNING, "Java SE ''{0}'' is too old.", v);
                if (log().isLoggable(Level.DEBUG)) {
                    log().log(Level.DEBUG, "Generating bytecode for Java SE ''{0}''.", key);
                }
                version = versionMap.get(key);
            }
        }
        return version;
    }

    private static Map<String, Integer> getVersionMap() {
        final Map<String, Integer> versionMap = new LinkedHashMap<>();
        Pattern searchPattern = Pattern.compile("^V\\d((_\\d)?|\\d*)");
        try {
            for (Field f : Opcodes.class.getDeclaredFields()) {
                if (searchPattern.matcher(f.getName()).matches()) {
                    versionMap.put(f.getName().replace("V", "").replace('_', '.'), f.getInt(null));
                }
            }
        } catch (IllegalAccessException ex) {
            log().log(Level.ERROR, "Error Java versions map from Opcodes.class fields.", ex);
            throw new RuntimeException(ex);
        }
        return versionMap;
    }
}
