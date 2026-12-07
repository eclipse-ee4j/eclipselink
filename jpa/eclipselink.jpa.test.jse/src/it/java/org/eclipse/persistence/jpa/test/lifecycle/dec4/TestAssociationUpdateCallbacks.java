/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

package org.eclipse.persistence.jpa.test.lifecycle.dec4;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PostUpdate;
import jakarta.persistence.PreUpdate;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorEvent;
import org.eclipse.persistence.descriptors.DescriptorEventAdapter;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(EmfRunner.class)
public class TestAssociationUpdateCallbacks {
    @Emf(name = "update-callback-woven", createTables = DDLGen.DROP_CREATE, classes = {UpdateCallbackNode.class, UpdateCallbackNode.Details.class},
            properties = @Property(name = PersistenceUnitProperties.WEAVING, value = "static"))
    private EntityManagerFactory woven;

    @Emf(name = "update-callback-deferred", createTables = DDLGen.DROP_CREATE, classes = {UpdateCallbackNode.class, UpdateCallbackNode.Details.class},
            mappingFiles = "META-INF/update-callback-deferred.xml")
    private EntityManagerFactory deferred;

    @Test
    public void wovenUpdatesRespectAssociationOwnership() {
        verifyUpdateCallbacks(woven, true);
    }

    @Test
    public void deferredUpdatesRespectAssociationOwnership() {
        verifyUpdateCallbacks(deferred, false);
    }

    private void verifyUpdateCallbacks(EntityManagerFactory factory, boolean attributeTracking) {
        ClassDescriptor descriptor = factory.unwrap(JpaEntityManagerFactory.class).getServerSession()
                .getDescriptor(UpdateCallbackNode.class);
        assertEquals(attributeTracking, descriptor.getObjectChangePolicy().isAttributeChangeTrackingPolicy());
        List<Object> nativePre = new ArrayList<>();
        List<Object> nativePost = new ArrayList<>();
        DescriptorEventAdapter nativeListener = new DescriptorEventAdapter() {
            @Override
            public void preUpdateWithChanges(DescriptorEvent event) {
                nativePre.add(event.getObject());
            }

            @Override
            public void postUpdate(DescriptorEvent event) {
                nativePost.add(event.getObject());
            }
        };
        descriptor.getEventManager().addListener(nativeListener);
        List<UpdateCallbackNode> programmaticPre = new ArrayList<>();
        List<UpdateCallbackNode> programmaticPost = new ArrayList<>();
        var pre = factory.addListener(UpdateCallbackNode.class, PreUpdate.class, programmaticPre::add);
        var post = factory.addListener(UpdateCallbackNode.class, PostUpdate.class, programmaticPost::add);
        try (EntityManager em = factory.createEntityManager()) {
            EntityTransaction tx = em.getTransaction();
            tx.begin();
            try {
                em.persist(new UpdateCallbackNode(1));
                em.persist(new UpdateCallbackNode(2));
                em.persist(new UpdateCallbackNode(3));
                em.persist(new UpdateCallbackNode(4));
                tx.commit();
                em.clear();
                tx.begin();
                UpdateCallbackNode owner = em.find(UpdateCallbackNode.class, 1);
                UpdateCallbackNode inverse = em.find(UpdateCallbackNode.class, 2);
                UpdateCallbackNode other = em.find(UpdateCallbackNode.class, 3);

                owner.addTarget(inverse);
                inverse.addSource(owner);
                em.flush();
                assertEquals(List.of("pre", "post"), owner.callbacks);
                assertEquals(List.of(), inverse.callbacks);
                assertEquals(List.of(owner), programmaticPre);
                assertEquals(List.of(owner), programmaticPost);
                assertEquals(1, edgeCount(em));
                assertEquals(2, nativePre.size());
                assertEquals(2, nativePost.size());
                assertTrue(nativePre.contains(inverse));
                assertTrue(nativePost.contains(inverse));

                // The inverse edit alone cannot add an edge. A scalar change on the same entity
                // is independently sufficient for both update callbacks.
                inverse.addSource(other);
                inverse.setLabel("changed");
                em.flush();
                assertEquals(List.of("pre", "post"), inverse.callbacks);
                assertEquals(1, edgeCount(em));

                other.addTag("owned");
                em.flush();
                assertEquals(List.of("pre", "post"), other.callbacks);
                assertEquals(1, ((Number) em.createNativeQuery("SELECT COUNT(*) FROM CB_UPDATE_TAG")
                        .getSingleResult()).intValue());

                owner.callbacks.clear();
                owner.details().addSource(other);
                em.flush();
                assertEquals(List.of(), owner.callbacks);
                owner.details().addSource(inverse);
                owner.details().setValue("changed");
                em.flush();
                assertEquals(List.of("pre", "post"), owner.callbacks);

                tx.commit();
                em.clear();
                tx.begin();
                UpdateCallbackNode locked = em.find(UpdateCallbackNode.class, 4);
                owner = em.find(UpdateCallbackNode.class, 1);
                int version = locked.version;
                locked.addSource(owner);
                em.lock(locked, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
                tx.commit();
                assertTrue(locked.version > version);
                assertEquals(List.of("pre", "post"), locked.callbacks);
            } finally {
                if (tx.isActive()) {
                    tx.rollback();
                }
                tx.begin();
                em.createNativeQuery("DELETE FROM CB_UPDATE_EDGE").executeUpdate();
                em.createNativeQuery("DELETE FROM CB_UPDATE_TAG").executeUpdate();
                em.createNativeQuery("DELETE FROM CB_UPDATE_NODE").executeUpdate();
                tx.commit();
            }
        } finally {
            post.cancel();
            pre.cancel();
            descriptor.getEventManager().removeListener(nativeListener);
        }
    }

    private static int edgeCount(EntityManager em) {
        return ((Number) em.createNativeQuery("SELECT COUNT(*) FROM CB_UPDATE_EDGE").getSingleResult()).intValue();
    }
}
