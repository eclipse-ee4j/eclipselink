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
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Callable;

import org.eclipse.persistence.internal.xr.XRDynamicClassLoader;
import org.eclipse.persistence.internal.xr.XRServiceAdapter;
import org.eclipse.persistence.internal.xr.XRServiceFactory;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * A service with ORM metadata needs a bytecode library. Without one it has to fail, and must not be built without
 * its entities.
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

    @Test
    public void loadsMetadataWithAsm() throws Exception {
        assertEquals(1, loadMetadata(true));
    }

    @Test
    public void failsWithoutAsm() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> loadMetadata(false));
        assertTrue(e.getMessage(), e.getMessage().contains("No bytecode library is available"));
    }

    private static Object loadMetadata(boolean withAsm) throws Exception {
        Class<?> loader = new IsolatedClassLoader(withAsm).loadClass(MetadataLoader.class.getName());
        return ((Callable<?>) loader.getConstructor().newInstance()).call();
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
            if (!name.startsWith("org.eclipse.persistence.") && !name.startsWith(MetadataLoader.class.getName())) {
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
