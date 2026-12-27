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
package org.eclipse.persistence.jpa.embeddable;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.AssociationOverride;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

@RunWith(EmfRunner.class)
public class TestEmbeddableCollectionUnion {

    private static final String CUSTOMER = "SELECT c.info FROM UnionCustomer c WHERE c.id = 1";
    private static final String SUPPLIER = "SELECT s.info FROM UnionSupplier s WHERE s.id = 1";

    @Entity(name = "UnionContact")
    @Table(name = "PROJ_UNION_CONTACT")
    public static class Contact {
        @Id
        @Column(name = "CONTACT_KEY")
        int id;
    }

    @Embeddable
    public static class ContactInfo {
        String displayName;
        @ManyToMany(fetch = FetchType.LAZY, cascade = CascadeType.PERSIST)
        List<Contact> contacts = new ArrayList<>();
    }

    @Entity(name = "UnionCustomer")
    @Table(name = "PROJ_OWNER_A")
    public static class Customer {
        @Id
        int id;
        @Embedded
        @AssociationOverride(name = "contacts", joinTable = @JoinTable(name = "PROJ_A_CONTACT",
                joinColumns = @JoinColumn(name = "CUSTOMER_ID", referencedColumnName = "ID"),
                inverseJoinColumns = @JoinColumn(name = "CONTACT_ID", referencedColumnName = "CONTACT_KEY")))
        ContactInfo info;
    }

    @Entity(name = "UnionSupplier")
    @Table(name = "PROJ_OWNER_B")
    public static class Supplier {
        @Id
        @Column(name = "SUPPLIER_KEY")
        int id;
        @Embedded
        @AssociationOverride(name = "contacts", joinTable = @JoinTable(name = "PROJ_B_CONTACT",
                joinColumns = @JoinColumn(name = "SUPPLIER_ID", referencedColumnName = "SUPPLIER_KEY"),
                inverseJoinColumns = @JoinColumn(name = "CONTACT_ID", referencedColumnName = "CONTACT_KEY")))
        ContactInfo info;
    }

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {Customer.class, Supplier.class, ContactInfo.class, Contact.class})
    private EntityManagerFactory emf;
    private EntityManager em;

    @Before
    public void populate() {
        em = emf.createEntityManager();
        em.getTransaction().begin();
        for (int id = 1; id <= 2; id++) {
            Customer customer = new Customer();
            customer.id = id;
            customer.info = info("Customer" + id, 10 + id);
            em.persist(customer);
        }
        Supplier supplier = new Supplier();
        supplier.id = 1;
        supplier.info = info("Supplier", 21);
        em.persist(supplier);
        em.flush();
        em.clear();
    }

    private static ContactInfo info(String name, int contactId) {
        Contact contact = new Contact();
        contact.id = contactId;
        ContactInfo info = new ContactInfo();
        info.displayName = name;
        info.contacts.add(contact);
        return info;
    }

    @After
    public void rollback() {
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
        em.close();
    }

    private List<Integer> contactIds(String jpql) {
        return em.createQuery(jpql, ContactInfo.class).getSingleResult().contacts.stream().map(c -> c.id).toList();
    }

    @Test
    public void testStandaloneProjectionsUseTheirOwnJoinTable() {
        // Both owners have id 1, but each association uses its own join table.
        assertEquals(List.of(11), contactIds(CUSTOMER));
        assertEquals(List.of(21), contactIds(SUPPLIER));
    }

    private void assertUnionNames(List<String> expected, String left, String right) {
        for (String jpql : List.of(left + " UNION ALL " + right, right + " UNION ALL " + left)) {
            List<ContactInfo> results = em.createQuery(jpql, ContactInfo.class).getResultList();
            assertEquals(jpql, expected, results.stream().map(info -> info.displayName).sorted().toList());
        }
    }

    @Test
    public void testUnionAllProjectsNamesWithoutFetchingContacts() {
        assertUnionNames(List.of("Customer1", "Customer2"), CUSTOMER, "SELECT b.info FROM UnionCustomer b WHERE b.id = 2");
        assertUnionNames(List.of("Customer1", "Supplier"), CUSTOMER, SUPPLIER);
        assertUnionNames(List.of(), "SELECT c.info FROM UnionCustomer c WHERE c.id = 0",
                "SELECT s.info FROM UnionSupplier s WHERE s.id = 0");
    }
}
