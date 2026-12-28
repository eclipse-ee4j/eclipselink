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
package dbws.testing.xrservicefactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Properties;
import java.util.concurrent.Callable;

import org.eclipse.persistence.internal.xr.XRDynamicClassLoader;
import org.eclipse.persistence.internal.xr.XRServiceAdapter;
import org.eclipse.persistence.internal.xr.XRServiceFactory;
import org.eclipse.persistence.internal.xr.XRServiceModel;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static dbws.testing.DBWSTestHelper.DATABASE_DRIVER_KEY;
import static dbws.testing.DBWSTestHelper.DATABASE_PASSWORD_KEY;
import static dbws.testing.DBWSTestHelper.DATABASE_PLATFORM_KEY;
import static dbws.testing.DBWSTestHelper.DATABASE_URL_KEY;
import static dbws.testing.DBWSTestHelper.DATABASE_USERNAME_KEY;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * A service with ORM metadata needs a bytecode library. Without one it has to fail, and must not be built without
 * its entities. A legacy project uses the same file name, and works without a bytecode library if its classes exist.
 */
public class XRServiceFactoryWithoutAsmTestSuite {

    private static final String ORM = """
            <orm:entity-mappings xmlns:orm="http://www.eclipse.org/eclipselink/xsds/persistence/orm" version="3.0">
              <orm:entity class="test.Emp" access="VIRTUAL">
                <orm:table name="EMP"/>
                <orm:attributes>
                  <orm:id name="id" attribute-type="java.lang.Integer"><orm:column name="ID"/></orm:id>
                </orm:attributes>
              </orm:entity>
            </orm:entity-mappings>
            """;

    private static final String LEGACY_OR = """
            <?xml version="1.0" encoding="UTF-8"?>
            <object-persistence version="1.1.2" xmlns="http://www.eclipse.org/eclipselink/xsds/persistence"
                xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
              <name>legacy-dbws-or</name>
              <class-mapping-descriptors>
                <class-mapping-descriptor xsi:type="relational-class-mapping-descriptor">
                  <class>%s</class>
                  <alias>emp</alias>
                  <primary-key><field table="XR_LEGACY_EMP" name="ID" xsi:type="column"/></primary-key>
                  <attribute-mappings>
                    <attribute-mapping xsi:type="direct-mapping">
                      <attribute-name>id</attribute-name>
                      <field table="XR_LEGACY_EMP" name="ID" xsi:type="column"/>
                    </attribute-mapping>
                    <attribute-mapping xsi:type="direct-mapping">
                      <attribute-name>name</attribute-name>
                      <field table="XR_LEGACY_EMP" name="NAME" xsi:type="column"/>
                    </attribute-mapping>
                  </attribute-mappings>
                  <descriptor-type>independent</descriptor-type>
                  <instantiation/>
                  <copying xsi:type="instantiation-copy-policy"/>
                  <tables><table name="XR_LEGACY_EMP"/></tables>
                </class-mapping-descriptor>
              </class-mapping-descriptors>
            </object-persistence>
            """.formatted(Emp.class.getName());

    private static final String SESSIONS = """
            <?xml version="1.0" encoding="UTF-8"?>
            <sessions version="3.0" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
              <session xsi:type="server-session">
                <name>legacy-dbws-or-session</name>
                <primary-project xsi:type="xml">META-INF/eclipselink-dbws-or.xml</primary-project>
                <login xsi:type="database-login">
                  <platform-class>%s</platform-class>
                  <user-name>%s</user-name>
                  <driver-class>%s</driver-class>
                  <connection-url>%s</connection-url>
                </login>
              </session>
              <session xsi:type="database-session">
                <name>legacy-dbws-ox-session</name>
              </session>
            </sessions>
            """;

    private static final String SCHEMA = """
            <xsd:schema xmlns:xsd="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:legacy" xmlns="urn:legacy"/>
            """;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void loadsMetadataWithAsm() throws Exception {
        assertEquals(1, loadMetadata(true));
    }

    @Test
    public void failsWithoutAsm() {
        NoClassDefFoundError e = assertThrows(NoClassDefFoundError.class, () -> loadMetadata(false));
        assertTrue(e.getMessage(), e.getMessage().contains("No bytecode library is available"));
    }

    @Test
    public void readsWithLegacyProjectWithAsm() throws Exception {
        assertEquals("Mike", readWithLegacyProject(true));
    }

    @Test
    public void readsWithLegacyProjectWithoutAsm() throws Exception {
        assertEquals("Mike", readWithLegacyProject(false));
    }

    /** The missing class would be generated. */
    @Test
    public void failsWithLegacyProjectWithoutClassAndAsm() throws Exception {
        ClassLoader loader = createLegacyLoader(LEGACY_OR.replace(Emp.class.getName(), "test.Missing"), false);
        NoClassDefFoundError e = assertThrows(NoClassDefFoundError.class, () -> callLegacyReader(loader));
        assertTrue(e.getMessage(), e.getMessage().contains("No bytecode library is available"));
    }

    private static Object loadMetadata(boolean withAsm) throws Exception {
        return call(MetadataLoader.class, new IsolatedClassLoader(withAsm));
    }

