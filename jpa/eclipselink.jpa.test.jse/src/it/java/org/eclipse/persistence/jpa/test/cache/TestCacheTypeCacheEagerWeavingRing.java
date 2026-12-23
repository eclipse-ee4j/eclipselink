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
//     12/23/2026-6.0 Doug Clarke
//       - initial API and implementation (issue 3166), developed with assistance from Claude Code (Anthropic), per
//         the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.test.cache;

import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.test.cache.model.LruEagerRingNode;
import org.eclipse.persistence.jpa.test.cache.model.RingNode;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.mappings.ForeignReferenceMapping;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * The ring checks with the eager reference woven with a value holder ({@code eclipselink.weaving.eager}): each
 * node's reference is read after its build is complete, so no build lock protects the nodes read before
 * (issue 3166 review, reported by Robert Patrick). A graph longer than the cache is not checked here: with a
 * woven eager reference it overflows the stack on master too.
 */
@RunWith(EmfRunner.class)
public class TestCacheTypeCacheEagerWeavingRing extends CacheTypeCacheRingChecks {
    @Emf(createTables = DDLGen.DROP_CREATE, classes = { LruEagerRingNode.class },
            properties = { @Property(name = "eclipselink.weaving", value = "static"),
                @Property(name = "eclipselink.weaving.eager", value = "true") })
    private EntityManagerFactory emf;

    @Override
    protected EntityManagerFactory emf() {
        return emf;
    }

    @Override
    protected Class<? extends RingNode> nodeClass() {
        return LruEagerRingNode.class;
    }

    @Override
    protected String table() {
        return "LRU_EAGER_RING_NODE";
    }

    // Guards the checks above: without weaving they would read the reference during the build.
    @Test
    public void referenceIsWovenWithAValueHolder() {
        ForeignReferenceMapping mapping = (ForeignReferenceMapping) ((AbstractSession) JpaHelper.getServerSession(emf))
                .getDescriptor(LruEagerRingNode.class).getMappingForAttributeName("next");
        Assert.assertTrue("the eager reference uses a value holder", mapping.usesIndirection());
    }
}
