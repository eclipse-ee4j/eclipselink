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
//     12/27/2026 - Andreas Lemmer
//       - 2885: mappings serialized by released versions must still be readable
package org.eclipse.persistence.testing.tests.junit.mapping;

import org.eclipse.persistence.mappings.CollectionMapping;
import org.eclipse.persistence.mappings.ForeignReferenceMapping;
import org.eclipse.persistence.mappings.ManyToManyMapping;
import org.eclipse.persistence.mappings.OneToManyMapping;
import org.eclipse.persistence.mappings.OneToOneMapping;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public class MappingSerializationTest {

    /**
     * The identifiers of the released 5.0.2, a different one makes reading a serialized mapping
     * fail with an InvalidClassException.
     */
    @Test
    public void baseClassesKeepReleasedSerialVersionUID() {
        assertEquals(2423010528289718180L, ObjectStreamClass.lookup(ForeignReferenceMapping.class).getSerialVersionUID());
        assertEquals(914250990483655709L, ObjectStreamClass.lookup(CollectionMapping.class).getSerialVersionUID());
    }

    @Test
    public void mappingsAreSerializable() throws Exception {
        for (ForeignReferenceMapping mapping : List.of(new OneToManyMapping(), new ManyToManyMapping(), new OneToOneMapping())) {
            mapping.setAttributeName("attribute");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
                output.writeObject(mapping);
            }
            try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                ForeignReferenceMapping restored = (ForeignReferenceMapping)input.readObject();
                assertSame(mapping.getClass(), restored.getClass());
                assertEquals("attribute", restored.getAttributeName());
            }
        }
    }
}
