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
package org.eclipse.persistence.jpa.test.mapping.model;

import java.util.Set;
import java.util.TreeSet;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.annotations.Customizer;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.mappings.DirectCollectionMapping;

/**
 * Entity C from issue #2967, with a separate collection for deferred inspection.
 */
@Entity
@ChangeTracking(ChangeTrackingType.ATTRIBUTE)
@Customizer(HasChangesUnrelated.LabelsCustomizer.class)
@Table(name = "HC_UNRELATED")
public class HasChangesUnrelated {

    @Id
    private long id;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "HC_LABEL", joinColumns = @JoinColumn(name = "OWNER_ID"))
    @Column(name = "LABEL_VALUE")
    private Set<String> labels = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    /**
     * Constructor used by the persistence provider.
     */
    public HasChangesUnrelated() {
    }

    /**
     * Create an entity without relationships to either A or B.
     */
    public HasChangesUnrelated(long id) {
        this.id = id;
    }

    public Set<String> getLabels() {
        return labels;
    }

    public void setLabels(Set<String> labels) {
        this.labels = labels;
    }

    public static class LabelsCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            DirectCollectionMapping mapping = (DirectCollectionMapping) descriptor.getMappingForAttributeName("labels");
            mapping.dontUseIndirection();
            mapping.useSortedSetClass(TreeSet.class, String.CASE_INSENSITIVE_ORDER);
        }
    }
}
