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
package org.eclipse.persistence.jpa.listeners.model;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.PostCreate;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PrePersist;

/** Entities and listeners that are declared in the XML files of the test. */
public final class ListenerModels {

    /** The callbacks called, in order. */
    public static final List<String> CALLS = new CopyOnWriteArrayList<>();

    private ListenerModels() {
    }

    @Entity(name = "ListenerBook")
    public static class Book {
        @Id
        public int id;
    }

    @Entity(name = "ListenerMagazine")
    public static class Magazine {
        @Id
        public int id;
    }

    @Entity(name = "ListenerNovel")
    public static class Novel extends Book {
    }

    /** Has no EntityListener annotation, persistence.xml declares it. */
    public static class DeclaredListener {
        @PrePersist
        void book(Book book) {
            CALLS.add("declared-book");
        }

        @PrePersist
        void any(Object entity) {
            CALLS.add("declared-any");
        }

        @PostCreate
        void created(EntityManagerFactory factory) {
            CALLS.add("declared-created");
        }
    }

    /** Overloads of one name. */
    public static class OverloadedListener {
        void onPersist(Book book) {
            CALLS.add("overloaded-book");
        }

        void onPersist(Magazine magazine) {
            CALLS.add("overloaded-magazine");
        }

        void onPersist(Book book, String text) {
            throw new AssertionError("not a callback method");
        }

        void onPersist() {
            throw new AssertionError("not a callback method");
        }
    }

    /** Overloads for an entity and its subclass. */
    public static class HierarchyListener {
        void onPersist(Book book) {
            CALLS.add("hierarchy-book");
        }

        void onPersist(Novel novel) {
            CALLS.add("hierarchy-novel");
        }

        @PostPersist
        void persisted(Book book) {
            CALLS.add("hierarchy-post-book");
        }

        @PostPersist
        void persisted(Novel novel) {
            CALLS.add("hierarchy-post-novel");
        }
    }

    /** No entity can be passed to the first method. */
    public static class MismatchListener {
        void text(String text) {
            throw new AssertionError("not a callback method");
        }

        void magazine(Magazine magazine) {
            CALLS.add("mismatch-magazine");
        }
    }

    public static class BaseListener {
        void base(Book book) {
            CALLS.add("base");
        }
    }

    public static class DerivedListener extends BaseListener {
        void derived(Book book) {
            CALLS.add("derived");
        }
    }

    public abstract static class GenericListener<T> {
        void onPersist(T entity) {
            throw new AssertionError("overridden method");
        }

        void onPersist(Object entity, int number) {
            throw new AssertionError("not a callback method");
        }
    }

    /** The compiler adds the bridge method onPersist(Object). */
    public static class BridgeListener extends GenericListener<Book> {
        @Override
        void onPersist(Book book) {
            CALLS.add("bridge-book");
        }
    }

    /** Several methods for one event. */
    public static class SeveralListener {
        void first(Book book) {
            CALLS.add("several-first");
        }

        void second(Object entity) {
            CALLS.add("several-second");
        }

        void sameTypeAsFirst(Book book) {
            CALLS.add("several-same");
        }

        void factoryCreated(EntityManagerFactory factory) {
            CALLS.add("several-factory");
        }

        void managerCreated(EntityManager manager) {
            CALLS.add("several-manager");
        }
    }

    /** Callbacks declared by annotations and XML together. */
    public static class CombinedListener {
        void xml(Book book) {
            CALLS.add("combined-xml");
        }

        @PrePersist
        void annotatedSameType(Book book) {
            CALLS.add("combined-same");
        }

        @PrePersist
        void annotatedOtherType(Object entity) {
            CALLS.add("combined-other");
        }

        @PostPersist
        void annotatedOtherEvent(Book book) {
            CALLS.add("combined-post");
        }

        void xmlCreated(EntityManager manager) {
            CALLS.add("combined-manager");
        }

        @PostCreate
        void created(EntityManager manager) {
            CALLS.add("combined-manager-annotated");
        }

        @PostCreate
        void created(EntityAgent agent) {
            CALLS.add("combined-agent");
        }
    }
}
