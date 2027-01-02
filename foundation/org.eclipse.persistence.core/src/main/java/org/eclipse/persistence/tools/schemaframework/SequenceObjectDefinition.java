/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation.
 * Copyright (c) 1998, 2025 Oracle and/or its affiliates. All rights reserved.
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
//     Oracle - initial API and implementation from Oracle TopLink
//     07/25/2008-1.0   Michael OBrien
//       - 242120: Let the DB exception in alterOnDatabase() propagate so as not to
//                         cause an infinite loop when ddl generation updates fail on a JTA DS
//     09/14/2011-2.3.1 Guy Pelletier
//       - 357533: Allow DDL queries to execute even when Multitenant entities are part of the PU
//     12/03/2026: Doug Clarke
//       - #3076: report the sequence's schema so it is created and dropped with database schemas
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.tools.schemaframework;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.util.Set;

import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.exceptions.EclipseLinkException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.sequencing.Sequence;

/**
 * <p>
 * <b>Purpose</b>: Sequence definition Native Sequence object.
 * </p>
 */
public class SequenceObjectDefinition extends SequenceDefinition {

    // Pinned to the value computed for this class before #3076 changed its members, so that
    // serialized definitions stay compatible across versions.
    private static final long serialVersionUID = 6361633164274572439L;

    private String options;

    /**
     * INTERNAL:
     * Should be a sequence defining sequence object in the db:
     * either NativeSequence with shouldAcquireValueAfterInsert() returning false;
     * or DefaultSequence (only if case platform.getDefaultSequence() is a
     * NativeSequence with shouldAcquireValueAfterInsert() returning false).
     * @deprecated Use {@linkplain #SequenceObjectDefinition(String)} instead.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    @SuppressWarnings({"removal"})
    public SequenceObjectDefinition(Sequence sequence) {
        super(sequence);
    }


    public SequenceObjectDefinition(String name) {
        super(name);
    }

    /**
     * Return the schema of the sequence object, so that it is created and dropped
     * with the database schemas of the tables.
     */
    @Override
    public String getDatabaseSchema() {
        return getQualifier();
    }

    @Override
    public boolean shouldCreateDatabaseSchema(Set<String> createdDatabaseSchemas) {
        return hasDatabaseSchema() && !createdDatabaseSchemas.contains(getDatabaseSchema());
    }

    /**
     * INTERNAL:
     * Write the create schema DDL.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void createDatabaseSchema(AbstractSession session, Writer writer, Set<String> createdDatabaseSchemas) throws EclipseLinkException {
        write(writer, session.getPlatform().getCreateDatabaseSchemaString(getDatabaseSchema()));
        createdDatabaseSchemas.add(getDatabaseSchema());
    }

    /**
     * INTERNAL:
     * Execute the create schema DDL.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void createDatabaseSchemaOnDatabase(AbstractSession session, Set<String> createdDatabaseSchemas) throws EclipseLinkException {
        // Tag the schema first: like a table's, it is only attempted once.
        createdDatabaseSchemas.add(getDatabaseSchema());
        session.priviledgedExecuteNonSelectingCall(new SQLCall(session.getPlatform().getCreateDatabaseSchemaString(getDatabaseSchema())));
    }

    /**
     * INTERNAL:
     * Write the drop schema DDL.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void dropDatabaseSchema(AbstractSession session, Writer writer) throws EclipseLinkException {
        write(writer, session.getPlatform().getDropDatabaseSchemaString(getDatabaseSchema()));
    }

    /**
     * INTERNAL:
     * Execute the drop schema DDL.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void dropDatabaseSchemaOnDatabase(AbstractSession session) throws EclipseLinkException {
        session.priviledgedExecuteNonSelectingCall(new SQLCall(session.getPlatform().getDropDatabaseSchemaString(getDatabaseSchema())));
    }

    private static void write(Writer writer, String ddl) {
        try {
            writer.write(ddl);
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
    }

    /**
     * INTERNAL:
     * Return the SQL required to create the Oracle sequence object.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildCreationWriter(AbstractSession session, Writer writer) {
        try {
            // startWith value calculated using the initial value and increment.
            // The first time TopLink calls select nextval, the value equal to startWith is returned.
            // The first sequence value EclipseLink may assign is startWith - getIncrement() + 1.
            int startWith = getInitialValue() + getPreallocationSize() - 1;
            session.getPlatform().buildSequenceObjectCreationWriter(writer, getFullName(), getPreallocationSize(), startWith);
            if (options != null && !options.isEmpty()) {
                writer.write(" " + options);
            }
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
        return writer;
    }

    /**
     * INTERNAL:
     * Return the SQL required to drop the Oracle sequence object.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildDeletionWriter(AbstractSession session, Writer writer) {
        try {
            session.getPlatform().buildSequenceObjectDeletionWriter(writer, getFullName());
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
        return writer;
    }

    /**
     * INTERNAL:
     * Return the SQL required to alter INCREMENT BY
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildAlterIncrementWriter(AbstractSession session, Writer writer) {
        try {
            session.getPlatform().buildSequenceObjectAlterIncrementWriter(writer, getFullName(), getPreallocationSize());
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
        return writer;
    }

    /**
     * INTERNAL:
     * Check if the sequence object already exists, in which case don't create it.
     * @deprecated Implement {@code DatabasePlatform.checkSequenceExists(...)} instead.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    @SuppressWarnings({"removal"})
    public boolean checkIfExist(AbstractSession session) throws DatabaseException {
        boolean isConnected = sequence.isConnected();
        // temporary connect sequence if it's not connected.
        if(!isConnected) {
            sequence.onConnect(session.getPlatform());
        }
        try {
            if(sequence.shouldUsePreallocation()) {
                sequence.getGeneratedVector(null, session);
            } else {
                sequence.getGeneratedValue(null, session);
            }
            return true;
        } catch (DatabaseException databaseException) {
            return false;
        } catch (ValidationException validationException) {
            // This exception indicates that the current preallocationSize
            // is greater than the returned value.
            // It should be ignored because sequence actually exists in the db.
            if(validationException.getErrorCode() == ValidationException.SEQUENCE_SETUP_INCORRECTLY) {
                return true;
            } else {
                throw validationException;
            }
        } finally {
            if(!isConnected) {
                sequence.onDisconnect(session.getPlatform());
            }
        }
    }

    /**
     * INTERNAL:
     * Indicates whether alterIncrement is supported
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public boolean isAlterSupported(AbstractSession session) {
        return session.getPlatform().isAlterSequenceObjectSupported();
    }

    /**
     * INTERNAL:
     * Execute the SQL required to alter sequence increment.
     * Assume that the sequence exists.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void alterOnDatabase(AbstractSession session) throws EclipseLinkException {
        // Bug# 242120: Let the DatabaseException propagate and do not call
        // createOnDatabase(session) which would cause an infinite loop on a JTA connection
        session.priviledgedExecuteNonSelectingCall(new SQLCall(buildAlterIncrementWriter(session, new StringWriter()).toString()));
    }

    /**
     * INTERNAL:
     * Execute the SQL required to alter sequence increment.
     * Assume that the sequence exists.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void alterIncrement(AbstractSession session, Writer schemaWriter) throws ValidationException {
        if (schemaWriter == null) {
            this.alterOnDatabase(session);
        } else {
            this.buildAlterIncrementWriter(session, schemaWriter);
        }
    }

    /**
     * Return the SQL fragment appended to the statement that creates this sequence.
     */
    public String getOptions() {
        return options;
    }

    /**
     * Set the SQL fragment appended to the statement that creates this sequence.
     */
    public void setOptions(String options) {
        this.options = options;
    }
}
