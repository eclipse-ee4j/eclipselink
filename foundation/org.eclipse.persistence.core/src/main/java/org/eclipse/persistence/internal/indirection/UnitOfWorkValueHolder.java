/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2024 Oracle and/or its affiliates. All rights reserved.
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
package org.eclipse.persistence.internal.indirection;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.indirection.ValueHolderInterface;
import org.eclipse.persistence.indirection.WeavedAttributeValueHolderInterface;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.internal.sessions.remote.RemoteValueHolder;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.ObjectReferenceMapping;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamField;
import java.rmi.server.ObjID;

/**
 * A UnitOfWorkValueHolder is put in a clone object.
 * It wraps the value holder in the original object to delay
 * cloning the attribute in a unit of work until it is
 * needed by the application.
 * This value holder is used only in the unit of work.
 *
 * @author    Sati
 */
public abstract class UnitOfWorkValueHolder<T> extends DatabaseValueHolder<T> implements WrappingValueHolder<T> {

    private static final long serialVersionUID = 6086201304795370423L;

    /** The serialized form does not depend on where the values for a remote unit of work are kept. */
    private static final ObjectStreamField[] serialPersistentFields = {
            new ObjectStreamField("backupValueHolder", ValueHolderInterface.class),
            new ObjectStreamField("remoteUnitOfWork", UnitOfWorkImpl.class),
            new ObjectStreamField("sourceObject", Object.class),
            new ObjectStreamField("sourceAttributeName", String.class),
            new ObjectStreamField("wrappedValueHolderRemoteID", ObjID.class)
    };

    /** The value holder in the original object. */
    protected transient ValueHolderInterface<T> wrappedValueHolder;

    /** The mapping for the attribute. */
    protected transient DatabaseMapping mapping;

    /** The value holder stored in the backup copy, should not be transient. */
    protected ValueHolderInterface<T> backupValueHolder;

    /**
     * Source information for remote units of work and deserialized holders without a mapping.
     * PERF: there is a value holder for every lazy relationship of every managed object, so these are not fields of its own.
     */
    private transient RemoteSource remoteSource;

    /** This attribute is used specifically for relationship support.  It mimics the
     * source object which is used for RemoteValueholder
     */
    protected transient Object relationshipSourceObject;

    /**
     * When the remote uow is serialized to the server to be committed, these
     * are used to reconstruct the value holder on the server.
     */
    private static final class RemoteSource {
        private UnitOfWorkImpl unitOfWork;
        private Object object;
        private String attributeName;
        private ObjID wrappedValueHolderID;
    }

    /** Set if the owner was detached with cascade before the value was read, so the value has to be detached too. */
    private transient boolean detachOnInstantiation;

    protected UnitOfWorkValueHolder() {
        super();
    }

    protected UnitOfWorkValueHolder(ValueHolderInterface<T> attributeValue, Object clone, DatabaseMapping mapping, UnitOfWorkImpl unitOfWork) {
        this.wrappedValueHolder = attributeValue;
        this.mapping = mapping;
        this.session = unitOfWork;
        this.relationshipSourceObject = clone;

        if (unitOfWork.isRemoteUnitOfWork()) {
            RemoteSource source = getOrCreateRemoteSource();
            if (attributeValue instanceof RemoteValueHolder) {
                source.wrappedValueHolderID = ((RemoteValueHolder<T>)attributeValue).getID();
            }
            source.unitOfWork = unitOfWork;
            source.object = clone;
            source.attributeName = mapping.getAttributeName();
        }
    }

    /**
     * Backup the clone attribute value.
     */
    protected abstract Object buildBackupCloneFor(Object cloneAttributeValue);

    /**
     * Clone the original attribute value.
     */
    public abstract T buildCloneFor(Object originalAttributeValue);

    protected ValueHolderInterface<T> getBackupValueHolder() {
        return backupValueHolder;
    }

    public DatabaseMapping getMapping() {
        return mapping;
    }

    protected UnitOfWorkImpl getRemoteUnitOfWork() {
        return this.remoteSource == null ? null : this.remoteSource.unitOfWork;
    }

    protected String getSourceAttributeName() {
        if (this.remoteSource != null && this.remoteSource.attributeName != null) {
            return this.remoteSource.attributeName;
        }
        return this.mapping == null ? null : this.mapping.getAttributeName();
    }

    protected Object getSourceObject() {
        return this.remoteSource == null ? null : this.remoteSource.object;
    }

