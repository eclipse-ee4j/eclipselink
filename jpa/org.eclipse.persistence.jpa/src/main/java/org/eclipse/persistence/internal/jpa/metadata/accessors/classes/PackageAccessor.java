/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2025 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.internal.jpa.metadata.accessors.classes;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.persistence.internal.jpa.metadata.MetadataDescriptor;
import org.eclipse.persistence.internal.jpa.metadata.MetadataProject;
import org.eclipse.persistence.internal.jpa.metadata.accessors.MetadataAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataAnnotation;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.jpa.metadata.sequencing.SequenceGeneratorMetadata;
import org.eclipse.persistence.internal.jpa.metadata.sequencing.TableGeneratorMetadata;

import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_SEQUENCE_GENERATOR;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_SEQUENCE_GENERATORS;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_TABLE_GENERATOR;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_TABLE_GENERATORS;

/**
 * An package-info accessor.
 */
public class PackageAccessor extends MetadataAccessor {
    private boolean m_isPreProcessed = false;
    private boolean m_isProcessed = false;

    private final List<SequenceGeneratorMetadata> m_sequenceGenerators = new ArrayList<>();
    private final List<TableGeneratorMetadata> m_tableGenerators = new ArrayList<>();

    /**
     * INTERNAL:
     */
    public PackageAccessor(MetadataAnnotation annotation, MetadataClass cls, MetadataProject project) {
        super(annotation, cls, new MetadataDescriptor(cls), project);
    }

    public String getName() {
        return getAccessibleObjectName();
    }

    /**
     * INTERNAL:
     * Return true if this accessor has been pre-processed.
     */
    public boolean isPreProcessed() {
        return m_isPreProcessed;
    }

    /**
     * INTERNAL:
     * The pre-process method is called during regular deployment and metadata
     * processing and will pre-process the items of interest on an package-info.
     */
    public void preProcess() {
        for (MetadataAnnotation generator : getAnnotations(JPA_SEQUENCE_GENERATOR, JPA_SEQUENCE_GENERATORS)) {
            m_sequenceGenerators.add(new SequenceGeneratorMetadata(generator, this));
        }

        for (MetadataAnnotation generator : getAnnotations(JPA_TABLE_GENERATOR, JPA_TABLE_GENERATORS)) {
            m_tableGenerators.add(new TableGeneratorMetadata(generator, this));
        }
        m_isPreProcessed = true;
    }

    /**
     * Return the annotations of a repeatable type, declared directly or in their container.
     */
    private List<MetadataAnnotation> getAnnotations(String annotation, String container) {
        List<MetadataAnnotation> annotations = new ArrayList<>();
        if (isAnnotationPresent(annotation)) {
            annotations.add(getAnnotation(annotation));
        }
        if (isAnnotationPresent(container)) {
            for (Object item : getAnnotation(container).getAttributeArray("value")) {
                annotations.add((MetadataAnnotation) item);
            }
        }
        return annotations;
    }

    /**
     * Whether the annotation at this index comes from the container. A directly
     * declared one can stand next to a container, and is the first one.
     */
    private boolean isRepeated(String annotation, int index) {
        return index > 0 || !isAnnotationPresent(annotation);
    }

    protected MetadataAnnotation getAnnotation(String annotation) {
        return this.getAccessibleObject().getAnnotation(annotation);
    }

    public boolean isAnnotationPresent(String annotation) {
        return this.getAccessibleObject().isAnnotationPresent(annotation);
    }

    @Override
    public boolean isProcessed() {
        return m_isProcessed;
    }

    @Override
    public void process() {
        // A generator with a name belongs to the persistence unit, one without
        // a name describes the default generators of this package.
        for (int i = 0; i < m_tableGenerators.size(); i++) {
            getProject().addPackageTableGenerator(m_tableGenerators.get(i), getJavaClass().getPackageName(), isRepeated(JPA_TABLE_GENERATOR, i));
        }

        for (int i = 0; i < m_sequenceGenerators.size(); i++) {
            getProject().addPackageSequenceGenerator(m_sequenceGenerators.get(i), getJavaClass().getPackageName(), isRepeated(JPA_SEQUENCE_GENERATOR, i));
        }

        m_isProcessed = true;
    }

    @Override
    public boolean equals(Object objectToCompare) {
        if (objectToCompare instanceof PackageAccessor accessor) {
            return valuesMatch(getName(), accessor.getName());
        }
        return false;
    }
}
