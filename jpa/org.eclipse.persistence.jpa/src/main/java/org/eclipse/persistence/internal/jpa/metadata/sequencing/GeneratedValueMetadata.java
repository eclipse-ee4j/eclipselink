/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2025 Oracle, IBM and/or its affiliates. All rights reserved.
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
//     Oracle - initial API and implementation from Oracle TopLink
//     05/16/2008-1.0M8 Guy Pelletier
//       - 218084: Implement metadata merging functionality between mapping files
//     04/27/2010-2.1 Guy Pelletier
//       - 309856: MappedSuperclasses from XML are not being initialized properly
//     07/23/2010-2.2 Guy Pelletier
//       - 237902: DDL GEN doesn't qualify SEQUENCE table with persistence unit schema
//     03/24/2011-2.3 Guy Pelletier
//       - 337323: Multi-tenant with shared schema support (part 1)
//     08/17/2022-4.0 Jody Grassel
//       - ECL1625: AUTO for UUID generation does not comply with JPA spec
package org.eclipse.persistence.internal.jpa.metadata.sequencing;

import java.util.Map;

import org.eclipse.persistence.internal.jpa.metadata.MetadataDescriptor;
import org.eclipse.persistence.internal.jpa.metadata.MetadataProject;
import org.eclipse.persistence.internal.jpa.metadata.ORMetadata;
import org.eclipse.persistence.internal.jpa.metadata.accessors.MetadataAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataAnnotation;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataField;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataMethod;
import org.eclipse.persistence.sequencing.DefaultSequence;
import org.eclipse.persistence.sequencing.Sequence;
import org.eclipse.persistence.sequencing.UUIDSequence;
import org.eclipse.persistence.sessions.DatasourceLogin;

import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_GENERATION_AUTO;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_GENERATION_IDENTITY;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_GENERATION_SEQUENCE;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_GENERATION_TABLE;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_GENERATION_UUID;

/**
 * Metadata object to hold generated value information.
 * <p>
 * Key notes:
 * - any metadata mapped from XML to this class must be compared in the
 *   equals method.
 * - when loading from annotations, the constructor accepts the metadata
 *   accessor this metadata was loaded from. Used it to look up any
 *   'companion' annotation needed for processing.
 * - methods should be preserved in alphabetical order.
 *
 * @author Guy Pelletier
 * @since TopLink EJB 3.0 Reference Implementation
 */
public class GeneratedValueMetadata extends ORMetadata {
    private String m_strategy;
    private String m_generator;

    /**
     * INTERNAL:
     * Used for XML loading.
     */
    public GeneratedValueMetadata() {}

    /**
     * INTERNAL:
     * Used annotation loading.
     */
    public GeneratedValueMetadata(MetadataAnnotation generatedValue, MetadataAccessor accessor) {
        super(generatedValue, accessor);

        m_generator = generatedValue.getAttributeString("generator");
        m_strategy = generatedValue.getAttributeString("strategy");
    }

    /**
     * INTERNAL:
     */
    @Override
    public boolean equals(Object objectToCompare) {
        if (objectToCompare instanceof GeneratedValueMetadata generatedValue) {

            if (! valuesMatch(m_generator, generatedValue.getGenerator())) {
                return false;
            }

            return valuesMatch(m_strategy, generatedValue.getStrategy());
        }

        return false;
    }

