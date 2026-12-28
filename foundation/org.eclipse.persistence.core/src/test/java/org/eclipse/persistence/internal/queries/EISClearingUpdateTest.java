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

package org.eclipse.persistence.internal.queries;

import jakarta.resource.cci.Connection;
import jakarta.resource.cci.ConnectionFactory;
import jakarta.resource.cci.Interaction;
import jakarta.resource.cci.Record;
import org.eclipse.persistence.descriptors.VersionLockingPolicy;
import org.eclipse.persistence.eis.EISAccessor;
import org.eclipse.persistence.eis.EISConnectionSpec;
import org.eclipse.persistence.eis.EISDescriptor;
import org.eclipse.persistence.eis.EISLogin;
import org.eclipse.persistence.eis.EISPlatform;
import org.eclipse.persistence.eis.interactions.EISInteraction;
import org.eclipse.persistence.eis.interactions.MappedInteraction;
import org.eclipse.persistence.eis.interactions.XMLInteraction;
import org.eclipse.persistence.eis.mappings.EISCompositeCollectionMapping;
import org.eclipse.persistence.eis.mappings.EISCompositeDirectCollectionMapping;
import org.eclipse.persistence.eis.mappings.EISCompositeObjectMapping;
import org.eclipse.persistence.eis.mappings.EISDirectMapping;
import org.eclipse.persistence.eis.mappings.EISOneToManyMapping;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.oxm.record.XMLRecord;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An update of an EIS object is written if it only sets values to null or only empties collections.
 */
public class EISClearingUpdateTest {

    public static class Owner {
        String id;
        long version;
        String name;
        Part part;
        List<Part> parts = new ArrayList<>();
        List<String> tags = new ArrayList<>();
        List<Owner> others = new ArrayList<>();
        List<Owner> inverse = new ArrayList<>();
    }

    public static class Part {
        String text;
        Part nested;
    }

    public static class Parent {
        String id;
    }

    public static class Child extends Parent {
        String name;
    }

    public static class InlineOwner {
        String id;
        Inline inline;
    }

    /** Its values are in the element of its owner. */
    public static class Inline {
        String text;
    }

    /** The rows of the update calls. */
    private final List<AbstractRecord> updates = new ArrayList<>();

    @Test
    public void directValue() {
        assertUpdateWithout("name", owner -> owner.name = null);
    }

    @Test
    public void embeddedObject() {
        assertUpdateWithout("part", owner -> owner.part = null);
    }

    @Test
    public void valueOfEmbeddedObject() {
        assertUpdateWithout("text", owner -> {
            owner.part.text = null;
            owner.part.nested.text = null;
            owner.parts.get(0).text = null;
        });
    }

    @Test
    public void nestedEmbeddedObject() {
        assertUpdateWithout("nested", owner -> owner.part.nested = null);
    }

    @Test
    public void collection() {
        assertUpdateWithout("parts", owner -> owner.parts.clear());
    }

    @Test
    public void collectionSetToNull() {
        assertUpdateWithout("parts", owner -> owner.parts = null);
    }

    @Test
    public void directCollection() {
        assertUpdateWithout("tags", owner -> owner.tags.clear());
    }

    @Test
    public void foreignKeyCollection() {
        assertUpdateWithout("others", owner -> owner.others.clear());
    }

    @Test
    public void clearedAndChangedValue() {
        assertUpdateWithout("part", owner -> {
            owner.part = null;
            owner.name = "changed";
        });
        assertEquals("changed", updates.get(0).get("name/text()"));
    }

    @Test
    public void valueOfSelfMappedObject() {
        InlineOwner owner = new InlineOwner();
        owner.id = "1";
        owner.inline = new Inline();
        owner.inline.text = "text";
        update(login(true, inlineOwner(), inline()), owner, clone -> clone.inline.text = null);

        assertUpdateWithout("text");
    }

    @Test
    public void valueOfChildClass() {
        Child child = new Child();
        child.id = "1";
        child.name = "name";
        update(login(true, parent(), child()), child, clone -> clone.name = null);

        assertEquals("C", assertUpdateWithout("name").get("@type"));
    }

    @Test
    public void noChange() {
        update(true, owner -> owner.name = "name");

        assertTrue(updates.isEmpty());
    }

    @Test
    public void inverseCollection() {
        // The foreign key is in the target objects, so the owner has nothing to write
        update(true, owner -> owner.inverse.clear());

        assertTrue(updates.isEmpty());
    }

