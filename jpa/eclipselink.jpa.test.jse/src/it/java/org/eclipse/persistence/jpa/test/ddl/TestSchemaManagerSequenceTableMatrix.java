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
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.ddl;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.CreateDropRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.sequencing.Sequence;
import org.eclipse.persistence.sequencing.TableSequence;
import org.eclipse.persistence.sequencing.UnaryTableSequence;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.tools.schemaframework.SchemaManager;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Runs create, truncate, drop and replace for every combination of
 * <ul>
 * <li>the kind of table that holds the counters ({@link Kind}),
 * <li>how the sequence is registered ({@link Registration}),
 * <li>how its table name is spelled ({@link Spelling}), and
 * <li>whether an entity maps that table, a table of the same name in another schema, or neither ({@link Mapped}).
 * </ul>
 * Where the counters are is not written down here: the next id that the sequence itself returns shows whether an
 * operation used the table that the sequence uses. A table of the same name in another schema has a row that must
 * survive every operation, and truncate also runs in a caller's transaction, whose work must survive.
 * (eclipse-ee4j/eclipselink#3103)
 * <p>
 * A native sequence that delegates to a table is not here, because create() has no definition for it
 * (eclipse-ee4j/eclipselink#3292).
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerSequenceTableMatrix {
    private static final String SUFFIX = UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase(Locale.ROOT);
    private static final String SCHEMA = "SMXS_" + SUFFIX;
    private static final String DELIMITED_SCHEMA = "Smxd_" + SUFFIX;
    private static final String OTHER_SCHEMA = "SMXO_" + SUFFIX;
    private static final String TABLE = "SMX_SEQ_" + SUFFIX;
    private static final String DELIMITED_TABLE = "Smx_Seq_" + SUFFIX;
    private static final String DEFAULT_TABLE = "SMX_DEF_" + SUFFIX;
    private static final String USER = "SMX_USER_" + SUFFIX;
    private static final String WORK = "SMX_WORK_" + SUFFIX;
    private static final String REFERRING = "SMX_REF_" + SUFFIX;
    private static final String SEQUENCE = "SMX_IDS";
    private static final long UNRELATED = 777L;

    private enum Kind { TABLE, UNARY }

    private enum Registration {
        NAMED,
        // The default sequence is another one, of the same kind or of the other kind
        BESIDE_SAME_KIND, BESIDE_OTHER_KIND,
        DEFAULT,
        // Refers by its own name to a default sequence of another name
        REFERENCE
    }

    private enum Spelling { NO_SCHEMA, QUALIFIER, LOWER_CASE, INLINE, LOGIN_QUALIFIER, DELIMITED }

    private enum Mapped { NO, SEQUENCE_TABLE, NAMESAKE }

    public static class User {
        // int, so that its column has the type of the column that refers to it on every database
        public int id;
    }

    public static class Counter {
        public String name;
        public long count;
    }

    // Supplies the connection settings; its own tables are never created.
    @Emf(name = "SequenceTableMatrix", classes = {CreateDropRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory emf;

    private final List<String> failures = new ArrayList<>();
    private int cells;

    @Before
    public void createSchemas() {
        if (!platform().isOracle()) {
            for (String schema : List.of(SCHEMA, delimit(DELIMITED_SCHEMA), OTHER_SCHEMA)) {
                execute("CREATE SCHEMA " + schema);
            }
        }
    }

    @After
    public void dropSchemas() {
        if (!platform().isOracle()) {
            for (String schema : List.of(SCHEMA, delimit(DELIMITED_SCHEMA), OTHER_SCHEMA)) {
                execute(schemasAreCatalogs() ? "DROP DATABASE " + schema
                        : "DROP SCHEMA " + schema + (platform().isSQLServer() ? "" : " RESTRICT"));
            }
        }
    }

    @Test
    public void tableNamed() {
        runAll(Kind.TABLE, Registration.NAMED);
    }

    @Test
    public void tableBesideTableDefault() {
        runAll(Kind.TABLE, Registration.BESIDE_SAME_KIND);
    }

    @Test
    public void tableBesideUnaryDefault() {
        runAll(Kind.TABLE, Registration.BESIDE_OTHER_KIND);
    }

    @Test
    public void tableDefault() {
        runAll(Kind.TABLE, Registration.DEFAULT);
    }

    @Test
    public void tableReference() {
        runAll(Kind.TABLE, Registration.REFERENCE);
    }

    @Test
    public void unaryNamed() {
        runAll(Kind.UNARY, Registration.NAMED);
    }

    @Test
    public void unaryBesideUnaryDefault() {
        runAll(Kind.UNARY, Registration.BESIDE_SAME_KIND);
    }

    @Test
    public void unaryBesideTableDefault() {
        runAll(Kind.UNARY, Registration.BESIDE_OTHER_KIND);
    }

    @Test
    public void unaryDefault() {
        runAll(Kind.UNARY, Registration.DEFAULT);
    }

    @Test
    public void unaryReference() {
        runAll(Kind.UNARY, Registration.REFERENCE);
    }

    private void runAll(Kind kind, Registration registration) {
        for (Spelling spelling : Spelling.values()) {
            for (Mapped mapped : Mapped.values()) {
                if (applies(spelling, mapped)) {
                    cells++;
                    new Cell(kind, registration, spelling, mapped).run();
                }
            }
        }
        Assert.assertTrue("No combination applies", cells > 0);
        Assert.assertTrue(failures.size() + " failed checks in " + cells + " combinations:\n"
                + String.join("\n", failures), failures.isEmpty());
    }

    private boolean applies(Spelling spelling, Mapped mapped) {
        if (platform().isOracle() && (spelling != Spelling.NO_SCHEMA || mapped == Mapped.NAMESAKE)) {
            return false; // Oracle schemas are users and are not created by CREATE SCHEMA
        }
        if (spelling == Spelling.LOWER_CASE && schemasAreCatalogs()) {
            return false; // Names of databases and tables can be case sensitive
        }
        // Without a schema the sequence table may be the mapped one, so truncate() keeps it
        return spelling != Spelling.NO_SCHEMA || mapped != Mapped.NAMESAKE;
    }

    private class Cell {
        final Kind kind;
        final Registration registration;
        final Spelling spelling;
        final Mapped mapped;
        final String schema;
        final String table;
        // The tables by the names that the test's own SQL uses
        final String sequenceTable;
        final String namesake;
        final String mappedNamesake;
        final String user;
        String step;

        Cell(Kind kind, Registration registration, Spelling spelling, Mapped mapped) {
            this.kind = kind;
            this.registration = registration;
            this.spelling = spelling;
            this.mapped = mapped;
            boolean delimited = spelling == Spelling.DELIMITED;
            schema = delimited ? delimit(DELIMITED_SCHEMA) : SCHEMA;
            table = delimited ? delimit(DELIMITED_TABLE) : TABLE;
            boolean inDefaultSchema = spelling == Spelling.NO_SCHEMA;
            sequenceTable = inDefaultSchema ? table : schema + "." + table;
            namesake = platform().isOracle() ? null : inDefaultSchema ? schema + "." + table : table;
            mappedNamesake = OTHER_SCHEMA + "." + table;
            user = spelling == Spelling.LOGIN_QUALIFIER ? SCHEMA + "." + USER : USER;
        }

        void run() {
            DatabaseSession session = null;
            try {
                step = "setup";
                execute("CREATE TABLE " + WORK + " (ID INTEGER NOT NULL PRIMARY KEY)");
                if (namesake != null) {
                    execute("CREATE TABLE " + namesake + columns(), insertCounter(namesake));
                }
                session = login();
                operations(session);
            } catch (Exception | AssertionError failure) {
                fail(failure.toString());
            } finally {
                if (session != null) {
                    if (session.isInTransaction()) {
                        session.rollbackTransaction();
                    }
                    session.logout();
                }
                cleanUp();
            }
        }

        void operations(DatabaseSession session) {
            step = "create";
            new SchemaManager(session).createDefaultTables(false);
            checkNamesake();
            checkNextId(session, 1);

            step = "create again";
            new SchemaManager(session).createDefaultTables(false);
            checkNamesake();
            checkNextId(session, 2);

            step = "truncate";
            execute("INSERT INTO " + user + " (ID) VALUES (1)");
            if (mapped == Mapped.NAMESAKE) {
                execute(insertCounter(mappedNamesake));
            }
            new SchemaManager(session).truncateDefaultTables(false);
            checkNamesake();
            checkEmptied(user, spelling == Spelling.LOGIN_QUALIFIER);
            if (mapped == Mapped.NAMESAKE) {
                checkEmptied(mappedNamesake, true);
            }
            checkNextId(session, 3);

            step = "truncate in a caller's transaction";
            // Most databases refuse TRUNCATE TABLE for a table that another one refers to
            execute("DELETE FROM " + user, "INSERT INTO " + user + " (ID) VALUES (1)",
                    "CREATE TABLE " + REFERRING + " (ID INTEGER, FOREIGN KEY (ID) REFERENCES " + user + " (ID))");
            session.beginTransaction();
            session.executeNonSelectingSQL("INSERT INTO " + WORK + " (ID) VALUES (1)");
            new SchemaManager(session).truncateDefaultTables(false);
            session.commitTransaction();
            check("rows of the caller", 1L, value("COUNT(*)", WORK));
            checkNamesake();
            checkEmptied(user, spelling == Spelling.LOGIN_QUALIFIER);
            checkNextId(session, 4);
            execute("DROP TABLE " + REFERRING);

            step = "drop";
            new SchemaManager(session).dropDefaultTables();
            checkNamesake();

            step = "create after drop";
            new SchemaManager(session).createDefaultTables(false);
            checkNamesake();
            checkNextId(session, 1);

            step = "replace sequences";
            new SchemaManager(session).replaceSequences();
            checkNamesake();
            checkNextId(session, 1);

            step = "last drop";
            new SchemaManager(session).dropDefaultTables();
            checkNamesake();
        }

        DatabaseSession login() {
            ServerSession server = ((JpaEntityManagerFactory) emf).getServerSession();
            DatabaseLogin login = (DatabaseLogin) server.getDatasourceLogin().clone();
            if (spelling == Spelling.LOGIN_QUALIFIER) {
                login.setTableQualifier(SCHEMA);
            }
            String name = register(login);

            RelationalDescriptor userDescriptor = new RelationalDescriptor();
            userDescriptor.setJavaClass(User.class);
            userDescriptor.setTableName(USER);
            userDescriptor.addPrimaryKeyFieldName("ID");
            userDescriptor.setSequenceNumberFieldName("ID");
            userDescriptor.setSequenceNumberName(name);
            userDescriptor.addDirectMapping("id", "ID");
            Project project = new Project(login);
            project.addDescriptor(userDescriptor);

            if (mapped != Mapped.NO) {
                RelationalDescriptor counter = new RelationalDescriptor();
                counter.setJavaClass(Counter.class);
                counter.setTableName(mapped == Mapped.NAMESAKE ? mappedNamesake : sequenceTable);
                counter.addDirectMapping("count", "SEQ_COUNT");
                if (kind == Kind.TABLE) {
                    counter.addPrimaryKeyFieldName("SEQ_NAME");
                    counter.addDirectMapping("name", "SEQ_NAME");
                } else {
                    counter.addPrimaryKeyFieldName("SEQ_COUNT");
                }
                project.addDescriptor(counter);
            }
            DatabaseSession session = project.createDatabaseSession();
            session.setSessionLog(server.getSessionLog());
            session.login();
            return session;
        }

        // Registers the sequence and returns the name to use it by
        String register(DatabaseLogin login) {
            String tableName = switch (spelling) {
                case LOWER_CASE -> TABLE.toLowerCase(Locale.ROOT);
                case INLINE -> SCHEMA + "." + TABLE;
                default -> table;
            };
            String qualifier = switch (spelling) {
                case QUALIFIER, DELIMITED -> schema;
                case LOWER_CASE -> SCHEMA.toLowerCase(Locale.ROOT);
                default -> null;
            };
            // The table of a unary sequence has the name of the sequence
            String name = kind == Kind.UNARY ? tableName : SEQUENCE;
            Sequence sequence = sequence(kind, registration == Registration.REFERENCE ? DEFAULT_TABLE : name, tableName);
            if (qualifier != null) {
                sequence.setQualifier(qualifier);
            }
            switch (registration) {
                case NAMED -> login.addSequence(sequence);
                case BESIDE_SAME_KIND, BESIDE_OTHER_KIND -> {
                    Kind other = registration == Registration.BESIDE_SAME_KIND ? kind
                            : kind == Kind.TABLE ? Kind.UNARY : Kind.TABLE;
                    login.setDefaultSequence(sequence(other, DEFAULT_TABLE, DEFAULT_TABLE));
                    login.addSequence(sequence);
                }
                case DEFAULT, REFERENCE -> login.setDefaultSequence(sequence);
            }
            return name;
        }

        Sequence sequence(Kind kind, String name, String tableName) {
            return kind == Kind.UNARY ? new UnaryTableSequence(name, 1, "SEQ_COUNT")
                    : new TableSequence(name, 1, tableName, "SEQ_NAME", "SEQ_COUNT");
        }

        String columns() {
            return kind == Kind.TABLE ? " (SEQ_NAME VARCHAR(50) NOT NULL PRIMARY KEY, SEQ_COUNT INTEGER)"
                    : " (SEQ_COUNT INTEGER NOT NULL PRIMARY KEY)";
        }

        // In a table for several sequences the row has the name of this one, so that an unqualified statement finds it
        String insertCounter(String table) {
            return "INSERT INTO " + table + (kind == Kind.TABLE
                    ? " (SEQ_NAME, SEQ_COUNT) VALUES ('" + SEQUENCE + "', " + UNRELATED + ")"
                    : " (SEQ_COUNT) VALUES (" + UNRELATED + ")");
        }

        void checkNextId(DatabaseSession session, long expected) {
            check("next id", expected, session.getNextSequenceNumberValue(User.class).longValue());
        }

        void checkNamesake() {
            if (namesake != null) {
                check("rows in the unrelated " + namesake, 1L, value("COUNT(*)", namesake));
                check("counter in the unrelated " + namesake, UNRELATED, value("MAX(SEQ_COUNT)", namesake));
            }
        }

        // On MySQL and MariaDB the existence check does not find a table in another schema (#3104)
        void checkEmptied(String table, boolean hasSchema) {
            if (!hasSchema || !schemasAreCatalogs()) {
                check("rows in " + table, 0L, value("COUNT(*)", table));
            }
        }

        void check(String what, Long expected, Long actual) {
            if (!Objects.equals(expected, actual)) {
                fail(what + " expected " + expected + " but was " + actual);
            }
        }

        void fail(String message) {
            failures.add(kind + " " + registration + " " + spelling + " mapped=" + mapped + ", " + step + ": "
                    + message.lines().limit(4).reduce("", (a, b) -> a + " " + b.trim()));
        }

        void cleanUp() {
            for (String name : new String[] {REFERRING, user, WORK, DEFAULT_TABLE, SCHEMA + "." + DEFAULT_TABLE,
                    sequenceTable, namesake, mappedNamesake}) {
                if (name != null && value("COUNT(*)", name) != null) {
                    execute("DROP TABLE " + name);
                }
            }
        }
    }

    private DatabasePlatform platform() {
        return ((JpaEntityManagerFactory) emf).getDatabaseSession().getPlatform();
    }

    // MySQL and MariaDB treat a schema as a database
    private boolean schemasAreCatalogs() {
        return platform().isMySQL() || platform().isMariaDB();
    }

    private String delimit(String name) {
        return platform().getStartDelimiter() + name + platform().getEndDelimiter();
    }

    // The value, or null if there is no such table
    private Long value(String expression, String table) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try (Statement statement = em.unwrap(Connection.class).createStatement();
                 ResultSet rows = statement.executeQuery("SELECT " + expression + " FROM " + table)) {
                rows.next();
                return rows.getLong(1);
            } catch (SQLException missing) {
                return null;
            } finally {
                em.getTransaction().rollback();
            }
        }
    }

    private void execute(String... statements) {
        emf.runInTransaction(em -> {
            for (String sql : statements) {
                try (Statement statement = em.unwrap(Connection.class).createStatement()) {
                    statement.execute(sql);
                } catch (SQLException failure) {
                    throw new IllegalStateException("Cannot run " + sql, failure);
                }
            }
        });
    }
}
