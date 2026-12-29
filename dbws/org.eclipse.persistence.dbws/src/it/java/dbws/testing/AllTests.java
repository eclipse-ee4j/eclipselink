/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2011, 2020 Oracle and/or its affiliates. All rights reserved.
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
//     David McCann - Dec.05, 2012 - 2.4.2 - Initial Implementation
package dbws.testing;

//JUnit4 imports
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.StringTokenizer;

import org.junit.runner.RunWith;
import org.junit.runners.Suite;
import org.junit.runners.Suite.SuiteClasses;

//testing imports
import dbws.testing.keymappings.KeyMappingsTestSuite;
import dbws.testing.relationships.RelationshipsTestSuite;
import dbws.testing.xrdynamicentity.XRDynamicEntityTestSuite;
import dbws.testing.xrservicefactory.XRServiceFactorySecureXmlTestSuite;
import dbws.testing.xrservicefactory.XRServiceFactoryWithoutAsmTestSuite;
import static dbws.testing.DBWSTestHelper.DATABASE_DRIVER_KEY;
import static dbws.testing.DBWSTestHelper.DATABASE_PASSWORD_KEY;
import static dbws.testing.DBWSTestHelper.DATABASE_URL_KEY;
import static dbws.testing.DBWSTestHelper.DATABASE_USERNAME_KEY;
import static dbws.testing.DBWSTestHelper.DEFAULT_DATABASE_DRIVER;
import static dbws.testing.DBWSTestHelper.DEFAULT_DATABASE_PASSWORD;
import static dbws.testing.DBWSTestHelper.DEFAULT_DATABASE_URL;
import static dbws.testing.DBWSTestHelper.DEFAULT_DATABASE_USERNAME;

@RunWith(Suite.class)
@SuiteClasses({
    KeyMappingsTestSuite.class,
    RelationshipsTestSuite.class,
    XRDynamicEntityTestSuite.class,
    XRServiceFactorySecureXmlTestSuite.class,
    XRServiceFactoryWithoutAsmTestSuite.class
  }
)

/**
 * Responsible for running the suite of non-oracle (MYSQL) DBWS runtime tests.
 *
 */
public class AllTests {
    public static final String DELIM = "|";

    /**
     * Build a database connection (MYSQL by default) to use when executing create and
     * drop DDL statements.
     */
    public static Connection buildConnection() throws ClassNotFoundException, SQLException {
        String username = System.getProperty(DATABASE_USERNAME_KEY, DEFAULT_DATABASE_USERNAME);
        String password = System.getProperty(DATABASE_PASSWORD_KEY, DEFAULT_DATABASE_PASSWORD);
        String url = System.getProperty(DATABASE_URL_KEY, DEFAULT_DATABASE_URL);
        Class.forName(System.getProperty(DATABASE_DRIVER_KEY, DEFAULT_DATABASE_DRIVER));
        return DriverManager.getConnection(url, username, password);
    }

    /**
     * Execute the given DDL string.  If more than one statement is contained within the
     * given string, it is expected that the statements are separated by '|'.  All statements
     * are executed, then the first failure is thrown with the other ones suppressed in it.
     */
    public static void runDdl(String ddl) throws ClassNotFoundException, SQLException {
        SQLException failure = null;
        try (Connection connection = buildConnection(); Statement stmt = connection.createStatement()) {
            StringTokenizer stok = new StringTokenizer(ddl, DELIM);
            while (stok.hasMoreTokens()) {
                try {
                    stmt.execute(stok.nextToken());
                } catch (SQLException e) {
                    if (failure == null) {
                        failure = e;
                    } else {
                        failure.addSuppressed(e);
                    }
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}
