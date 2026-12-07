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

package org.eclipse.persistence.internal.jpa.weaving;

import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.DefaultSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.logging.SessionLogEntry;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A record that is present in the weaver's class-details map must be left unchanged.
 * Skipping {@code visit()} without marking the class already weaved makes ASM call
 * {@code String.hashCode()} on a null class name (GlassFish issue 26341).
 */
public class RecordPersistenceWeaverTest {

    @Test
    void testRecordIsNotWovenAndDoesNotThrow() throws Exception {
        String binaryName = WeaverRecordFixture.class.getName().replace('.', '/');
        byte[] bytes;
        try (InputStream in = WeaverRecordFixture.class.getClassLoader().getResourceAsStream(binaryName + ".class")) {
            bytes = in.readAllBytes();
        }

        ClassDetails details = new ClassDetails();
        details.setClassName(binaryName);
        details.setShouldWeaveInternal(true);
        details.setIsEmbedable(true);
        details.setAttributesMap(new HashMap<>());
        details.setGetterMethodToAttributeDetails(new HashMap<>());
        details.setSetterMethodToAttributeDetails(new HashMap<>());

        SessionLog previous = AbstractSessionLog.getLog();
        CapturingLog capturing = new CapturingLog();
        capturing.setLevel(SessionLog.ALL);
        AbstractSessionLog.setLog(capturing);
        try {
            PersistenceWeaver weaver = new PersistenceWeaver(Map.of(binaryName, details));
            byte[] transformed = weaver.transform(
                    WeaverRecordFixture.class.getClassLoader(), binaryName, null, null, bytes);

            String logged = String.join("\n", capturing.messages);
            assertFalse(logged.contains("exception_while_weaving"), logged);
            assertFalse(logged.contains("String.hashCode()"), logged);
            assertNull(transformed, "record bytes must be left unchanged");
        } finally {
            AbstractSessionLog.setLog(previous);
        }
    }

    private static final class CapturingLog extends DefaultSessionLog {
        private final List<String> messages = new ArrayList<>();

        @Override
        public void log(SessionLogEntry entry) {
            StringBuilder builder = new StringBuilder();
            if (entry.getMessage() != null) {
                builder.append(entry.getMessage());
            }
            if (entry.getParameters() != null) {
                for (Object parameter : entry.getParameters()) {
                    builder.append(' ').append(parameter);
                }
            }
            messages.add(builder.toString());
            super.log(entry);
        }
    }
}
