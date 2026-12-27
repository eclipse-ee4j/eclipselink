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

package org.eclipse.persistence.internal.oxm;

import org.eclipse.persistence.eis.EISDescriptor;
import org.eclipse.persistence.eis.EISLogin;
import org.eclipse.persistence.eis.mappings.EISDirectMapping;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.sessions.Project;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;

/**
 * Copies of an EIS child object in XML format, whose parent has another copy policy than the child.
 */
public class XMLObjectBuilderInheritedCopyTest {

    public static class Parent implements Cloneable {
        String id;
        String base;

        @Override
        public Object clone() {
            try {
                return super.clone();
            } catch (CloneNotSupportedException e) {
                throw new AssertionError(e);
            }
        }
    }

    public static class Child extends Parent {
        String text;
    }

    @Test
    public void childWithDefaultCopyPolicy() {
        EISDescriptor parent = parent();
        parent.useCloneCopyPolicy();
        assertCopiesAreComplete(parent, child());
    }

    @Test
    public void childWithInstantiationCopyPolicy() {
        EISDescriptor parent = parent();
        parent.useCloneCopyPolicy();
        EISDescriptor child = child();
        child.useInstantiationCopyPolicy();
        assertCopiesAreComplete(parent, child);
    }

    @Test
    public void childWithCloneCopyPolicy() {
        EISDescriptor child = child();
        child.useCloneCopyPolicy();
        assertCopiesAreComplete(parent(), child);
    }

    private static void assertCopiesAreComplete(EISDescriptor parent, EISDescriptor child) {
        Project project = new Project(new EISLogin());
        project.addDescriptor(parent);
        project.addDescriptor(child);
        DatabaseSessionImpl session = (DatabaseSessionImpl) project.createDatabaseSession();
        session.dontLogMessages();
        session.initializeDescriptors();
        assertInstanceOf(XMLObjectBuilder.class, child.getObjectBuilder());

        Child original = new Child();
        original.id = "1";
        original.base = "base";
        original.text = "text";

        UnitOfWorkImpl unitOfWork = session.acquireUnitOfWork();
        Child workingCopy = (Child) unitOfWork.registerExistingObject(original);
        assertNotSame(original, workingCopy);
        assertComplete(workingCopy);
        assertComplete((Child) unitOfWork.getBackupClone(workingCopy));
        assertComplete((Child) session.copy(original));
    }

    private static void assertComplete(Child copy) {
        assertEquals("1", copy.id);
        assertEquals("base", copy.base);
        assertEquals("text", copy.text);
    }

    private static EISDescriptor parent() {
        EISDescriptor descriptor = descriptor(Parent.class);
        descriptor.setPrimaryKeyFieldName("@id");
        addMapping(descriptor, "id", "@id");
        addMapping(descriptor, "base", "base/text()");
        descriptor.getInheritancePolicy().setClassIndicatorFieldName("@kind");
        descriptor.getInheritancePolicy().addClassIndicator(Parent.class, "P");
        descriptor.getInheritancePolicy().addClassIndicator(Child.class, "C");
        return descriptor;
    }

    private static EISDescriptor child() {
        EISDescriptor descriptor = descriptor(Child.class);
        addMapping(descriptor, "text", "text/text()");
        descriptor.getInheritancePolicy().setParentClass(Parent.class);
        return descriptor;
    }

    private static EISDescriptor descriptor(Class<?> javaClass) {
        EISDescriptor descriptor = new EISDescriptor();
        descriptor.setJavaClass(javaClass);
        descriptor.setDataTypeName("item");
        return descriptor;
    }

    private static void addMapping(EISDescriptor descriptor, String attribute, String xpath) {
        EISDirectMapping mapping = new EISDirectMapping();
        mapping.setAttributeName(attribute);
        mapping.setXPath(xpath);
        descriptor.addMapping(mapping);
    }
}
