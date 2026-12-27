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
package org.eclipse.persistence.jpa.test.basic;

import java.io.StringWriter;
import java.net.URL;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.SchemaManagementAction;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryDelegate;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Root URL of a persistence unit created from {@link PersistenceConfiguration} in a native image. The image is
 * only simulated by the system property which GraalVM sets in it.
 */
public class TestNativeImageRootUrl {

    private static final String IMAGE_CODE = "org.graalvm.nativeimage.imagecode";

    private String imageCode;

    @Before
    public void saveImageCode() {
        imageCode = System.getProperty(IMAGE_CODE);
    }

    @After
    public void restoreImageCode() {
        if (imageCode == null) {
            System.clearProperty(IMAGE_CODE);
        } else {
            System.setProperty(IMAGE_CODE, imageCode);
        }
    }

    /** The code source is the executable in an image, so the unit must neither open it nor search beside it. */
    @Test
    public void testRootInImage() {
        System.setProperty(IMAGE_CODE, "runtime");
        try (EntityManagerFactory factory = configuration("native-image-root").createEntityManagerFactory()) {
            assertEquals("resource:/", rootUrl(factory).toString());
            assertEquals("ROOTURLITEM", tableName(factory));
            try (EntityManager em = factory.createEntityManager()) {
                em.getTransaction().begin();
                ImageItem item = new ImageItem();
                item.id = 1;
                em.persist(item);
                em.getTransaction().commit();
                em.clear();
                assertNotNull(em.find(ImageItem.class, 1L));
            }
        }
    }

    /** The default mapping file is a resource of the image. */
    @Test
    public void testDefaultMappingFileInImage() {
        System.setProperty(IMAGE_CODE, "runtime");
        try (EntityManagerFactory factory = configuration("native-image-orm-xml", ormXmlLoader())
                .createEntityManagerFactory()) {
            assertEquals("IMAGE_ITEM_FROM_ORM_XML", tableName(factory));
        }
    }

    @Test
    public void testExportSchemaInImage() {
        System.setProperty(IMAGE_CODE, "runtime");
        StringWriter script = new StringWriter();
        configuration("native-image-export", ormXmlLoader())
                .schemaManagementScriptsAction(SchemaManagementAction.CREATE)
                .property(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET, script)
                .exportSchema();
        assertTrue(script.toString(), script.toString().contains("IMAGE_ITEM_FROM_ORM_XML"));
    }

    /** While an image is built, the classes still come from the class path. */
    @Test
    public void testRootWhileImageIsBuilt() {
        System.setProperty(IMAGE_CODE, "buildtime");
        try (EntityManagerFactory factory = configuration("native-image-build").createEntityManagerFactory()) {
            assertEquals(TestNativeImageRootUrl.class.getProtectionDomain().getCodeSource().getLocation().toString(),
                    rootUrl(factory).toString());
        }
    }

    private static PersistenceConfiguration configuration(String name) {
        return new PersistenceConfiguration(name)
                .provider(PersistenceProvider.class.getName())
                .managedClass(ImageItem.class)
                .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.JDBC_URL, "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1")
                .property(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, "create");
    }

    private static PersistenceConfiguration configuration(String name, ClassLoader loader) {
        return configuration(name).property(PersistenceUnitProperties.CLASSLOADER, loader);
    }

    /** Provides a META-INF/orm.xml which only these tests see. */
    private static ClassLoader ormXmlLoader() {
        return new ClassLoader(TestNativeImageRootUrl.class.getClassLoader()) {
            @Override
            public URL getResource(String name) {
                return super.getResource("META-INF/orm.xml".equals(name) ? "META-INF/native-image-root/orm.xml" : name);
            }
        };
    }

    private static URL rootUrl(EntityManagerFactory factory) {
        return factory.unwrap(EntityManagerFactoryDelegate.class).getSetupImpl()
                .getPersistenceUnitInfo().getPersistenceUnitRootUrl();
    }

    private static String tableName(EntityManagerFactory factory) {
        return factory.unwrap(JpaEntityManagerFactory.class).getServerSession()
                .getDescriptor(ImageItem.class).getTableName();
    }

    @Entity(name = "RootUrlItem")
    public static class ImageItem {
        @Id
        private long id;
    }
}
