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
//     12/03/2026-6.0 Doug Clarke
//       - 2776: keep the serialized form of the database platforms the portable CAST targets changed,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/06/2026-6.0 Doug Clarke
//       - 2776: HSQLPlatform,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.testing.tests.junit.platform.database;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.persistence.internal.sessions.remote.Transporter;
import org.eclipse.persistence.platform.database.DB2Platform;
import org.eclipse.persistence.platform.database.DatabasePlatform;
import org.eclipse.persistence.platform.database.DerbyPlatform;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.platform.database.HSQLPlatform;
import org.eclipse.persistence.platform.database.MySQLPlatform;
import org.eclipse.persistence.platform.database.OraclePlatform;
import org.eclipse.persistence.platform.database.PostgreSQLPlatform;
import org.eclipse.persistence.platform.database.SQLServerPlatform;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.Assert;
import org.junit.Test;

/**
 * A remote session sends its login, with the database platform, as a serialized object
 * ({@code RemoteSessionController.getLogin()}), so a client and server of different versions
 * can only connect while the platform classes keep their {@code serialVersionUID}. Issue 2776
 * added methods to these classes, which changes the computed value, so they declare the value
 * they had before.
 * <p>
 * The {@code serialized/*.ser} resources are the {@link Transporter} that {@code getLogin()}
 * returns for a {@code new DatabaseLogin(platform)}, written by master at commit 9dbe97deaa,
 * before issue 2776. If a class in them changes its serialized form on purpose, write them again
 * with that version of the code.
 */
public class PlatformSerializationTest {

    private static final List<Class<? extends DatabasePlatform>> PLATFORMS = List.of(
            DatabasePlatform.class, DB2Platform.class, DerbyPlatform.class, H2Platform.class,
            HSQLPlatform.class, MySQLPlatform.class, OraclePlatform.class, PostgreSQLPlatform.class, SQLServerPlatform.class);

    /** The serialVersionUID of each class in master at commit 9dbe97deaa. */
    private static final Map<Class<?>, Long> SERIAL_VERSION_UIDS = new LinkedHashMap<>();
    static {
        SERIAL_VERSION_UIDS.put(org.eclipse.persistence.internal.databaseaccess.DatasourcePlatform.class, 3877027320107475455L);
        SERIAL_VERSION_UIDS.put(org.eclipse.persistence.internal.databaseaccess.DatabasePlatform.class, -222386250118217116L);
        SERIAL_VERSION_UIDS.put(DatabasePlatform.class, 5863019958471433477L);
        SERIAL_VERSION_UIDS.put(DB2Platform.class, -4227325558365429520L);
        SERIAL_VERSION_UIDS.put(DerbyPlatform.class, 6168204648645906704L);
        SERIAL_VERSION_UIDS.put(H2Platform.class, -2935483687958482934L);
        SERIAL_VERSION_UIDS.put(HSQLPlatform.class, -7934385187614387939L);
        SERIAL_VERSION_UIDS.put(MySQLPlatform.class, -155739356739806936L);
        SERIAL_VERSION_UIDS.put(OraclePlatform.class, 2997347762026012048L);
        SERIAL_VERSION_UIDS.put(PostgreSQLPlatform.class, 8702990126597142635L);
        SERIAL_VERSION_UIDS.put(SQLServerPlatform.class, 1655853383803211347L);
    }

    @Test
    public void testSerialVersionUIDs() {
        SERIAL_VERSION_UIDS.forEach((type, expected) -> Assert.assertEquals(type.getName(),
                expected.longValue(), ObjectStreamClass.lookup(type).getSerialVersionUID()));
    }

    /** A login written by master is read by this version. */
    @Test
    public void testReadLoginWrittenByMaster() throws Exception {
        for (Class<? extends DatabasePlatform> platform : PLATFORMS) {
            String resource = "serialized/" + platform.getSimpleName() + ".ser";
            try (InputStream in = PlatformSerializationTest.class.getResourceAsStream(resource)) {
                Assert.assertNotNull(resource, in);
                assertLogin(platform, read(in.readAllBytes()));
            }
        }
    }

    /** A login written by this version is read by this version. */
    @Test
    public void testRoundTrip() throws Exception {
        for (Class<? extends DatabasePlatform> platform : PLATFORMS) {
            Transporter transporter = new Transporter();
            transporter.setObject(new DatabaseLogin(platform.getConstructor().newInstance()));
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
                out.writeObject(transporter);
            }
            assertLogin(platform, read(bytes.toByteArray()));
        }
    }

    private static Object read(byte[] bytes) throws Exception {
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
            return in.readObject();
        }
    }

    private static void assertLogin(Class<? extends DatabasePlatform> platform, Object read) {
        Assert.assertTrue(platform.getName(), read instanceof Transporter);
        Object login = ((Transporter) read).getObject();
        Assert.assertTrue(platform.getName(), login instanceof DatabaseLogin);
        Assert.assertEquals(platform, ((DatabaseLogin) login).getDatasourcePlatform().getClass());
    }
}
