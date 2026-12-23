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

package org.eclipse.persistence.jpa.test.record;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceConfiguration;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.logging.DefaultSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.logging.SessionLogEntry;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.Assert.assertEquals;

/**
 * A record can't be an entity or a mapped superclass by the specification, using it so logs a warning.
 */
@RunWith(EmfRunner.class)
public class TestRecordAsEntity {

    @Emf(name = "record-as-entity")
    private EntityManagerFactory emf;

    @Test
    public void warningIsLogged() {
        PersistenceConfiguration configuration = new PersistenceConfiguration("record-as-entity-warning");
        configuration.mappingFile("META-INF/record-as-entity/orm.xml");
        configuration.property(PersistenceUnitProperties.LOGGING_LOGGER, WarningLog.class.getName());
        emf.getProperties().forEach((name, value) -> {
            if (name.startsWith("jakarta.persistence.jdbc.")) {
                configuration.property(name, value);
            }
        });
        WarningLog.WARNINGS.clear();
        try (EntityManagerFactory factory = configuration.createEntityManagerFactory()) {
            factory.createEntityManager().close();
        }
        assertEquals(List.of("metadata_warning_record_as_entity " + EntityRecord.class.getName(),
                "metadata_warning_record_as_mapped_superclass " + SuperRecord.class.getName()), WarningLog.WARNINGS.stream().sorted().toList());
    }

    public static class WarningLog extends DefaultSessionLog {
        static final List<String> WARNINGS = new CopyOnWriteArrayList<>();

        @Override
        public void log(SessionLogEntry entry) {
            if (entry.getLevel() == SessionLog.WARNING && entry.getMessage().startsWith("metadata_warning_record")) {
                WARNINGS.add(entry.getMessage() + " " + entry.getParameters()[0]);
            }
        }
    }

    // The build weaves every annotated entity of this module, so these are mapped only in XML.

    public record EntityRecord(@Id int id, String name) {
    }

    public record SuperRecord(int number) {
    }

    public static class EntityClass {
        @Id
        int id;
    }
}