    protected Object getRelationshipSourceObject() {
        return this.relationshipSourceObject;
    }

    protected UnitOfWorkImpl getUnitOfWork() {
        return (UnitOfWorkImpl)this.session;
    }

    /**
     * This is used for a remote unit of work.
     * If the value holder is sent back to the server uninstantiated and
     * it needs to be instantiated, then we must find the original
     * object and get the appropriate attribute from it.
     */
    @SuppressWarnings({"unchecked"})
    protected T getValueFromServerObject() {
        setSession(getRemoteUnitOfWork());
        Object primaryKey = getSession().getId(getSourceObject());
        Object originalObject = getUnitOfWork().getParent().getIdentityMapAccessor().getFromIdentityMap(primaryKey, getSourceObject().getClass());
        if (originalObject == null) {
            originalObject = getUnitOfWork().getParent().readObject(getSourceObject());
        }
        ClassDescriptor descriptor = getSession().getDescriptor(originalObject);
        DatabaseMapping mapping = descriptor.getObjectBuilder().getMappingForAttributeName(getSourceAttributeName());
        setMapping(mapping);
        return (T) getMapping().getRealAttributeValueFromObject(originalObject, getSession());
    }

    /**
     * a.k.a getValueFromWrappedValueholder.
     * The old name is no longer correct, as query based valueholders are now
     * sometimes triggered directly without triggering the underlying valueholder.
     */
    protected T instantiateImpl() {
        Object value;
        // Bug 3835202 - Ensure access to valueholders is thread safe.  Several of the methods
        // called below are not threadsafe alone.
        synchronized (this.wrappedValueHolder) {
            if (this.wrappedValueHolder instanceof DatabaseValueHolder<T> wrapped) {
                UnitOfWorkImpl unitOfWork = getUnitOfWork();
                if (!wrapped.isEasilyInstantiated()) {
                    if (wrapped.isPessimisticLockingValueHolder()) {
                        if (!unitOfWork.getCommitManager().isActive() && !unitOfWork.wasTransactionBegunPrematurely()) {
                            unitOfWork.beginEarlyTransaction();
                        }
                        unitOfWork.log(SessionLog.FINEST, SessionLog.TRANSACTION, "instantiate_pl_relationship");
                    }
                    if (unitOfWork.getCommitManager().isActive() || unitOfWork.wasTransactionBegunPrematurely()) {
                        // At this point the wrapped valueholder is not triggered,
                        // and we are in transaction.  So just trigger the
                        // UnitOfWork valueholder on the UnitOfWork only.
                        return wrapped.instantiateForUnitOfWorkValueHolder(this);
                    }
                }
                if (!wrapped.isInstantiated()){
                    //if not instantiated then try and load the UOW versions to prevent the whole loading from the cache and cloning
                    //process
                    T result = wrapped.getValue((UnitOfWorkImpl) this.session);
                    if (result != null){
                        return result;
                    }
                }
            }
            value = this.wrappedValueHolder.getValue();
        }
        return buildCloneFor(value);
    }

    /**
     * INTERNAL:
     * Answers if this valueholder is easy to instantiate.
     * @return true if getValue() won't trigger a database read.
     */
    @Override
    public boolean isEasilyInstantiated() {
        return this.isInstantiated || ((this.wrappedValueHolder != null)
                && (!(this.wrappedValueHolder instanceof DatabaseValueHolder) || ((DatabaseValueHolder)this.wrappedValueHolder).isEasilyInstantiated()));
    }

    /**
     * INTERNAL:
     * Answers if this valueholder is a pessimistic locking one.  Such valueholders
     * are special in that they can be triggered multiple times by different
     * UnitsOfWork.  Each time a lock query will be issued.  Hence even if
     * instantiated it may have to be instantiated again, and once instantatiated
     * all fields can not be reset.
     */
    @Override
    public boolean isPessimisticLockingValueHolder() {
        // This abstract method needs to be implemented but is not meaningfull for
        // this subclass.
        return ((this.wrappedValueHolder != null) && (this.wrappedValueHolder instanceof DatabaseValueHolder) && ((DatabaseValueHolder)this.wrappedValueHolder).isPessimisticLockingValueHolder());
    }

    @Override
    public ValueHolderInterface<T> getWrappedValueHolder() {
        return wrappedValueHolder;
    }

    /**
     * returns wrapped ValueHolder ObjID if available
     */
    public ObjID getWrappedValueHolderRemoteID() {
        return this.remoteSource == null ? null : this.remoteSource.wrappedValueHolderID;
    }

