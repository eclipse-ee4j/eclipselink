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
package org.eclipse.persistence.jpa.test.query.model;

import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.annotations.JoinFetch;
import org.eclipse.persistence.annotations.JoinFetchType;
import org.eclipse.persistence.descriptors.changetracking.ChangeTracker;

@Entity
@Table(name = "ORDER_BY_LABEL_OWNER")
@ChangeTracking(ChangeTrackingType.ATTRIBUTE)
public class OrderByLabelOwner implements ChangeTracker {
    private transient PropertyChangeListener listener;

    @Id
    public long id;

    @ElementCollection
    @JoinFetch(JoinFetchType.OUTER)
    @CollectionTable(name = "ORDER_BY_OWNER_LABEL", joinColumns = @JoinColumn(name = "OWNER_ID"))
    @Column(name = "LABEL_TEXT")
    public Set<String> labels = new HashSet<>();

    @ElementCollection
    @JoinFetch(JoinFetchType.OUTER)
    @CollectionTable(name = "ORDER_BY_BINARY_LABEL", joinColumns = @JoinColumn(name = "OWNER_ID"))
    @Column(name = "LABEL_BYTES", length = 4)
    public Set<byte[]> binaryLabels = new HashSet<>();

    @ElementCollection
    @JoinFetch(JoinFetchType.OUTER)
    @CollectionTable(name = "ORDER_BY_LIST_LABEL", joinColumns = @JoinColumn(name = "OWNER_ID"))
    @OrderColumn(name = "LABEL_POS")
    @Column(name = "LABEL_TEXT")
    public List<String> orderedLabels = new ArrayList<>();

    @OneToMany
    @JoinFetch(JoinFetchType.OUTER)
    @JoinColumn(name = "LABEL_PARENT_ID")
    @OrderBy("name DESC")
    public List<OrderByChild> children = new ArrayList<>();

    @ManyToOne
    @JoinColumn(name = "PARENT_ID")
    public OrderByFetchedParent parent;

    @Override
    public PropertyChangeListener _persistence_getPropertyChangeListener() {
        return listener;
    }

    @Override
    public void _persistence_setPropertyChangeListener(PropertyChangeListener listener) {
        this.listener = listener;
    }
}