    @Test
    public void mappedFormat() {
        Owner updated = update(false, owner -> owner.name = null);

        assertEquals(1, updates.size());
        assertEquals(2, updated.version);
    }

    private void assertUpdateWithout(String element, Consumer<Owner> change) {
        Owner updated = update(true, change);

        assertEquals("2", assertUpdateWithout(element).get("@version"));
        assertEquals(2, updated.version);
    }

    private XMLRecord assertUpdateWithout(String element) {
        assertEquals(1, updates.size());
        XMLRecord row = (XMLRecord) updates.get(0);
        assertEquals(0, row.getDocument().getElementsByTagName(element).getLength());
        // The other values are in the row too, because it replaces the stored data
        assertEquals("1", row.get("@id"));
        return row;
    }

    /**
     * Inserts an owner and changes it in a second unit of work.
     */
    private Owner update(boolean isXml, Consumer<Owner> change) {
        DatabaseSession session = login(isXml, owner(isXml), part(isXml));
        Owner other = new Owner();
        other.id = "2";
        Owner owner = new Owner();
        owner.id = "1";
        owner.name = "name";
        owner.part = part();
        owner.part.nested = part();
        owner.parts.add(part());
        owner.tags.add("tag");
        owner.others.add(other);
        owner.inverse.add(other);
        update(session, owner, change);
        return owner;
    }

    private <T> void update(DatabaseSession session, T object, Consumer<T> change) {
        UnitOfWork unitOfWork = session.acquireUnitOfWork();
        unitOfWork.registerObject(object);
        unitOfWork.commit();
        assertTrue(updates.isEmpty());

        unitOfWork = session.acquireUnitOfWork();
        @SuppressWarnings("unchecked")
        T clone = (T) unitOfWork.registerObject(object);
        change.accept(clone);
        unitOfWork.commit();
    }

    private static Part part() {
        Part part = new Part();
        part.text = "text";
        return part;
    }

    private DatabaseSession login(boolean isXml, EISDescriptor... descriptors) {
        EISPlatform platform = new EISPlatform() {
            @Override
            public Record createInputRecord(EISInteraction interaction, EISAccessor accessor) {
                if (interaction.getQuery().isUpdateObjectQuery()) {
                    updates.add(interaction.getInputRow());
                }
                return null;
            }
        };
        platform.setIsDOMRecordSupported(isXml);
        platform.setSupportsLocalTransactions(false);
        EISConnectionSpec connectionSpec = new EISConnectionSpec();
        Interaction interaction = stub(Interaction.class, null);
        connectionSpec.setConnectionFactory(stub(ConnectionFactory.class, stub(Connection.class, interaction)));
        EISLogin login = new EISLogin(platform);
        login.setConnectionSpec(connectionSpec);

        Project project = new Project(login);
        for (EISDescriptor descriptor : descriptors) {
            project.addDescriptor(descriptor);
        }
        DatabaseSession session = project.createDatabaseSession();
        session.dontLogMessages();
        session.login();
        return session;
    }

