/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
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
//     02/21/2022 - AlphaBeth
//       - 1439: Original reproducer, https://github.com/eclipse-ee4j/eclipselink/issues/1439
//     12/02/2026 - Jonathan S. Fisher
//       - 1439: Entity that failed attribute conversion is left in the shared cache
package org.eclipse.persistence.jpa.converter;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;
import javax.persistence.PersistenceException;

import org.eclipse.persistence.jpa.converter.converters.FailingConverter;
import org.eclipse.persistence.jpa.converter.model.failing.ConvertEntityFailing;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(EmfRunner.class)
public class TestFailingConverter {
    @Emf(name = "failing-converter", createTables = DDLGen.DROP_CREATE,
         classes = { ConvertEntityFailing.class, FailingConverter.class })
    private EntityManagerFactory emf;

    @Test
    public void testFailedConversionIsNotCached() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.persist(new ConvertEntityFailing(1, "some value", "failing value"));
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
        emf.getCache().evict(ConvertEntityFailing.class, 1L);

        assertFindFails();
        assertFindFails();
    }

    private void assertFindFails() {
        EntityManager em = emf.createEntityManager();
        try {
            em.find(ConvertEntityFailing.class, 1L);
            Assert.fail("No PersistenceException was thrown.");
        } catch (PersistenceException pe) {
            Assert.assertTrue("Expected FailingConverter.ConversionFailure as the cause of " + pe,
                    pe.getCause() instanceof FailingConverter.ConversionFailure);
        } finally {
            em.close();
        }
    }
}
