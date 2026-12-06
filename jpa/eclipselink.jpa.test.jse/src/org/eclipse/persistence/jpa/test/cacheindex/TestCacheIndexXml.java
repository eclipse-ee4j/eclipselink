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

package org.eclipse.persistence.jpa.test.cacheindex;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.persistence.EntityManagerFactory;

import org.eclipse.persistence.descriptors.CacheIndex;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.jpa.test.cacheindex.model.CacheIndexXmlEntity;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Cache indexes declared in an ORM XML mapping file, at the entity level and on a basic mapping, must deploy without a
 * NullPointerException in CacheIndexMetadata.getField().
 */
@RunWith(EmfRunner.class)
public class TestCacheIndexXml {

    @Emf(name = "cache-index-xml", createTables = DDLGen.DROP_CREATE, classes = { CacheIndexXmlEntity.class },
            mappingFiles = { "META-INF/cacheindex-orm.xml" })
    private EntityManagerFactory emf;

    @Test
    public void xmlCacheIndexesAreDeployed() {
        ClassDescriptor descriptor = emf.unwrap(EntityManagerFactoryImpl.class).getServerSession()
                .getDescriptor(CacheIndexXmlEntity.class);
        Map<List<DatabaseField>, CacheIndex> cacheIndexes = descriptor.getCachePolicy().getCacheIndexes();

        Set<String> indexedColumns = new HashSet<>();
        for (List<DatabaseField> fields : cacheIndexes.keySet()) {
            Assert.assertEquals(1, fields.size());
            indexedColumns.add(fields.get(0).getName());
        }

        Assert.assertEquals(2, cacheIndexes.size());
        Assert.assertTrue("entity level <cache-index> is missing", indexedColumns.contains("CODE"));
        Assert.assertTrue("basic mapping <cache-index> is missing", indexedColumns.contains("NAME"));
    }
}