    /**
     * Returns an object whose methods return the result if its type fits, otherwise null.
     */
    private static <T> T stub(Class<T> type, Object result) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, arguments) -> method.getReturnType().isInstance(result) ? result : null));
    }

    private static EISDescriptor owner(boolean isXml) {
        EISDescriptor descriptor = descriptor(Owner.class, isXml);
        descriptor.setPrimaryKeyFieldName(isXml ? "@id" : "id");
        addDirectMapping(descriptor, "id", isXml ? "@id" : "id");
        addDirectMapping(descriptor, "version", isXml ? "@version" : "version");
        VersionLockingPolicy lockingPolicy = new VersionLockingPolicy(descriptor.buildField(isXml ? "@version" : "version"));
        lockingPolicy.storeInObject();
        descriptor.setOptimisticLockingPolicy(lockingPolicy);
        addDirectMapping(descriptor, "name", isXml ? "name/text()" : "name");
        addCompositeMapping(descriptor, "part", "part", Part.class);

        EISCompositeCollectionMapping parts = new EISCompositeCollectionMapping();
        parts.setAttributeName("parts");
        parts.setField(descriptor.buildField(isXml ? "parts/item" : "parts"));
        parts.setReferenceClass(Part.class);
        parts.useCollectionClass(ArrayList.class);
        descriptor.addMapping(parts);

        EISCompositeDirectCollectionMapping tags = new EISCompositeDirectCollectionMapping();
        tags.setAttributeName("tags");
        tags.setField(descriptor.buildField(isXml ? "tags/item/text()" : "tags"));
        descriptor.addMapping(tags);

        EISOneToManyMapping others = addOneToManyMapping(descriptor, "others", isXml);
        others.addForeignKeyFieldName(isXml ? "others/@id" : "others", isXml ? "@id" : "id");
        addOneToManyMapping(descriptor, "inverse", isXml);

        addCalls(descriptor, isXml);
        return descriptor;
    }

    private static EISDescriptor part(boolean isXml) {
        EISDescriptor descriptor = descriptor(Part.class, isXml);
        descriptor.descriptorIsAggregate();
        addDirectMapping(descriptor, "text", isXml ? "text/text()" : "text");
        addCompositeMapping(descriptor, "nested", "nested", Part.class);
        return descriptor;
    }

    private static EISDescriptor parent() {
        EISDescriptor descriptor = descriptor(Parent.class, true);
        descriptor.setPrimaryKeyFieldName("@id");
        descriptor.getInheritancePolicy().setClassIndicatorFieldName("@type");
        descriptor.getInheritancePolicy().addClassIndicator(Parent.class, "P");
        descriptor.getInheritancePolicy().addClassIndicator(Child.class, "C");
        addDirectMapping(descriptor, "id", "@id");
        addCalls(descriptor, true);
        return descriptor;
    }

    private static EISDescriptor child() {
        EISDescriptor descriptor = descriptor(Child.class, true);
        descriptor.getInheritancePolicy().setParentClass(Parent.class);
        addDirectMapping(descriptor, "name", "name/text()");
        addCalls(descriptor, true);
        return descriptor;
    }

    private static EISDescriptor inlineOwner() {
        EISDescriptor descriptor = descriptor(InlineOwner.class, true);
        descriptor.setPrimaryKeyFieldName("@id");
        addDirectMapping(descriptor, "id", "@id");
        addCompositeMapping(descriptor, "inline", ".", Inline.class);
        addCalls(descriptor, true);
        return descriptor;
    }

    private static EISDescriptor inline() {
        EISDescriptor descriptor = descriptor(Inline.class, true);
        descriptor.descriptorIsAggregate();
        addDirectMapping(descriptor, "text", "text/text()");
        return descriptor;
    }

    private static void addCalls(EISDescriptor descriptor, boolean isXml) {
        descriptor.getQueryManager().setInsertCall(isXml ? new XMLInteraction() : new MappedInteraction());
        descriptor.getQueryManager().setUpdateCall(isXml ? new XMLInteraction() : new MappedInteraction());
        descriptor.getQueryManager().setReadObjectCall(isXml ? new XMLInteraction() : new MappedInteraction());
    }

    private static EISDescriptor descriptor(Class<?> javaClass, boolean isXml) {
        EISDescriptor descriptor = new EISDescriptor();
        descriptor.setJavaClass(javaClass);
        descriptor.setDataTypeName(javaClass.getSimpleName());
        if (!isXml) {
            descriptor.useMappedRecordFormat();
        }
        return descriptor;
    }

    private static EISOneToManyMapping addOneToManyMapping(EISDescriptor descriptor, String attribute, boolean isXml) {
        EISOneToManyMapping mapping = new EISOneToManyMapping();
        mapping.setAttributeName(attribute);
        mapping.setReferenceClass(Owner.class);
        mapping.dontUseIndirection();
        mapping.useCollectionClass(ArrayList.class);
        mapping.setSelectionCall(isXml ? new XMLInteraction() : new MappedInteraction());
        descriptor.addMapping(mapping);
        return mapping;
    }

    private static void addDirectMapping(EISDescriptor descriptor, String attribute, String field) {
        EISDirectMapping mapping = new EISDirectMapping();
        mapping.setAttributeName(attribute);
        mapping.setField(descriptor.buildField(field));
        descriptor.addMapping(mapping);
    }

    private static void addCompositeMapping(EISDescriptor descriptor, String attribute, String field, Class<?> referenceClass) {
        EISCompositeObjectMapping mapping = new EISCompositeObjectMapping();
        mapping.setAttributeName(attribute);
        mapping.setField(descriptor.buildField(field));
        mapping.setReferenceClass(referenceClass);
        descriptor.addMapping(mapping);
    }
}
