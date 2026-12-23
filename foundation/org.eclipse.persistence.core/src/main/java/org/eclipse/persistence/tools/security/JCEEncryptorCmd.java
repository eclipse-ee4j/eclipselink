/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2023 Oracle and/or its affiliates. All rights reserved.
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
package org.eclipse.persistence.tools.security;

import org.eclipse.persistence.internal.localization.LoggingLocalization;
import org.eclipse.persistence.internal.security.JCEEncryptor;

/**
 * Encrypts a clear password with {@link JCEEncryptor}.
 * Decryption uses only that encryptor's external AES key.
 * A password encrypted with the previous built-in key cannot be decrypted.
 * Obtain the original clear password and encrypt that clear password.
 */
public final class JCEEncryptorCmd {

    /**
     * Clear password that is not placed on the process command line.
     * The name has no period, so dash keeps it.
     */
    public static final String PASSWORD_ENVIRONMENT = "ECLIPSELINK_PASSWORD";

    private final JCEEncryptor jceEncryptor;

    public JCEEncryptorCmd() throws Exception {
        // Older ciphers are not initialized here. A built-in key must not open them.
        jceEncryptor = new JCEEncryptor();
    }

    public static void main(String[] args) throws Exception {
        JCEEncryptorCmd encryptorCmd = new JCEEncryptorCmd();
        encryptorCmd.start(args);
    }

    private void start(String[] args) throws Exception {
        String password = clearPassword(args);
        if (password == null) {
            System.out.println(LoggingLocalization.buildMessage("encryptor_script_usage", null));
            System.out.println(LoggingLocalization.buildMessage("encryptor_script_description", null));
            return;
        }
        // Print only the new ciphertext. Do not print the clear password or the key.
        String encrypted = jceEncryptor.encryptPassword(decryptPassword(password));
        System.out.println(LoggingLocalization.buildMessage("encryptor_script_output", new Object[] {encrypted}));
    }

    /**
     * Prefer an explicit {@code -ip} argument. Otherwise, when no arguments were
     * passed, read {@link #PASSWORD_ENVIRONMENT}. A wrong argument list prints usage
     * and does not read the environment.
     *
     * @return the clear password, or null when usage should be printed
     */
    private static String clearPassword(String[] args) {
        if (args.length >= 2 && "-ip".equals(args[0])) {
            return args[1];
        }
        if (args.length == 0) {
            return System.getenv(PASSWORD_ENVIRONMENT);
        }
        return null;
    }

    public String decryptPassword(String encryptedPwd) throws Exception {
        return jceEncryptor.decryptPassword(encryptedPwd);
    }
}