    /**
     * Used to determine if this is a remote uow value holder that was serialized to the server.
     * It has no reference to its wrapper value holder, so must find its original object to be able to instantiate.
     */
    @Override
    public boolean isSerializedRemoteUnitOfWorkValueHolder() {
        UnitOfWorkImpl remoteUnitOfWork = getRemoteUnitOfWork();
        return (remoteUnitOfWork != null) && (remoteUnitOfWork.getParent() != null) && (this.wrappedValueHolder == null);
    }

    /**
     * Get the value from the wrapped value holder, instantiating it
     * if necessary, and clone it.
     */
    @Override
    protected T instantiate() {
        if (isDetachedOnInstantiation()) {
            return getUnitOfWork().loadDetached(this.mapping, this::instantiateValue);
        }
        return instantiateValue();
    }

    private T instantiateValue() {
        T originalAttributeValue;
        T cloneAttributeValue;
        if (isSerializedRemoteUnitOfWorkValueHolder()) {
            originalAttributeValue = getValueFromServerObject();
            cloneAttributeValue = buildCloneFor(originalAttributeValue);
        } else {
            if (getUnitOfWork() == null) {
                throw ValidationException.instantiatingValueholderWithNullSession();
            }
            cloneAttributeValue = instantiateImpl();
        }

        return initializeBackup(cloneAttributeValue);
    }

    /**
     * INTERNAL:
     * The owner was detached and the detach cascades to this relationship. Objects that are read by this
     * value holder must not become managed by the unit of work.
     */
    public void detachOnInstantiation() {
        this.detachOnInstantiation = true;
    }

    /**
     * INTERNAL:
     * Return whether the objects that this value holder reads have to be detached.
     */
    public boolean isDetachedOnInstantiation() {
        UnitOfWorkImpl unitOfWork = getUnitOfWork();
        // The owner is registered again if it was persisted after the detach.
        return this.detachOnInstantiation && unitOfWork != null
                && !unitOfWork.getCloneMapping().containsKey(this.relationshipSourceObject);
    }

    /**
     * INTERNAL:
     * If the foreign key of a reference that is not read yet identifies an object that is registered in the unit of
     * work, use this object as the value, without executing a query. Return whether this is the case.
     */
    @SuppressWarnings("unchecked")
    public synchronized boolean initializeFromRegisteredTarget() {
        if (!(this.mapping instanceof ObjectReferenceMapping referenceMapping) || !referenceMapping.isForeignKeyRelationship()
                || !(this.wrappedValueHolder instanceof DatabaseValueHolder<T> wrapped) || isPessimisticLockingValueHolder()) {
            return false;
        }
        ClassDescriptor referenceDescriptor = referenceMapping.getReferenceDescriptor();
        if (referenceDescriptor == null) {
            return false;
        }
        Object primaryKey = null;
        if (wrapped.isInstantiated()) {
            primaryKey = referenceMapping.extractPrimaryKeysFromRealReferenceObject(wrapped.getValue(), getSession());
        } else if (wrapped.getRow() != null) {
            primaryKey = referenceMapping.extractPrimaryKeysForReferenceObjectFromRow(wrapped.getRow());
        }
        if (primaryKey == null) {
            return false;
        }
        Object target = getUnitOfWork().getIdentityMapAccessorInstance().getIdentityMapManager()
                .getFromIdentityMap(primaryKey, referenceDescriptor.getJavaClass(), referenceDescriptor);
        if (!referenceDescriptor.getJavaClass().isInstance(target)) {
            return false;
        }
        super.setValue(initializeBackup((T) referenceDescriptor.getObjectBuilder().wrapObject(target, getUnitOfWork())));
        return true;
    }

    /** Whether this holder still represents the relationship being populated. */
    public boolean isForRelationship(Object owner, DatabaseMapping mapping, UnitOfWorkImpl unitOfWork) {
        return relationshipSourceObject == owner && this.mapping == mapping && session == unitOfWork;
    }

    /**
     * Initialize this holder from a complete collection built from joined rows in the original
     * session. Use the same cloning and backup rules as lazy instantiation.
     */
    public synchronized void initializeFromJoinedValue(Object originalValue) {
        if (!isInstantiated()) {
            super.setValue(initializeBackup(buildCloneFor(originalValue)));
        }
    }