    private ClassLoader createLegacyLoader(String project, boolean withAsm) throws Exception {
        Path metaInf = folder.newFolder("META-INF").toPath();
        Files.writeString(metaInf.resolve("eclipselink-dbws-or.xml"), project);
        Files.writeString(metaInf.resolve("eclipselink-dbws-sessions.xml"), SESSIONS.formatted(
                System.getProperty(DATABASE_PLATFORM_KEY), System.getProperty(DATABASE_USERNAME_KEY),
                System.getProperty(DATABASE_DRIVER_KEY), System.getProperty(DATABASE_URL_KEY)));
        return new URLClassLoader(new URL[] {folder.getRoot().toURI().toURL()}, new IsolatedClassLoader(withAsm));
    }

    private static Object callLegacyReader(ClassLoader loader) throws Exception {
        ClassLoader contextLoader = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(loader);
        try {
            return call(LegacyReader.class, loader);
        } finally {
            Thread.currentThread().setContextClassLoader(contextLoader);
        }
    }

    private Object readWithLegacyProject(boolean withAsm) throws Exception {
        ClassLoader loader = createLegacyLoader(LEGACY_OR, withAsm);
        Properties login = new Properties();
        login.setProperty("user", System.getProperty(DATABASE_USERNAME_KEY));
        login.setProperty("password", System.getProperty(DATABASE_PASSWORD_KEY));
        Class.forName(System.getProperty(DATABASE_DRIVER_KEY));
        try (Connection connection = DriverManager.getConnection(System.getProperty(DATABASE_URL_KEY), login);
                Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE XR_LEGACY_EMP (ID INTEGER NOT NULL PRIMARY KEY, NAME VARCHAR(40))");
            try {
                statement.executeUpdate("INSERT INTO XR_LEGACY_EMP (ID, NAME) VALUES (1, 'Mike')");
                return callLegacyReader(loader);
            } finally {
                statement.executeUpdate("DROP TABLE XR_LEGACY_EMP");
            }
        }
    }

    private static Object call(Class<?> type, ClassLoader loader) throws Exception {
        return ((Callable<?>) loader.loadClass(type.getName()).getConstructor().newInstance()).call();
    }

    /** Builds the whole service, and returns the name of the only employee. */
    public static class LegacyReader implements Callable<String> {

        @Override
        public String call() {
            XRServiceFactory factory = new XRServiceFactory() {
                @Override
                public void customizeSession(Session orSession, Session oxSession) {
                    ((DatabaseLogin) orSession.getDatasourceLogin()).setPassword(System.getProperty(DATABASE_PASSWORD_KEY));
                }
            };
            factory.parentClassLoader = Thread.currentThread().getContextClassLoader();
            factory.xrSchemaStream = new ByteArrayInputStream(SCHEMA.getBytes(StandardCharsets.UTF_8));
            XRServiceModel model = new XRServiceModel() {};
            model.setName("legacy");
            XRServiceAdapter service = factory.buildService(model);
            DatabaseSession session = (DatabaseSession) service.getORSession();
            try {
                Emp emp = (Emp) ((ServerSession) session).acquireClientSession().readObject(Emp.class);
                return emp.name;
            } finally {
                session.logout();
            }
        }
    }

    public static class Emp {
        public Integer id;
        public String name;
    }

    /** Returns the number of entities, -1 if the factory takes the service for one without ORM metadata. */
    public static class MetadataLoader extends XRServiceFactory implements Callable<Integer> {

        @Override
        public Integer call() {
            xrService = new XRServiceAdapter();
            xrService.setName("test");
            XRDynamicClassLoader metadata = new XRDynamicClassLoader(getClass().getClassLoader()) {
                @Override
                public InputStream getResourceAsStream(String name) {
                    return name.endsWith("eclipselink-dbws-or.xml")
                            ? new ByteArrayInputStream(ORM.getBytes(StandardCharsets.UTF_8))
                            : super.getResourceAsStream(name);
                }
            };
            Project project = loadORMetadata(metadata, new ServerSession(new Project(new DatabaseLogin())));
            return project == null ? -1 : project.getDescriptors().size();
        }
    }

    /** Loads its own copy of the classes of EclipseLink, and can hide ASM from them. */
    private static final class IsolatedClassLoader extends ClassLoader {

        private final boolean withAsm;

        IsolatedClassLoader(boolean withAsm) {
            super(XRServiceFactoryWithoutAsmTestSuite.class.getClassLoader());
            this.withAsm = withAsm;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!withAsm && (name.startsWith("org.objectweb.asm.") || name.startsWith("org.eclipse.persistence.classfile."))) {
                throw new ClassNotFoundException(name);
            }
            if (!name.startsWith("org.eclipse.persistence.") && !name.startsWith(XRServiceFactoryWithoutAsmTestSuite.class.getName())) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                return loaded != null ? loaded : define(name);
            }
        }

        private Class<?> define(String name) throws ClassNotFoundException {
            try (InputStream stream = getResourceAsStream(name.replace('.', '/') + ".class")) {
                if (stream == null) {
                    throw new ClassNotFoundException(name);
                }
                byte[] bytes = stream.readAllBytes();
                return defineClass(name, bytes, 0, bytes.length);
            } catch (IOException e) {
                throw new ClassNotFoundException(name, e);
            }
        }
    }
}
