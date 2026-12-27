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
//     12/14/2026: Doug Clarke
//       - #3162, #3147: Read a to-many fetch join apart from a hierarchical or paginated query (developed with AI assistance)
package org.eclipse.persistence.jpa.test.query.model;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.Customizer;
import org.eclipse.persistence.annotations.JoinFetch;
import org.eclipse.persistence.annotations.JoinFetchType;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.mappings.DirectCollectionMapping;

/** Orders element collections by columns whose names need delimiters. */
@Entity
@Table(name = "JOIN_FETCH_QUOTED")
@Customizer(JoinFetchQuoted.OrderingCustomizer.class)
public class JoinFetchQuoted {

    @Id
    private long id;

    @ElementCollection
    @CollectionTable(name = "JOIN_FETCH_QUOTED_FETCHED", joinColumns = @JoinColumn(name = "QUOTED_ID"))
    @Column(name = "\"partValue\"")
    @OrderBy("DESC")
    @JoinFetch(JoinFetchType.OUTER)
    private List<String> fetched = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "JOIN_FETCH_QUOTED_PART", joinColumns = @JoinColumn(name = "QUOTED_ID"))
    @Column(name = "\"partValue\"")
    @OrderBy("DESC")
    private List<String> parts = new ArrayList<>();

    /** The names of the table and the column are delimited, and the column is a reserved word. */
    @ElementCollection
    @CollectionTable(name = "\"joinFetchQuotedOrder\"", joinColumns = @JoinColumn(name = "QUOTED_ID"))
    @Column(name = "\"order\"")
    @OrderBy("DESC")
    private List<String> orders = new ArrayList<>();

    /** Ordered by a function of the column, see {@link OrderingCustomizer}. */
    @ElementCollection
    @CollectionTable(name = "JOIN_FETCH_QUOTED_CUSTOM", joinColumns = @JoinColumn(name = "QUOTED_ID"))
    @Column(name = "\"customValue\"")
    private List<String> customs = new ArrayList<>();

    /** Ordered by a function of the column, whose name has the name of its table. */
    @ElementCollection
    @CollectionTable(name = "JOIN_FETCH_QUOTED_QUALIFIED", joinColumns = @JoinColumn(name = "QUOTED_ID"))
    @Column(name = "\"qualifiedValue\"")
    private List<String> qualified = new ArrayList<>();

    public JoinFetchQuoted() {
    }

    public JoinFetchQuoted(long id) {
        this.id = id;
    }

    public long getId() {
        return id;
    }

    public List<String> getFetched() {
        return fetched;
    }

    public List<String> getParts() {
        return parts;
    }

    public List<String> getOrders() {
        return orders;
    }

    public List<String> getCustoms() {
        return customs;
    }

    public List<String> getQualified() {
        return qualified;
    }

    public static class OrderingCustomizer implements DescriptorCustomizer {

        @Override
        public void customize(ClassDescriptor descriptor) {
            ((DirectCollectionMapping)descriptor.getMappingForAttributeName("customs"))
                    .addOrdering(new ExpressionBuilder().getField("customValue").toUpperCase().descending());
            ((DirectCollectionMapping)descriptor.getMappingForAttributeName("qualified"))
                    .addOrdering(new ExpressionBuilder().getField("JOIN_FETCH_QUOTED_QUALIFIED.qualifiedValue").toUpperCase().descending());
        }
    }
}