    @SuppressWarnings("unchecked")
    private T initializeBackup(T cloneAttributeValue) {
        // Set the value in the backup clone also.
        // In some cases we may want to force instantiation before the backup is built
        if (this.backupValueHolder != null) {
            this.backupValueHolder.setValue((T)buildBackupCloneFor(cloneAttributeValue));
        }
        return cloneAttributeValue;
    }

    /**
     * Triggers UnitOfWork valueholders directly without triggering the wrapped
     * valueholder (this).
     * <p>
     * When in transaction and/or for pessimistic locking the UnitOfWorkValueHolder
     * needs to be triggered directly without triggering the wrapped valueholder.
     * However only the wrapped valueholder knows how to trigger the indirection,
     * i.e. it may be a batchValueHolder, and it stores all the info like the row
     * and the query.
     */
    @Override
    public T instantiateForUnitOfWorkValueHolder(UnitOfWorkValueHolder<T> unitOfWorkValueHolder) {
        // This abstract method needs to be implemented but is not meaningful for
        // this subclass.
        return instantiate();
    }

    /**
     * Releases a wrapped valueholder privately owned by a particular unit of work.
     * <p>
     * When unit of work clones are built directly from rows no object in the shared
     * cache points to this valueholder, so it can store the unit of work as its
     * session.  However once that UnitOfWork commits and the valueholder is merged
     * into the shared cache, the session needs to be reset to the root session, ie.
     * the server session.
     */
    @Override
    public void releaseWrappedValueHolder(AbstractSession targetSession) {
        // On UnitOfWork dont want to do anything.
        return;
    }

    /**
     * Reset all the fields that are not needed after instantiation.
     */
    @Override
    protected void resetFields() {
        //do nothing.  nothing should be reset to null;
    }

    public void setBackupValueHolder(ValueHolderInterface<T> backupValueHolder) {
        this.backupValueHolder = backupValueHolder;
    }

    protected void setMapping(DatabaseMapping mapping) {
        this.mapping = mapping;
    }

    protected void setRemoteUnitOfWork(UnitOfWorkImpl remoteUnitOfWork) {
        getOrCreateRemoteSource().unitOfWork = remoteUnitOfWork;
    }

    protected void setSourceAttributeName(String name) {
        getOrCreateRemoteSource().attributeName = name;
    }

    protected void setSourceObject(Object sourceObject) {
        getOrCreateRemoteSource().object = sourceObject;
    }

    protected void setRelationshipSourceObject(Object relationshipSourceObject) {
        this.relationshipSourceObject = relationshipSourceObject;
    }

    protected void setWrappedValueHolder(DatabaseValueHolder<T> valueHolder) {
        wrappedValueHolder = valueHolder;
    }

    /**
     * INTERNAL:
     * Return if add/remove should trigger instantiation or avoid.
     * Current instantiation is avoided is using change tracking.
     */
    @Override
    public boolean shouldAllowInstantiationDeferral() {
        return ((WeavedAttributeValueHolderInterface)this.wrappedValueHolder).shouldAllowInstantiationDeferral();
    }

    private RemoteSource getOrCreateRemoteSource() {
        if (this.remoteSource == null) {
            this.remoteSource = new RemoteSource();
        }
        return this.remoteSource;
    }

    private void writeObject(ObjectOutputStream out) throws IOException {
        ObjectOutputStream.PutField fields = out.putFields();
        fields.put("backupValueHolder", this.backupValueHolder);
        fields.put("remoteUnitOfWork", getRemoteUnitOfWork());
        fields.put("sourceObject", getSourceObject());
        fields.put("sourceAttributeName", getSourceAttributeName());
        fields.put("wrappedValueHolderRemoteID", getWrappedValueHolderRemoteID());
        out.writeFields();
    }

    @SuppressWarnings("unchecked")
    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
        ObjectInputStream.GetField fields = in.readFields();
        this.backupValueHolder = (ValueHolderInterface<T>) fields.get("backupValueHolder", null);
        UnitOfWorkImpl unitOfWork = (UnitOfWorkImpl) fields.get("remoteUnitOfWork", null);
        // The mapping is transient, so even a local holder must retain its serialized attribute name.
        String attributeName = (String) fields.get("sourceAttributeName", null);
        if (unitOfWork != null || attributeName != null) {
            RemoteSource source = getOrCreateRemoteSource();
            source.unitOfWork = unitOfWork;
            source.object = fields.get("sourceObject", null);
            source.attributeName = attributeName;
            source.wrappedValueHolderID = (ObjID) fields.get("wrappedValueHolderRemoteID", null);
        }
    }
}