    @Override
    public int hashCode() {
        int result = super.hashCode();
        result = 31 * result + (m_strategy != null ? m_strategy.hashCode() : 0);
        result = 31 * result + (m_generator != null ? m_generator.hashCode() : 0);
        return result;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public String getGenerator() {
        return m_generator;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public String getStrategy() {
        return m_strategy;
    }

    /**
     * INTERNAL:
     */
    public void process(MetadataDescriptor descriptor, Map<String, Sequence> sequences, Map<String, Sequence> packageDefaults, DatasourceLogin login) {
      // If the generator value is null then it was loaded from XML (and it
        // wasn't specified) so assign it the annotation default of ""
        if (m_generator == null) {
            m_generator = "";
        }

        // The default generator of a package can't create a UUID or replace an
        // identity column. Its name is taken, so these use their own default.
        boolean canUsePackageDefault = !JPA_GENERATION_IDENTITY.equals(m_strategy) && !isUuid();
        String generator = !canUsePackageDefault && packageDefaults.containsKey(m_generator) ? "" : m_generator;
        String defaultName = getDefaultGeneratorName(descriptor);
        Sequence sequence = sequences.get(m_generator);
        boolean isPackageDefault = false;

        if (sequence == null) {
            // Declared generators come first, a package only provides defaults.
            Sequence declared = sequences.get(defaultName);
            Sequence packageDefault = canUsePackageDefault
                    ? packageDefaults.get(generator.isEmpty() && declared == null ? defaultName : generator) : null;
            isPackageDefault = packageDefault != null;
            sequence = isPackageDefault ? packageDefault : declared;
        }

        if (sequence == null) {
            // A null strategy will default to AUTO.
            if (m_strategy == null || m_strategy.equals(JPA_GENERATION_AUTO)) {
                if (isUuid()) {
                    // JPA Spec says to treat AUTO on java.util.UUID types as UUIDGenerator.
                    if (generator.isEmpty()) {
                        sequence = getDefaultUuidSequence(sequences);
                    } else {
                        sequence = (Sequence) getDefaultUuidSequence(sequences).clone();
                        sequence.setName(generator);
                    }
                } else if (sequences.containsKey(MetadataProject.DEFAULT_AUTO_GENERATOR)) {
                    login.setDefaultSequence(sequences.get(MetadataProject.DEFAULT_AUTO_GENERATOR));
                }
            } else if (m_strategy.equals(JPA_GENERATION_TABLE)) {
                if (generator.isEmpty()) {
                    sequence = sequences.get(MetadataProject.DEFAULT_TABLE_GENERATOR);
                } else {
                    sequence = (Sequence) sequences.get(MetadataProject.DEFAULT_TABLE_GENERATOR).clone();
                    sequence.setName(generator);
                }
            } else if (m_strategy.equals(JPA_GENERATION_SEQUENCE)) {
                if (generator.isEmpty()) {
                    sequence = sequences.get(MetadataProject.DEFAULT_SEQUENCE_GENERATOR);
                } else {
                    sequence = (Sequence) sequences.get(MetadataProject.DEFAULT_SEQUENCE_GENERATOR).clone();
                    sequence.setName(generator);
                }
            } else if (m_strategy.equals(JPA_GENERATION_IDENTITY)) {
                if (generator.isEmpty()) {
                    sequence = sequences.get(MetadataProject.DEFAULT_IDENTITY_GENERATOR);
                } else {
                    sequence = (Sequence) sequences.get(MetadataProject.DEFAULT_IDENTITY_GENERATOR).clone();
                    sequence.setName(generator);
                }
            } else if (m_strategy.equals(JPA_GENERATION_UUID)) {
                if (generator.isEmpty()) {
                    sequence = getDefaultUuidSequence(sequences);
                } else {
                    sequence = (Sequence) getDefaultUuidSequence(sequences).clone();
                    sequence.setName(generator);
                }
            }
       }

       if (sequence != null) {
           descriptor.setSequenceNumberName(sequence.getName());
           getProject().useSequence(sequence, isPackageDefault, descriptor.getJavaClass(), login);
       } else {
           // The session creates this sequence when it connects.
           Sequence implicit = generator.isEmpty() ? sequences.get(MetadataProject.DEFAULT_AUTO_GENERATOR) : null;

           if (implicit == null) {
               implicit = new DefaultSequence(generator.isEmpty() ? MetadataProject.DEFAULT_AUTO_GENERATOR : generator);
           }

           descriptor.setSequenceNumberName(implicit.getName());
           getProject().useImplicitSequence(implicit, descriptor.getJavaClass());
       }
    }

    /**
     * A repeated generator of a package can have the name of the default UUID
     * generator. It was ignored before and can't create a UUID.
     */
    private Sequence getDefaultUuidSequence(Map<String, Sequence> sequences) {
        Sequence sequence = sequences.get(MetadataProject.DEFAULT_UUID_GENERATOR);
        return getProject().isRepeatedPackageGenerator(sequence)
                ? new UUIDSequence(MetadataProject.DEFAULT_UUID_GENERATOR) : sequence;
    }

    /** Whether the strategy is UUID, or AUTO for a field of this type. */
    private boolean isUuid() {
        return JPA_GENERATION_UUID.equals(m_strategy)
                || (m_strategy == null || m_strategy.equals(JPA_GENERATION_AUTO))
                        && getAccessibleObject() instanceof MetadataField field && "java.util.UUID".equals(field.getType());
    }

    /**
     * INTERNAL:
     * Add the default generator that the package describes for this generated
     * value, keyed on the generator name, so that every generated value of the
     * persistence unit can refer to it.
     */
    public void addPackageDefault(MetadataDescriptor descriptor, Map<String, Sequence> sequences, Map<String, Sequence> packageDefaults) {
        String name = getDefaultGeneratorName(descriptor);

        if ((m_generator == null || m_generator.isEmpty()) && !sequences.containsKey(name) && !packageDefaults.containsKey(name)) {
            Sequence sequence = null;
            if (JPA_GENERATION_TABLE.equals(m_strategy)) {
                sequence = getProject().getPackageTableSequence(getDeclaringPackage(descriptor), name);
            } else if (JPA_GENERATION_SEQUENCE.equals(m_strategy)) {
                sequence = getProject().getPackageSequence(getDeclaringPackage(descriptor), name);
            }
            if (sequence != null) {
                packageDefaults.put(name, sequence);
            }
        }
    }

    /**
     * Return the name of the root entity. The entities of a hierarchy share
     * their ids, also if each of them has a table of its own.
     */
    private String getDefaultGeneratorName(MetadataDescriptor descriptor) {
        MetadataDescriptor root = descriptor.isInheritanceSubclass() ? descriptor.getInheritanceRootDescriptor() : descriptor;
        return root.getEntityAccessor().getEntityName();
    }

    /**
     * Return the package that declares the generated value. For an inherited
     * id this is the package of the superclass, not the one of the entity.
     */
    private String getDeclaringPackage(MetadataDescriptor descriptor) {
        MetadataClass declaringClass = null;
        if (getAccessibleObject() instanceof MetadataField field) {
            declaringClass = field.getDeclaringClass();
        } else if (getAccessibleObject() instanceof MetadataMethod method) {
            declaringClass = method.getMetadataClass();
        }
        return (declaringClass == null ? descriptor.getJavaClass() : declaringClass).getPackageName();
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setGenerator(String generator) {
        m_generator = generator;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setStrategy(String strategy) {
        m_strategy = strategy;
    }
}
