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
package org.eclipse.persistence.jpa.namedgraphs.model;

import jakarta.persistence.Entity;
import jakarta.persistence.Fetch;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.NamedAttributeNode;
import jakarta.persistence.NamedEntityGraph;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.QueryHint;
import jakarta.persistence.Table;

/** Entities for the members of a composite persistence unit. The relationship crosses the members. */
public final class CompositeGraphModels {

    private CompositeGraphModels() {
    }

    @Entity(name = "CompositeGraphBook")
    @Table(name = "CNG_BOOK")
    @NamedEntityGraph(name = "Book.publisher", attributeNodes = {@NamedAttributeNode("title"), @NamedAttributeNode("publisher")})
    @NamedEntityGraph(name = "Book.distributed")
    @NamedQuery(name = "Book.loadGraph", query = "SELECT b FROM CompositeGraphBook b",
            hints = @QueryHint(name = "jakarta.persistence.loadgraph", value = "Book.publisher"))
    @NamedQuery(name = "Book.fetchGraph", query = "SELECT b FROM CompositeGraphBook b",
            hints = @QueryHint(name = "jakarta.persistence.fetchgraph", value = "Book.publisher"))
    public static class Book {
        @Id
        private int id;
        private String title;
        private String summary;
        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "PUBLISHER_ID")
        @Fetch(graph = "Book.distributed", subgraph = "Book.distributed")
        @Fetch(graph = "Book.publisher", subgraph = "Publisher.name")
        private Publisher publisher;

        public String getTitle() {
            return title;
        }

        public String getSummary() {
            return summary;
        }

        public Publisher getPublisher() {
            return publisher;
        }
    }

    @Entity(name = "CompositeGraphNovel")
    @NamedEntityGraph(name = "Novel.genre", attributeNodes = @NamedAttributeNode("genre"))
    public static class Novel extends Book {
        private String genre;

        public String getGenre() {
            return genre;
        }
    }

    @Entity(name = "CompositeGraphPublisher")
    @Table(name = "CNG_PUBLISHER")
    @NamedEntityGraph(name = "Publisher.name", attributeNodes = @NamedAttributeNode("name"))
    @NamedEntityGraph(name = "Book.distributed")
    public static class Publisher {
        @Id
        private int id;
        @Fetch(graph = "Book.distributed")
        private String name;
        private String city;

        public String getName() {
            return name;
        }

        public String getCity() {
            return city;
        }
    }

    /** Has no graphs. */
    @Entity(name = "CompositeGraphShop")
    @Table(name = "CNG_SHOP")
    public static class Shop {
        @Id
        private int id;
    }
}
