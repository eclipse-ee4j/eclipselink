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
package org.eclipse.persistence.jpa.graphfetchoptions;

import java.util.List;
import java.util.stream.Stream;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.Table;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.Version;

import org.eclipse.persistence.annotations.FetchAttribute;
import org.eclipse.persistence.annotations.FetchGroup;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

/** Queries on child entities without own named fetch groups find the groups of their parent entities. */
@RunWith(EmfRunner.class)
public class TestInheritedNamedFetchGroup {

    @Emf(name = "inherited-named-fetch-group", createTables = DDLGen.DROP_CREATE,
            classes = {FetchGroupAnimal.class, FetchGroupDog.class, FetchGroupPuppy.class, FetchGroupCat.class},
            properties = {@Property(name = "jakarta.persistence.validation.mode", value = "NONE"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory emf;

    @Before
    public void seed() {
        emf.runInTransaction(manager -> {
            if (manager.find(FetchGroupAnimal.class, 1) == null) {
                manager.persist(new FetchGroupDog(1));
                manager.persist(new FetchGroupPuppy(2));
            }
        });
    }

    @Test
    public void groupOfParent() {
        assertLoaded(FetchGroupDog.class, 1, "FetchGroupAnimal.name", "name");
    }

    /** The entity in between has no named groups either. */
    @Test
    public void groupOfGrandparent() {
        assertLoaded(FetchGroupPuppy.class, 2, "FetchGroupAnimal.name", "name");
    }

    /** An unknown name is ignored, as in a query on an entity with named groups. */
    @Test
    public void unknownGroup() {
        assertLoaded(FetchGroupAnimal.class, 1, "unknown", "name", "note", "breed");
        assertLoaded(FetchGroupDog.class, 1, "unknown", "name", "note", "breed");
    }

    /** The version of a child is added to the group of the query, not to the group of the parent. */
    @Test
    public void groupOfParentIsNotChanged() {
        try (EntityManager manager = emf.createEntityManager()) {
            manager.createQuery("select c from FetchGroupCat c", FetchGroupCat.class)
                    .setHint(QueryHints.FETCH_GROUP_NAME, "FetchGroupAnimal.name")
                    .getResultList();
        }
        assertLoaded(FetchGroupAnimal.class, 1, "FetchGroupAnimal.name", "name");
        assertLoaded(FetchGroupDog.class, 1, "FetchGroupAnimal.name", "name");
    }

    /** A hint after the first run changes the group of the query, not the group of the parent. */
    @Test
    public void attributeHintKeepsGroupOfParent() {
        try (EntityManager manager = emf.createEntityManager()) {
            TypedQuery<FetchGroupDog> query = manager.createQuery("select d from FetchGroupDog d", FetchGroupDog.class)
                    .setHint(QueryHints.FETCH_GROUP_NAME, "FetchGroupAnimal.name");
            query.getResultList();
            query.setHint(QueryHints.FETCH_GROUP_ATTRIBUTE, "breed");
        }
        assertLoaded(FetchGroupAnimal.class, 1, "FetchGroupAnimal.name", "name");
        assertLoaded(FetchGroupPuppy.class, 2, "FetchGroupAnimal.name", "name");
    }

    private void assertLoaded(Class<? extends FetchGroupAnimal> type, int id, String fetchGroup, String... attributes) {
        try (EntityManager manager = emf.createEntityManager()) {
            FetchGroupDog dog = (FetchGroupDog) manager
                    .createQuery("select a from " + type.getSimpleName() + " a where a.id = :id", type)
                    .setParameter("id", id)
                    .setHint(QueryHints.FETCH_GROUP_NAME, fetchGroup)
                    .getSingleResult();
            assertEquals(List.of(attributes), Stream.of("name", "note", "breed")
                    .filter(each -> emf.getPersistenceUnitUtil().isLoaded(dog, each)).toList());
            // The getters read the attributes which are not in the group.
            assertEquals(List.of("name", "note", "breed"), List.of(dog.getName(), dog.getNote(), dog.getBreed()));
        }
    }

    @Entity(name = "FetchGroupAnimal")
    @Table(name = "FETCH_GROUP_ANIMAL")
    @Inheritance(strategy = InheritanceType.JOINED)
    @FetchGroup(name = "FetchGroupAnimal.name", attributes = @FetchAttribute(name = "name"))
    public static class FetchGroupAnimal {
        @Id
        private int id;
        private String name = "name";
        private String note = "note";

        protected FetchGroupAnimal() {
        }

        FetchGroupAnimal(int id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public String getNote() {
            return note;
        }
    }

    @Entity(name = "FetchGroupDog")
    @Table(name = "FETCH_GROUP_DOG")
    public static class FetchGroupDog extends FetchGroupAnimal {
        private String breed = "breed";

        protected FetchGroupDog() {
        }

        FetchGroupDog(int id) {
            super(id);
        }

        public String getBreed() {
            return breed;
        }
    }

    @Entity(name = "FetchGroupPuppy")
    @Table(name = "FETCH_GROUP_PUPPY")
    public static class FetchGroupPuppy extends FetchGroupDog {
        private int weeks = 8;

        protected FetchGroupPuppy() {
        }

        FetchGroupPuppy(int id) {
            super(id);
        }

        public int getWeeks() {
            return weeks;
        }
    }

    @Entity(name = "FetchGroupCat")
    @Table(name = "FETCH_GROUP_CAT")
    public static class FetchGroupCat extends FetchGroupAnimal {
        @Version
        private int version;

        protected FetchGroupCat() {
        }

        FetchGroupCat(int id) {
            super(id);
        }
    }
}
