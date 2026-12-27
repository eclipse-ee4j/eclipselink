/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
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
//     ailitchev - Bug 244124 in 2.1 - Add AttributeGroup for nesting and LoadGroup support
//     12/18/2026: Doug Clarke
//       - #3050: PostLoad runs twice when a load graph marks a lazy relationship as LAZY
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.queries;

import org.eclipse.persistence.core.queries.CoreAttributeGroup;
import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.FetchGroupManager;
import org.eclipse.persistence.internal.localization.ExceptionLocalization;
import org.eclipse.persistence.internal.core.queries.CoreAttributeConverter;
import org.eclipse.persistence.internal.queries.AttributeItem;
import org.eclipse.persistence.internal.queries.EntityFetchGroup;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.ForeignReferenceMapping;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.UnitOfWork;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * A FetchGroup is a performance enhancement that allows a group of attributes
 * of an object to be loaded on demand, which means that the data for an
 * attribute might not loaded from the underlying data source until an explicit
 * access call for the attribute first occurs. It avoids loading all data of the
 * object's attributes, in which the user is interested in only a subset of
 * them. A great deal of caution and careful system use case analysis should be
 * use when using the fetch group feature, as the extra round-trip would well
 * offset the gain from the deferred loading in many cases.
 * <p>
 * FetchGroup usage is only possible when an entity class implements the
 * {@link FetchGroupTracker} interface so that the FetchGroup can be stored in
 * the entity. The entity must also use the provided check methods to ensure the
 * attributes are loaded prior to use. In general this support is enabled
 * through weaving of the entity classes. If an entity class does not implement
 * {@link FetchGroupTracker} no FetchGroup functionality will be supported and
 * attempted use of a FetchGroup in a query will not result in the expected
 * behavior.
 * <p>
 * FetchGroups are defined in 3 ways:
 * <ul>
 * <li>A {@link FetchGroupManager#getDefaultFetchGroup()} is created and stored
 * on the {@link FetchGroupManager} during metadata processing if any of the
 * basic ({@link org.eclipse.persistence.mappings.DirectToFieldMapping
 * DirectToFieldMapping}) are configured to be loaded directly.
 * <li>A named FetchGroup can be defined and added to the
 * {@link FetchGroupManager}. For JPA users this can be accomplished using
 * annotation (@FetchGroup) or in an eclipselink-orm.xml. For JPA and native
 * users named groups can be defined in code and added to the
 * {@link FetchGroupManager#addFetchGroup(FetchGroup)}. Adding named groups in
 * code is typically done in a {@link
 * DescriptorCustomizer}and should be done
 * before the session is initialized at login. To use a named FetchGroup on a
 * query the native {@link ObjectLevelReadQuery#setFetchGroupName(String)} can
 * be used of for JPA users the {@link
 * org.eclipse.persistence.config.QueryHints#FETCH_GROUP_NAME} an be used.
 * <li>A dynamic FetchGroup can be created within the application and used on a
 * query. For native API usage this is done using
 * {@link ObjectLevelReadQuery#setFetchGroup(FetchGroup)} while JPA users
 * generally use the {@link org.eclipse.persistence.config.QueryHints#FETCH_GROUP}.
 * </ul>
 * <p>
 * When a query is executed only one FetchGroup will be used. The order of
 * precedence is:
 * <ol>
 * <li>If a FetchGroup is specified on a query it will be used.
 * <li>If no FetchGroup is specified but a FetchGroup name is specified and the
 * FetchGroupManager has a group by this name it will be used.
 * <li>If neither a FetchGroup nor a FetchGroup name is specified on the query
 * an the FetchGroupManager has a default group then it will be used.
 * <li>If none of these conditions are met then no FetchGroup will be used when
 * executing a query.
 * </ol><br>
 * <i>Note: This includes the execution of queries to populate lazy and eager
 * relationships.</i>
 * <p>
 * <b>Loading:</b> A FetchGroup can optionally specify that it needs its
 * included relationships loaded. This can be done using
 * {@link #setShouldLoad(boolean)} and {@link #setShouldLoadAll(boolean)} as
 * well as the corresponding configurations in the @FetchGroup annotation and
 * the {@literal <fetch-group>} element in the eclipselink-orm.xml. When this
 * is configured the FetchGroup will also function as a {@link LoadGroup}
 * causing all of its specified relationships to be populated prior to returning
 * the results from the query execution.
 *
 * @see FetchGroupManager
 * @see org.eclipse.persistence.config.QueryHints#FETCH_GROUP QueryHints.FETCH_GROUP
 * @see LoadGroup
 *
 * @author King Wang, dclarke, ailitchev
 * @since TopLink 10.1.3
 */
public class FetchGroup extends AttributeGroup {

    /**
     * Indicates whether this group should be also used as a {@link LoadGroup}
     * when processing the query result.
     */
    private boolean shouldLoad;

    /** A load graph augments mapping defaults except for explicitly excluded attributes. */
    private boolean shouldIncludeDefaultAttributes;
    private boolean hasGraphOptions;
    private Set<String> excludedAttributes = Set.of();

    /**
     * Caches the EntityFetch group for this FetchGroup
     */
    protected EntityFetchGroup entityFetchGroup;

    /**
     * Stores a reference to the root entity for an Aggregate Object relationship.
     * This ensures that partially loaded aggregates can be triggered.
     */
    protected FetchGroupTracker rootEntity;

    public FetchGroup() {
        super();
    }

    public FetchGroup(String name) {
        super(name);
    }

    /**
     * INTERNAL:
     * Called on attempt to get value of an attribute that hasn't been fetched yet.
     * Returns an error message in case {@code jakarta.persistence.EntityNotFoundException}
     * should be thrown by the calling method,
     * null otherwise.
     * <p>
     * This method is typically only invoked through woven code in the
     * persistence object introduced when {@link FetchGroupTracker} is woven
     * into the entity.
     */
    public String onUnfetchedAttribute(FetchGroupTracker entity, String attributeName) {
        if (rootEntity != null){
            return rootEntity._persistence_getFetchGroup().onUnfetchedAttribute(rootEntity, attributeName);
        }
        ReadObjectQuery query = new ReadObjectQuery(entity);
        query.setShouldUseDefaultFetchGroup(false);
        Session session = entity._persistence_getSession();
        boolean shouldLoadResultIntoSelectionObject = false;
        if (session.isUnitOfWork()) {
            shouldLoadResultIntoSelectionObject = !((UnitOfWork)session).isObjectRegistered(entity);
        } else {
            shouldLoadResultIntoSelectionObject = !session.getIdentityMapAccessor().containsObjectInIdentityMap(entity);
        }
        if (shouldLoadResultIntoSelectionObject) {
            // entity is not in the cache.
            // instead of updating object in the cache update entity directly.
            query.setShouldLoadResultIntoSelectionObject(true);
            // and ignore cache
            query.dontCheckCache();
            query.setShouldMaintainCache(false);
            // To avoid infinite loop clear the fetch group right away.
            entity._persistence_setFetchGroup(null);
            entity._persistence_setSession(null);
        }
        Object result = session.executeQuery(query);
        if (result == null) {
            // the object was not found in the db end exception will be thrown - restore the fetch group back.
            if (shouldLoadResultIntoSelectionObject) {
                entity._persistence_setFetchGroup(this);
                entity._persistence_setSession(session);
            }
            Object[] args = { query.getSelectionId() };
            return ExceptionLocalization.buildMessage("no_entities_retrieved_for_get_reference", args);
        }
        return null;
    }

    /**
     * INTERNAL:
     * Called on attempt to assign value to an attribute that hasn't been fetched yet.
     * Returns an error message in case {@code jakarta.persistence.EntityNotFoundException}
     * should be thrown by the calling method,
     * null otherwise.
     * <p>
     * This method is typically only invoked through woven code in the
     * persistence object introduced when {@link FetchGroupTracker} is woven
     * into the entity.
     */
    public String onUnfetchedAttributeForSet(FetchGroupTracker entity, String attributeName) {
        return onUnfetchedAttribute(entity, attributeName);
    }

    /**
     * INTERNAL:
     * @return the rootEntity
     */
    public FetchGroupTracker getRootEntity() {
        return rootEntity;
    }

    /**
     * INTERNAL:
     * @param rootEntity the rootEntity to set
     */
    public void setRootEntity(FetchGroupTracker rootEntity) {
        this.rootEntity = rootEntity;
    }

    /**
     * Configure this group to also act as a {@link LoadGroup} when set to true
     * and load all of the specified relationships so that the entities returned
     * from the query where this group was used have the requested relationships
     * populated. All subsequent attributes added to this group that create a
     * nested group will have this value applied to them.
     *
     * @see #setShouldLoadAll(boolean) to configure #shouldLoad() on
     *      nested groups
     */
    public void setShouldLoad(boolean shouldLoad) {
        this.shouldLoad = shouldLoad;
        if (this.superClassGroup != null){
            ((FetchGroup)this.superClassGroup).setShouldLoad(shouldLoad);
        }else{
            setSubclassShouldLoad(shouldLoad);
        }
    }

    /**
     * passes should load to subclasses.
     *
     * @see #setShouldLoadAll(boolean) to configure #shouldLoad() on
     *      nested groups
     */
    protected void setSubclassShouldLoad(boolean shouldLoad) {
        if (this.subClasses != null){
            for (CoreAttributeGroup group : this.subClasses){
                ((FetchGroup)group).shouldLoad = shouldLoad;
                ((FetchGroup)group).setSubclassShouldLoad(shouldLoad);
            }
        }
    }

    /**
     * Configure this group to also act as a {@link LoadGroup} the same as
     * {@link #setShouldLoad(boolean)}. Additionally this method will apply the
     * provided boolean value to all nested groups already added.
     *
     * @see #setShouldLoad(boolean) to only configure this grup without
     *      effecting existing nested groups.
     */
    public void setShouldLoadAll(boolean shouldLoad) {
        this.setShouldLoad(shouldLoad);
        if(this.hasItems()) {
            Iterator<Map.Entry<String, AttributeItem>> it = getItems().entrySet().iterator();
            while(it.hasNext()) {
                Map.Entry<String, AttributeItem> entry = it.next();
                FetchGroup group = (FetchGroup)entry.getValue().getGroup();
                if(group != null) {
                    group.setShouldLoadAll(shouldLoad);
                }
            }
        }
    }

    /**
     * @return true if this group will be used as a {@link LoadGroup}when
     *         processing the results of a query to force the specified
     *         relationships to be loaded.
     */
    public boolean shouldLoad() {
        return this.shouldLoad;
    }

    @Override
    protected FetchGroup newGroup(String name, CoreAttributeGroup parent) {
        FetchGroup fetchGroup = new FetchGroup(name);
        if(parent != null) {
            fetchGroup.setShouldLoad(((FetchGroup)parent).shouldLoad());
        }
        return fetchGroup;
    }

    @Override
    public boolean isFetchGroup() {
        return true;
    }

    public boolean isEntityFetchGroup() {
        return false;
    }

    /*
     * LoadGroup created with all member groups with shouldLoad set to false dropped.
     */
    public LoadGroup toLoadGroupLoadOnly() {
        return this.toLoadGroup(new HashMap<>(), true);
    }

    @Override
    public FetchGroup clone() {
        return (FetchGroup)super.clone();
    }

    /** INTERNAL: Preserve mapping defaults while applying graph exclusions. */
    public void setShouldIncludeDefaultAttributes(boolean include) {
        shouldIncludeDefaultAttributes = include;
        entityFetchGroup = null;
        isValidated = false;
    }

    /** INTERNAL: Whether this is a query-local load-graph overlay. */
    public boolean shouldIncludeDefaultAttributes() {
        return shouldIncludeDefaultAttributes;
    }

    /** INTERNAL: Core-neutral exclusions translated from entity-graph options. */
    public void setExcludedAttributes(Set<String> attributes) {
        excludedAttributes = Set.copyOf(attributes);
        hasGraphOptions = true;
        entityFetchGroup = null;
        isValidated = false;
    }

    /** INTERNAL: Return the attributes that a graph excludes. */
    public Set<String> getExcludedAttributes() {
        return excludedAttributes;
    }

    /** INTERNAL: Whether graph options require descriptor-aware preparation. */
    public boolean hasGraphOptions() {
        return hasGraphOptions;
    }

    /**
     * INTERNAL: Resolve an execution copy after descriptors have initialized.
     * The registered graph and descriptor default groups are never modified.
     */
    public FetchGroup resolveGraph(AbstractSession session, ClassDescriptor descriptor, boolean includeBasicState) {
        FetchGroup resolved = clone();
        resolved.resolveGraph(session, descriptor, includeBasicState,
                Collections.newSetFromMap(new IdentityHashMap<>()));
        return resolved;
    }

    private void resolveGraph(AbstractSession session, ClassDescriptor descriptor, boolean includeBasicState,
            Set<FetchGroup> visited) {
        if (!visited.add(this)) {
            return;
        }
        if (getType() != null && session.getDescriptor(getType()) != null) {
            descriptor = session.getDescriptor(getType());
        }
        Set<String> exclusions = new HashSet<>();
        if (superClassGroup != null) {
            FetchGroup parent = (FetchGroup)superClassGroup;
            parent.resolveGraph(session, descriptor, includeBasicState, visited);
            exclusions.addAll(parent.excludedAttributes);
            // A positive node on a subtype overrides an inherited exclusion.
            exclusions.removeAll(getItems().keySet());
        }
        exclusions.addAll(excludedAttributes);
        if (shouldIncludeDefaultAttributes) {
            // 3050 - An indirect holder already defers a lazy relationship. Excluding it as well would leave it without
            // a holder, so that the first access has to read the whole object again. In a PostLoad callback of a locking
            // query that repeats the callback, and the second read does not lock the rows.
            // A relationship with a mapping-level join fetch is not deferred: it has to stay excluded, because the query
            // joins every such relationship that is in the fetch group.
            ClassDescriptor owner = descriptor;
            exclusions.removeIf(attribute -> isDeferredByMapping(owner, attribute));
            FetchGroupManager manager = descriptor.getFetchGroupManager();
            if (manager != null) {
                FetchGroup defaults = manager.getDefaultFetchGroup();
                if (defaults == null) {
                    defaults = manager.createFullFetchGroup();
                }
                for (Map.Entry<String, AttributeItem> entry : defaults.getAllItems().entrySet()) {
                    if (!containsAttributeInternal(entry.getKey()) && !exclusions.contains(entry.getKey())) {
                        getItems().put(entry.getKey(), (AttributeItem)entry.getValue().clone(new IdentityHashMap<>(), this));
                    }
                }
            }
        }
        if (includeBasicState) {
            // Detached agent results must retain their basic state and any
            // association that cannot be represented by an indirect holder.
            for (DatabaseMapping mapping : descriptor.getMappings()) {
                if (!(mapping instanceof ForeignReferenceMapping reference) || !reference.usesIndirection()) {
                    exclusions.remove(mapping.getAttributeName());
                    if (!containsAttributeInternal(mapping.getAttributeName())) {
                        addAttribute(mapping.getAttributeName());
                    }
                }
            }
        }
        if (descriptor.hasFetchGroupManager()) {
            exclusions.removeAll(descriptor.getFetchGroupManager().createMinimalFetchGroup().getAttributeNames());
        }
        excludedAttributes = Set.copyOf(exclusions);
        getItems().keySet().removeAll(exclusions);
        entityFetchGroup = null;
        isValidated = false;

        for (AttributeItem item : getAllItems().values()) {
            DatabaseMapping mapping = descriptor.getObjectBuilder().getMappingForAttributeName(item.getAttributeName());
            if (mapping == null || mapping.getReferenceDescriptor() == null) {
                continue;
            }
            ClassDescriptor target = mapping.getReferenceDescriptor();
            if (item.getGroup() != null) {
                if (!target.hasFetchGroupManager()
                        && ((FetchGroup)item.getGroup()).shouldIncludeDefaultAttributes()) {
                    // A nonwoven target may eagerly satisfy this hint. The
                    // separate load group still applies its positive nodes.
                    getItems().put(item.getAttributeName(), new AttributeItem(this, item.getAttributeName()));
                    continue;
                }
                ((FetchGroup)item.getGroup()).resolveGraph(session, target, includeBasicState, visited);
            }
            if (item.getGroups() != null) {
                for (AttributeGroup group : item.getGroups().values()) {
                    ((FetchGroup)group).resolveGraph(session, target, includeBasicState, visited);
                }
            }
        }
        if (subClasses != null) {
            for (CoreAttributeGroup group : subClasses) {
                ((FetchGroup)group).resolveGraph(session, descriptor, includeBasicState, visited);
            }
        }
        if (allsubclasses != null) {
            for (CoreAttributeGroup group : allsubclasses.values()) {
                ((FetchGroup)group).resolveGraph(session, descriptor, includeBasicState, visited);
            }
        }
    }

    private static boolean isDeferredByMapping(ClassDescriptor descriptor, String attribute) {
        return descriptor.getObjectBuilder().getMappingForAttributeName(attribute) instanceof ForeignReferenceMapping reference
                && reference.isLazy() && reference.usesIndirection() && !reference.isJoinFetched();
    }

    @Override
    public Set<String> getAttributeNames() {
        Set<String> names = super.getAttributeNames();
        names.removeAll(excludedAttributes);
        return names;
    }

    @Override
    public Map<String, AttributeItem> getAllItems() {
        Map<String, AttributeItem> items = super.getAllItems();
        items.keySet().removeAll(excludedAttributes);
        return items;
    }

    @Override
    public boolean containsAttributeInternal(String attributeName) {
        return !excludedAttributes.contains(attributeName) && super.containsAttributeInternal(attributeName);
    }

    @Override
    public boolean containsAttribute(String attributeNameOrPath) {
        return !excludedAttributes.contains(CoreAttributeConverter.convert(attributeNameOrPath)[0])
                && super.containsAttribute(attributeNameOrPath);
    }

    /** INTERNAL: An explicit query fetch takes precedence over a graph exclusion. */
    public void includeAttribute(String attributeNameOrPath) {
        String[] path = CoreAttributeConverter.convert(attributeNameOrPath);
        FetchGroup group = this;
        for (int index = 0; index < path.length; index++) {
            String attribute = path[index];
            if (group.excludedAttributes.contains(attribute)) {
                Set<String> exclusions = new HashSet<>(group.excludedAttributes);
                exclusions.remove(attribute);
                group.excludedAttributes = Set.copyOf(exclusions);
            }
            group.addAttribute(attribute);
            if (index + 1 < path.length) {
                FetchGroup nested = group.getGroup(attribute);
                if (nested == null) {
                    nested = new FetchGroup(attribute);
                    nested.setShouldIncludeDefaultAttributes(true);
                    nested.setExcludedAttributes(Set.of());
                    group.addAttribute(attribute, nested);
                }
                group = nested;
            }
        }
    }

    @Override
    public LoadGroup toLoadGroup(Map<AttributeGroup, LoadGroup> cloneMap, boolean loadOnly){
        if (loadOnly && !this.shouldLoad){
            return null;
        }
        return super.toLoadGroup(cloneMap, loadOnly);
    }
    /**
     * INTERNAL:
     * Used to retrieve the EntityFetchGroup for this FetchGroup
     * @return the entityFetchGroup
     */
    public EntityFetchGroup getEntityFetchGroup(FetchGroupManager fetchGroupManager) {
        if (this.entityFetchGroup == null){
            this.entityFetchGroup = fetchGroupManager.getEntityFetchGroup(this.getAttributeNames());
        }
        return entityFetchGroup;
    }

    /**
     * Returns FetchGroup corresponding to the passed (possibly nested) attribute.
     */
    @Override
    public FetchGroup getGroup(String attributeNameOrPath) {
        return (FetchGroup)super.getGroup(attributeNameOrPath);
    }

    @Override
    public void addAttribute(String attributeNameOrPath, CoreAttributeGroup group) {
        this.entityFetchGroup = null;
        super.addAttribute(attributeNameOrPath, (group != null ? ((AttributeGroup)group).toFetchGroup() : null));
    }

    @Override
    public void addAttribute(String attributeNameOrPath, Collection<? extends CoreAttributeGroup> groups) {
        this.entityFetchGroup = null;
        super.addAttribute(attributeNameOrPath, groups);
    }

    @Override
    public void addAttributeKey(String attributeNameOrPath, CoreAttributeGroup group) {
        this.entityFetchGroup = null;
        super.addAttributeKey(attributeNameOrPath, (group != null ? ((AttributeGroup)group).toFetchGroup() : null));
    }


}
