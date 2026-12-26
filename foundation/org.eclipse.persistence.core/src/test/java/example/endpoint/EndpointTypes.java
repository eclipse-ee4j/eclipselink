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

package example.endpoint;

import java.io.Serializable;
import java.sql.SQLException;

/**
 * Fixtures for remote registration tests. They are not in
 * {@code org.eclipse.persistence}, so the platform prefix does not trust them.
 * They are not the classes other tests expect to stay unregistered.
 */
public final class EndpointTypes {
    private EndpointTypes() {
    }

    public static class RegisteredHolder implements Serializable {
        private static final long serialVersionUID = 1L;
        public RegisteredFailure failure;
    }

    public static class RegisteredFailure extends Exception {
        private static final long serialVersionUID = 1L;

        public RegisteredFailure(String message) {
            super(message);
        }
    }

    public static class VendorSql extends SQLException {
        private static final long serialVersionUID = 1L;
    }

    public static class RegisteredDetail extends SQLException {
        private static final long serialVersionUID = 1L;
        public int product = 17;
    }

    public static class RegisteredReason extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    public static class PlainReason extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    public static class FirstEntity implements Serializable {
        private static final long serialVersionUID = 1L;
        public int id;
    }

    public static class SecondEntity implements Serializable {
        private static final long serialVersionUID = 1L;
        public int id;
    }
}
