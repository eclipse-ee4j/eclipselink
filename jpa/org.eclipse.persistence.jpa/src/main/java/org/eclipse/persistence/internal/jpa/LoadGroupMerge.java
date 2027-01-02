/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.internal.jpa;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.eclipse.persistence.core.queries.CoreAttributeGroup;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.queries.AttributeItem;
import org.eclipse.persistence.internal.queries.ContainerPolicy;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.queries.AttributeGroup;
import org.eclipse.persistence.queries.LoadGroup;

/** Makes one load group that loads the attributes of two, also where both have nested groups for the same attribute. */
final class LoadGroupMerge {
    private final AbstractSession session;
    /** The groups can contain themselves, so each pair of items is merged only once. */
    private final Map<AttributeItem, Map<AttributeItem, AttributeItem>> mergedItems = new IdentityHashMap<>();

    private LoadGroupMerge(AbstractSession session) {
        this.session = session;
    }

    /** The result can contain nested groups of the given ones, so pass copies of groups that are used elsewhere. */
    static LoadGroup merge(LoadGroup first, LoadGroup second, ClassDescriptor descriptor, AbstractSession session) {
        AttributeItem root = new AttributeItem(null, "");
        new LoadGroupMerge(session).mergeGroups(List.of(first), List.of(second), descriptor, root::addSubGroup);
        return (LoadGroup) root.getGroup();
    }

    /** Merges the groups for the class of the descriptor and for its subclasses, a superclass comes first. */
    private void mergeGroups(Collection<AttributeGroup> first, Collection<AttributeGroup> second,
            ClassDescriptor descriptor, Consumer<AttributeGroup> target) {
        Class<?> root = descriptor.getJavaClass();
        Map<Class<?>, AttributeGroup> firstByType = byType(first);
        Map<Class<?>, AttributeGroup> secondByType = byType(second);
        Set<Class<?>> subclasses = new HashSet<>(firstByType.keySet());
        subclasses.addAll(secondByType.keySet());
        subclasses.removeIf(type -> type == root || !root.isAssignableFrom(type) || session.getDescriptor(type) == null);

        List<Class<?>> types = new ArrayList<>(subclasses);
        types.sort(Comparator.comparingInt(LoadGroupMerge::depth));
        types.add(0, root);
        Map<Object, CoreAttributeGroup> subclassGroups = new HashMap<>();
        for (Class<?> type : types) {
            LoadGroup group = mergeGroup(find(firstByType, type), find(secondByType, type), type,
                    type == root ? descriptor : session.getDescriptor(type));
            group.setAllSubclasses(subclassGroups);
            if (type != root) {
                subclassGroups.put(type, group);
            }
            target.accept(group);
        }
    }

    private LoadGroup mergeGroup(AttributeGroup first, AttributeGroup second, Class<?> type, ClassDescriptor descriptor) {
        LoadGroup result = new AttributeGroup("", type, true).toLoadGroup();
        for (AttributeGroup group : new AttributeGroup[] {first, second}) {
            if (group == null) {
                continue;
            }
            if (group instanceof LoadGroup loadGroup && loadGroup.getIsConcurrent() != null) {
                result.setIsConcurrent(loadGroup.getIsConcurrent());
            }
            group.getAllItems().forEach((name, item) -> result.getItems().merge(name, item,
                    (one, other) -> mergeItem(one, other, descriptor)));
        }
        return result;
    }

    private AttributeItem mergeItem(AttributeItem first, AttributeItem second, ClassDescriptor owner) {
        if (!hasGroups(second)) {
            return first;
        }
        if (!hasGroups(first)) {
            return second;
        }
        Map<AttributeItem, AttributeItem> known = mergedItems.computeIfAbsent(first, item -> new IdentityHashMap<>());
        AttributeItem result = known.get(second);
        if (result == null) {
            result = new AttributeItem(null, first.getAttributeName());
            known.put(second, result);
            DatabaseMapping mapping = owner.getObjectBuilder().getMappingForAttributeName(first.getAttributeName());
            ClassDescriptor reference = mapping == null ? null : mapping.getReferenceDescriptor();
            if (reference != null) {
                mergeGroups(groups(first.getGroups()), groups(second.getGroups()), reference, result::addSubGroup);
            }
            ContainerPolicy policy = mapping == null || !mapping.isCollectionMapping() ? null : mapping.getContainerPolicy();
            ClassDescriptor key = policy == null ? null : policy.getDescriptorForMapKey();
            if (key != null) {
                mergeGroups(groups(first.getKeyGroups()), groups(second.getKeyGroups()), key, result::addKeyGroup);
            }
        }
        return result;
    }

    private static boolean hasGroups(AttributeItem item) {
        return !groups(item.getGroups()).isEmpty() || !groups(item.getKeyGroups()).isEmpty();
    }

    private static Collection<AttributeGroup> groups(Map<Object, AttributeGroup> groups) {
        return groups == null ? List.of() : groups.values();
    }

    /** A group without a type is for all objects, like one for their superclass. */
    private static Map<Class<?>, AttributeGroup> byType(Collection<AttributeGroup> groups) {
        Map<Class<?>, AttributeGroup> result = new HashMap<>();
        for (AttributeGroup group : groups) {
            result.put(group.getType() == null ? Object.class : group.getType(), group);
            group.getSubClassGroups().values().forEach(subclass ->
                    result.putIfAbsent(subclass.getType(), (AttributeGroup) subclass));
        }
        return result;
    }

    /** The group for the class itself, or the one for its closest superclass. */
    private static AttributeGroup find(Map<Class<?>, AttributeGroup> groups, Class<?> type) {
        AttributeGroup result = null;
        for (Class<?> current = type; current != null && result == null; current = current.getSuperclass()) {
            result = groups.get(current);
        }
        return result;
    }

    private static int depth(Class<?> type) {
        int depth = 0;
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            depth++;
        }
        return depth;
    }
}
