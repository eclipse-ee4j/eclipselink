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
//     12/18/2026: Doug Clarke
//       - #3184: attribute override of a delimited column is ignored in an element collection
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.jpa.test.mapping;

import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.mapping.model.OverrideDelimitedEmbeddable;
import org.eclipse.persistence.jpa.test.mapping.model.OverrideDelimitedEntity;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(EmfRunner.class)
public class TestDelimitedAttributeOverride {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = { OverrideDelimitedEntity.class, OverrideDelimitedEmbeddable.class })
    private EntityManagerFactory emf;

    /** The name of the overridden column is delimited and has lower case letters, so it is not compared by its upper case name. */
    @Test
    public void testOverrideDelimitedColumnInElementCollection() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.persist(new OverrideDelimitedEntity(1, List.of(new OverrideDelimitedEmbeddable(42))));
            em.flush();

            // The override names the column, so it has to exist and hold the value.
            List<?> values = em.createNativeQuery("SELECT PART_OVERRIDE FROM CT_OVERRIDE_DELIMITED").getResultList();
            Assert.assertEquals(1, values.size());
            Assert.assertEquals(42, ((Number) values.get(0)).intValue());

            em.clear();
            OverrideDelimitedEntity entity = em.createQuery("SELECT e FROM OverrideDelimitedEntity e JOIN e.parts p WHERE p.value = 42",
                    OverrideDelimitedEntity.class).getSingleResult();
            Assert.assertEquals(42, entity.getParts().get(0).getValue());
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }
}
