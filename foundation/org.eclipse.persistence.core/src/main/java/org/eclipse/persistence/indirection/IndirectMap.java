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
package org.eclipse.persistence.indirection;

import org.eclipse.persistence.descriptors.changetracking.CollectionChangeEvent;
import org.eclipse.persistence.descriptors.changetracking.CollectionChangeTracker;
import org.eclipse.persistence.descriptors.changetracking.MapChangeEvent;
import org.eclipse.persistence.internal.descriptors.changetracking.AttributeChangeListener;

import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Enumeration;
import java.util.Hashtable;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Spliterator;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * IndirectMap allows a domain class to take advantage of TopLink indirection
 * without having to declare its instance variable as a ValueHolderInterface.
 * <p>To use an IndirectMap:<ul>
 * <li> Declare the appropriate instance variable with type Map or Hashtable
 * <li> Send the message #useTransparentMap(String) to the appropriate
 * CollectionMapping.
 * </ul>
 * EclipseLink will place an
 * IndirectMap in the instance variable when the containing domain object is read from
 * the database. With the first message sent to the IndirectMap, the contents
 * are fetched from the database and normal Hashtable/Map behavior is resumed.
 *
 * @param <K> the type of keys maintained by this map
 * @param <V> the type of mapped values
 * @see org.eclipse.persistence.mappings.CollectionMapping
 * @see org.eclipse.persistence.indirection.IndirectList
 * @author Big Country
 * @since TOPLink/Java 2.5
 */
public class IndirectMap<K, V> extends Hashtable<K, V> implements CollectionChangeTracker, IndirectCollection<Map.Entry<K, V>, Map<K, V>> {

    /** Reduce type casting */
    protected volatile Hashtable<K, V> delegate;

    /** Delegate indirection behavior to a value holder */
    protected volatile ValueHolderInterface<Map<K, V>> valueHolder;

    /** Change tracking listener. */
    private transient PropertyChangeListener changeListener;

    /** The mapping attribute name, used to raise change events. */
    private transient String attributeName;

    /** Other attributes that got this map before, null if there are none. They can still have it. */
    private transient List<OtherUse> otherUses;

    /** Store initial size for lazy init. */
    protected int initialCapacity = 11;

    /** Store load factor for lazy init. */
    protected float loadFactor = 0.75f;

    /**
     * PUBLIC:
     * Construct a new, empty IndirectMap with a default
     * capacity and load factor.
     */
    public IndirectMap() {
        this(11);
    }

    /**
     * PUBLIC:
     * Construct a new, empty IndirectMap with the specified initial capacity
     * and default load factor.
     *
     * @param   initialCapacity   the initial capacity of the hashtable
     */
    public IndirectMap(int initialCapacity) {
        this(initialCapacity, 0.75f);
    }

    /**
     * PUBLIC:
     * Construct a new, empty IndirectMap with the specified initial
     * capacity and load factor.
     *
     * @param      initialCapacity   the initial capacity of the hashtable
     * @param      loadFactor        a number between 0.0 and 1.0
     * @exception  IllegalArgumentException  if the initial capacity is less
     *               than or equal to zero, or if the load factor is less than
     *               or equal to zero
     */
    public IndirectMap(int initialCapacity, float loadFactor) {
        super(0);
        this.initialize(initialCapacity, loadFactor);
    }

    /**
     * PUBLIC:
     * Construct a new IndirectMap with the same mappings as the given Map.
     * The IndirectMap is created with a capacity of twice the number of entries
     * in the given Map or 11 (whichever is greater), and a default load factor, which is 0.75.
     * @param m a map containing the mappings to use
     */
    public IndirectMap(Map<? extends K, ? extends V> m) {
        super(0);
        this.initialize(m);
    }

    /**
     * Return the freshly-built delegate.
     */
    protected Hashtable<K, V> buildDelegate() {
        Hashtable<K, V> value = (Hashtable<K, V>)getValueHolder().getValue();
        if (value == null) {
            value = new Hashtable<>(this.initialCapacity, this.loadFactor);
        }
        // This can be another indirect map because the mapping's query uses the same container policy. Unwrap it if both
        // maps report to the same listener and attribute, each change would be reported twice. In an embeddable, only the
        // nested map can have a listener. A map that is used in two attributes has to report its changes for both.
        while (value instanceof IndirectMap<K, V> nested && this.changeListener != null
                && (nested.changeListener == null || nested.changeListener == this.changeListener
                        && Objects.equals(nested.attributeName, this.attributeName))) {
            value = nested.getDelegate();
        }
        return value;
    }

    /**
     * @see java.util.Hashtable#clear()
     */
    @Override
    public synchronized void clear() {
        if (hasTrackedPropertyChangeListener()) {
            Iterator<K> objects = this.keySet().iterator();
            while (objects.hasNext()) {
                K o = objects.next();
                objects.remove();
            }
        } else {
            this.getDelegate().clear();
        }
    }

    /**
     * INTERNAL:
     * clear any changes that have been deferred to instantiation.
     * Indirect collections with change tracking avoid instantiation on add/remove.
     */
    @Override
    public void clearDeferredChanges(){
    }

    /**
     * @see java.util.Hashtable#clone()
     * This will result in a database query if necessary.
     */

    /*
        There are 3 situations when clone() is called:
        1.    The developer actually wants to clone the collection (typically to modify one
            of the 2 resulting collections). In which case the contents must be read from
            the database.
        2.    A UnitOfWork needs a clone (or backup clone) of the collection. But the
            UnitOfWork checks "instantiation" before cloning collections ("un-instantiated"
            collections are not cloned).
        3.    A MergeManager needs an extra copy of the collection (because the "backup"
            and "target" are the same object?). But the MergeManager checks "instantiation"
            before merging collections (again, "un-instantiated" collections are not merged).
    */
    @Override
    public synchronized Object clone() {
        IndirectMap<K, V> result = (IndirectMap<K, V>)super.clone();
        result.delegate = (Hashtable<K, V>)this.getDelegate().clone();
        result.valueHolder = new ValueHolder<>(result.delegate);
        result.attributeName = null;
        result.changeListener = null;
        result.otherUses = null;
        return result;
    }

    /**
     * @see java.util.Hashtable#contains(java.lang.Object)
     */
    @Override
    public synchronized boolean contains(Object value) {
        return this.getDelegate().contains(value);
    }

    /**
     * @see java.util.Hashtable#containsKey(java.lang.Object)
     */
    @Override
    public synchronized boolean containsKey(Object key) {
        return this.getDelegate().containsKey(key);
    }

    /**
     * @see java.util.Hashtable#containsValue(java.lang.Object)
     */
    @Override
    public boolean containsValue(Object value) {
        return this.getDelegate().containsValue(value);
    }

    /**
     * @see java.util.Hashtable#elements()
     */
    @Override
    public synchronized Enumeration<V> elements() {
        return this.getDelegate().elements();
    }

    /**
     * @see java.util.Hashtable#entrySet()
     */
    @Override
    public Set<Map.Entry<K,V>> entrySet() {
        return new Set<>() {
            Set<Map.Entry<K, V>> delegateSet = IndirectMap.this.getDelegate().entrySet();

            @Override
            public int size() {
                return this.delegateSet.size();
            }

            @Override
            public boolean isEmpty() {
                return this.delegateSet.isEmpty();
            }

            @Override
            public boolean contains(Object o) {
                return this.delegateSet.contains(o);
            }

            @Override
            public Iterator<Map.Entry<K, V>> iterator() {
                return new Iterator<>() {
                    // The delegate can be another one than when the view was created.
                    final Hashtable<K, V> iterated = IndirectMap.this.getDelegate();
                    Iterator<Map.Entry<K, V>> delegateIterator = iterated.entrySet().iterator();
                    Map.Entry<K, V> currentObject;

                    @Override
                    public boolean hasNext() {
                        return this.delegateIterator.hasNext();
                    }

                    @Override
                    public Map.Entry<K, V> next() {
                        this.currentObject = this.delegateIterator.next();
                        return new TrackedEntry(iterated, this.currentObject);
                    }

                    @Override
                    public void remove() {
                        this.delegateIterator.remove();
                        if (currentObject != null) {
                            raiseIteratorChangeEvents(iterated, currentObject.getKey(), currentObject.getValue(), null);
                        }
                    }
                };
            }

            @Override
            public Object[] toArray() {
                return toArray(new Object[0]);
            }

            @Override
            @SuppressWarnings("unchecked")
            public <T> T[] toArray(T[] a) {
                Hashtable<K, V> iterated = IndirectMap.this.getDelegate();
                T[] entries = iterated.entrySet().toArray(a);
                // A larger array has null after the last entry.
                for (int i = 0; i < entries.length && entries[i] != null; i++) {
                    entries[i] = (T) new TrackedEntry(iterated, (Map.Entry<K, V>) entries[i]);
                }
                return entries;
            }

            @Override
            public boolean add(Map.Entry<K, V> o) {
                return this.delegateSet.add(o);
            }

            @Override
            public boolean remove(Object o) {
                if (!(o instanceof Map.Entry<?, ?> entry)) {
                    return false;
                }
                synchronized (IndirectMap.this) {
                    // The key can have another value now, the entry is not in the map then.
                    V value = IndirectMap.this.get(entry.getKey());
                    return value != null && value.equals(entry.getValue()) && IndirectMap.this.remove(entry.getKey()) != null;
                }
            }

            @Override
            public boolean containsAll(Collection<?> c) {
                return this.delegateSet.containsAll(c);
            }

            @Override
            public boolean addAll(Collection<? extends Map.Entry<K, V>> c) {
                return this.delegateSet.addAll(c);
            }

            @Override
            public boolean retainAll(Collection<?> c) {
                boolean result = false;
                Iterator<Map.Entry<K, V>> objects = IndirectMap.this.getDelegate().entrySet().iterator();
                while (objects.hasNext()) {
                    Map.Entry<K, V> object = objects.next();
                    if (!c.contains(object)) {
                        objects.remove();
                        raiseRemoveChangeEvent(object.getKey(), object.getValue());
                        result = true;
                    }
                }
                return result;
            }

            @Override
            public boolean removeAll(Collection<?> c) {
                boolean result = false;
                for (Object object : c) {
                    if (remove(object)) {
                        result = true;
                    }
                }
                return result;
            }

            @Override
            public void clear() {
                IndirectMap.this.clear();
            }

            @Override
            public boolean equals(Object o) {
                return this.delegateSet.equals(o);
            }

            @Override
            public int hashCode() {
                return this.delegateSet.hashCode();
            }

            @Override
            public boolean removeIf(Predicate<? super Map.Entry<K, V>> filter) {
                boolean hasChanged = false;
                Iterator<Map.Entry<K, V>> objects = iterator();
                while (objects.hasNext()) {
                    if (filter.test(objects.next())) {
                        objects.remove();
                        hasChanged |= true;
                    }
                }
                return hasChanged;
            }

            @Override
            public void forEach(Consumer<? super java.util.Map.Entry<K, V>> action) {
                // Take the map lock before accessing the delegate, as get() and put() do.
                synchronized (IndirectMap.this) {
                    Set.super.forEach(action);
                }
            }
        };
    }

    /**
     * An entry of the entry set. A new value raises the same change events as {@link #put(Object, Object)}.
     */
    private final class TrackedEntry implements Map.Entry<K, V> {

        private final Hashtable<K, V> iterated;
        private final Map.Entry<K, V> entry;

        private TrackedEntry(Hashtable<K, V> iterated, Map.Entry<K, V> entry) {
            this.iterated = iterated;
            this.entry = entry;
        }

        @Override
        public K getKey() {
            return this.entry.getKey();
        }

        @Override
        public V getValue() {
            return this.entry.getValue();
        }

        @Override
        public V setValue(V value) {
            synchronized (IndirectMap.this) {
                K key = getKey();
                // An entry that was removed from the map does not change the map.
                boolean inMap = getValue() != null && IndirectMap.this.getDelegate().get(key) == getValue();
                V oldValue = this.entry.setValue(value);
                if (inMap && IndirectMap.this.getDelegate().get(key) == value) {
                    raiseIteratorChangeEvents(iterated, key, oldValue, value);
                }
                return oldValue;
            }
        }

        @Override
        public boolean equals(Object o) {
            return this.entry.equals(o);
        }

        @Override
        public int hashCode() {
            return this.entry.hashCode();
        }

        @Override
        public String toString() {
            return this.entry.toString();
        }
    }

    /**
     * @see java.util.Hashtable#equals(java.lang.Object)
     */
    @Override
    public synchronized boolean equals(Object o) {
        return this.getDelegate().equals(o);
    }

    /**
     * @see java.util.Hashtable#get(java.lang.Object)
     */
    @Override
    public synchronized V get(Object key) {
        return this.getDelegate().get(key);
    }

    /**
     * INTERNAL:
     * Check whether the contents have been read from the database.
     * If they have not, read them and set the delegate.
     * This method used to be synchronized, which caused deadlock.
     */
    protected Hashtable<K, V> getDelegate() {
        Hashtable<K, V> newDelegate = this.delegate;
        if (newDelegate == null) {
            synchronized(this){
                newDelegate = this.delegate;
                if (newDelegate == null) {
                    this.delegate = newDelegate = this.buildDelegate();
                }
            }
        }
        return newDelegate;
    }

    /**
     * INTERNAL:
     * Return the real collection object.
     * This will force instantiation.
     */
    @Override
    public Map<K, V> getDelegateObject() {
        return getDelegate();
    }

    /**
     * INTERNAL:
     * Return the mapping attribute name, used to raise change events.
     */
    @Override
     public String getTrackedAttributeName() {
         return attributeName;
     }

    /**
     * Return the property change listener for change tracking.
     */
    @Override
     public PropertyChangeListener _persistence_getPropertyChangeListener() {
         return changeListener;
     }

     /**
      * PUBLIC:
      * Return the valueHolder.
      * This method used to be synchronized, which caused deadlock.
      */
    @Override
     public ValueHolderInterface<Map<K, V>> getValueHolder() {
         ValueHolderInterface<Map<K, V>> vh = this.valueHolder;
         // PERF: lazy initialize value holder and vector as are normally set after creation.
         if (vh == null) {
             synchronized(this){
                vh = this.valueHolder;
                 if (vh == null) {
                     this.valueHolder = vh = new ValueHolder<>(new Hashtable<>(initialCapacity, loadFactor));
                 }
             }
         }
         return vh;
     }

    /**
     * @see java.util.Hashtable#hashCode()
     */
    @Override
    public synchronized int hashCode() {
        return this.getDelegate().hashCode();
    }

    /**
     * INTERNAL:
     * Return if the collection has a property change listener for change tracking.
     */
     public boolean hasTrackedPropertyChangeListener() {
         return this.changeListener != null;
     }

    /**
     * Initialize the instance.
     */
    protected void initialize(int initialCapacity, float loadFactor) {
        this.delegate = null;
        this.loadFactor = loadFactor;
        this.initialCapacity = initialCapacity;
        this.valueHolder = null;
    }

    /**
     * Initialize the instance.
     */
    protected void initialize(Map<? extends K, ? extends V> m) {
        this.delegate = null;
        Hashtable<K, V> temp = new Hashtable<>(m);

        this.valueHolder = new ValueHolder<>(temp);
    }

    /**
     * @see java.util.Hashtable#isEmpty()
     */
    @Override
    public boolean isEmpty() {
        return this.getDelegate().isEmpty();
    }

    /**
     * PUBLIC:
     * Return whether the contents have been read from the database.
     */
    @Override
    public boolean isInstantiated() {
        return this.getValueHolder().isInstantiated();
    }

    /**
     * @see java.util.Hashtable#keys()
     */
    @Override
    public synchronized Enumeration<K> keys() {
        return this.getDelegate().keys();
    }

    /**
     * @see java.util.Hashtable#keySet()
     */
    @Override
    public Set<K> keySet() {

        return new Set<>() {
            Set<K> delegateSet = IndirectMap.this.getDelegate().keySet();

            @Override
            public int size() {
                return this.delegateSet.size();
            }

            @Override
            public boolean isEmpty() {
                return this.delegateSet.isEmpty();
            }

            @Override
            public boolean contains(Object o) {
                return this.delegateSet.contains(o);
            }

            @Override
            public Iterator<K> iterator() {
                return new Iterator<>() {
                    final Iterator<Map.Entry<K, V>> entryIterator = IndirectMap.this.entrySet().iterator();

                    @Override
                    public boolean hasNext() {
                        return this.entryIterator.hasNext();
                    }

                    @Override
                    public K next() {
                        return this.entryIterator.next().getKey();
                    }

                    @Override
                    public void remove() {
                        this.entryIterator.remove();
                    }
                };
            }

            @Override
            public Object[] toArray() {
                return this.delegateSet.toArray();
            }

            @Override
            public Object[] toArray(Object[] a) {
                return this.delegateSet.toArray(a);
            }

            @Override
            public boolean add(K o) {
                return this.delegateSet.add(o);
            }

            @Override
            public boolean remove(Object o) {
                return (IndirectMap.this.remove(o) != null);
            }

            @Override
            public boolean containsAll(Collection<?> c) {
                return this.delegateSet.containsAll(c);
            }

            @Override
            public boolean addAll(Collection<? extends K> c) {
                return this.delegateSet.addAll(c);
            }

            @Override
            public boolean retainAll(Collection<?> c) {
                boolean result = false;
                Iterator<K> objects = IndirectMap.this.getDelegate().keySet().iterator();
                while (objects.hasNext()) {
                    K object = objects.next();
                    if (!c.contains(object)) {
                        V value = IndirectMap.this.getDelegate().get(object);
                        objects.remove();
                        IndirectMap.this.raiseRemoveChangeEvent(object, value);
                        result = true;
                    }
                }
                return result;
            }

            @Override
            public boolean removeAll(Collection<?> c) {
                boolean result = false;
                for (Iterator<?> cs = c.iterator(); cs.hasNext(); ) {
                    if (IndirectMap.this.remove(cs.next()) != null) {
                        result = true;
                    }
                }
                return result;
            }

            @Override
            public void clear() {
                IndirectMap.this.clear();
            }

            @Override
            public boolean equals(Object o) {
                return this.delegateSet.equals(o);
            }

            @Override
            public int hashCode() {
                return this.delegateSet.hashCode();
            }

            @Override
            public boolean removeIf(Predicate<? super K> filter) {
                boolean hasChanged = false;
                Iterator<K> objects = iterator();
                while (objects.hasNext()) {
                    if (filter.test(objects.next())) {
                        objects.remove();
                        hasChanged |= true;
                    }
                }
                return hasChanged;
            }

            @Override
            public Stream<K> stream() {
                return this.delegateSet.stream();
            }

            @Override
            public Stream<K> parallelStream() {
                return this.delegateSet.parallelStream();
            }

            @Override
            public void forEach(Consumer<? super K> action) {
                this.delegateSet.forEach(action);
            }

            @Override
            public Spliterator<K> spliterator() {
                return this.delegateSet.spliterator();
            }
        };

    }

    /**
     * @see java.util.Hashtable#put(java.lang.Object, java.lang.Object)
     */
    @Override
    public synchronized V put(K key, V value) {
        V oldValue = this.getDelegate().put(key, value);
        if (oldValue != null){
            raiseRemoveChangeEvent(key, oldValue);
        }
        raiseAddChangeEvent(key, value);
        return oldValue;
    }


    /**
     * @see java.util.Hashtable#putAll(java.util.Map)
     */
    @Override
    public synchronized void putAll(Map<? extends K,? extends V> t) {
        // Must trigger add events if tracked or uow.
        if (hasTrackedPropertyChangeListener()) {
            t.entrySet().stream().forEach((newEntry) -> {
                this.put(newEntry.getKey(), newEntry.getValue());
            });
        }else{
            this.getDelegate().putAll(t);
        }
    }

    @Override
    public synchronized V compute(K key, BiFunction<? super K,? super V,? extends V> remappingFunction) {
        // Must trigger add events if tracked or uow.
        if (hasTrackedPropertyChangeListener()) {
            V oldValue = get(key);
            V newValue = remappingFunction.apply(key, oldValue);
            if (oldValue != null ) {
               if (newValue != null) {
                  put(key, newValue);
                  return newValue;
               }
               remove(key);
            } else {
               if (newValue != null) {
                  put(key, newValue);
                  return newValue;
               }
            }
            return null;
        }
        return getDelegate().compute(key, remappingFunction);
    }

    @Override
    public synchronized V computeIfAbsent(K key, Function<? super K,? extends V> mappingFunction) {
        // Must trigger add events if tracked or uow.
        if (hasTrackedPropertyChangeListener()) {
            V oldValue = get(key);
            if (oldValue == null) {
                V newValue = mappingFunction.apply(key);
                if (newValue != null) {
                    put(key, newValue);
                }
                return newValue;
            }
            return oldValue;
        }
        return getDelegate().computeIfAbsent(key, mappingFunction);
    }

    @Override
    public synchronized V computeIfPresent(K key, BiFunction<? super K,? super V,? extends V> remappingFunction) {
        // Must trigger add events if tracked or uow.
        if (hasTrackedPropertyChangeListener()) {
            if (get(key) != null) {
                V oldValue = get(key);
                V newValue = remappingFunction.apply(key, oldValue);
                if (newValue != null) {
                    put(key, newValue);
                    return newValue;
                }
                remove(key);
            }
            return null;
        }
        return getDelegate().computeIfPresent(key, remappingFunction);
    }

    @Override
    public synchronized void forEach(BiConsumer<? super K,? super V> action) {
        getDelegate().forEach(action);
    }

    @Override
    public synchronized V getOrDefault(Object key, V defaultValue) {
        return getDelegate().getOrDefault(key, defaultValue);
    }

    @Override
    public synchronized V merge(K key, V value, BiFunction<? super V,? super V,? extends V> remappingFunction) {
        // Must trigger add events if tracked or uow.
        if (hasTrackedPropertyChangeListener()) {
            V oldValue = get(key);
            V newValue = (oldValue == null) ? value : remappingFunction.apply(oldValue, value);
            if (newValue == null) {
                remove(key);
            } else {
                put(key, newValue);
            }
            return newValue;
        }
        return getDelegate().merge(key, value, remappingFunction);
    }

    @Override
    public synchronized V putIfAbsent(K key, V value) {
        // Must trigger add events if tracked or uow.
        if (hasTrackedPropertyChangeListener()) {
            V current = getDelegate().get(key);
            if (current == null) {
                V v = getDelegate().put(key, value);
                raiseAddChangeEvent(key, value);
                return v;
            }
            return current;
        }
        return getDelegate().putIfAbsent(key, value);
    }

    @Override
    public synchronized boolean remove(Object key, Object value) {
        // Must trigger add events if tracked or uow.
        if (hasTrackedPropertyChangeListener()) {
            Map<K, V> del = getDelegate();
            if (del.containsKey(key) && Objects.equals(del.get(key), value)) {
                // The argument can be another object that is equal to the removed value.
                raiseRemoveChangeEvent(key, del.remove(key));
                return true;
            }
            return false;
        }
        return getDelegate().remove(key, value);
    }

    @Override
    public synchronized V replace(K key, V value) {
        // Must trigger add events if tracked or uow.
        if (hasTrackedPropertyChangeListener()) {
            Map<K, V> del = getDelegate();
            if (del.containsKey(key)) {
                return put(key, value);
            }
            return null;
        }
        return getDelegate().replace(key, value);
    }

    @Override
    public synchronized boolean replace(K key, V oldValue, V newValue) {
        // Must trigger add events if tracked or uow.
        if (hasTrackedPropertyChangeListener()) {
            Map<K, V> del = getDelegate();
            if (del.containsKey(key) && Objects.equals(del.get(key), oldValue)) {
                put(key, newValue);
                return true;
            }
            return false;
        }
        return getDelegate().replace(key, oldValue, newValue);
    }

    @Override
    public synchronized void replaceAll(BiFunction<? super K,? super V,? extends V> function) {
        // Must trigger add events if tracked or uow.
        if (hasTrackedPropertyChangeListener()) {
            getDelegate().entrySet().stream().forEach((entry) -> {
                K key = entry.getKey();
                V oldValue = entry.getValue();
                entry.setValue(function.apply(key, entry.getValue()));
                raiseRemoveChangeEvent(key, oldValue);
                raiseAddChangeEvent(key, entry.getValue());
            });
            return;
        }
        getDelegate().replaceAll(function);
    }

    /**
     * @see java.util.Hashtable#rehash()
     */
    @Override
    protected void rehash() {
        throw new InternalError("unsupported");
    }

    /**
     * Raise the add change event and relationship maintainence.
     */
    protected void raiseAddChangeEvent(Object key, Object value) {
        if (hasTrackedPropertyChangeListener()) {
            _persistence_getPropertyChangeListener().propertyChange(new MapChangeEvent(this, getTrackedAttributeName(), this, key, value, CollectionChangeEvent.ADD, true));
            raiseChangeEventForOtherUses(key, value, CollectionChangeEvent.ADD);
        }
        // this is where relationship maintenance would go
    }

    /**
     * Raise the remove change event.
     */
    protected void raiseRemoveChangeEvent(Object key, Object value) {
        if (hasTrackedPropertyChangeListener()) {
            _persistence_getPropertyChangeListener().propertyChange(new MapChangeEvent(this, getTrackedAttributeName(), this, key, value, CollectionChangeEvent.REMOVE, true));
            raiseChangeEventForOtherUses(key, value, CollectionChangeEvent.REMOVE);
        }
        // this is where relationship maintenance would go
    }

    /**
     * The map has only one listener. If it is used in several attributes or entities, raise the event for the others too,
     * unless a nested map does it.
     */
    private void raiseChangeEventForOtherUses(Object key, Object value, int changeType) {
        if (this.otherUses == null) {
            return;
        }
        for (OtherUse use : this.otherUses) {
            if (!isReportedFor(use) && use.listener().isAttributeValue(use.attributeName(), this)) {
                use.listener().propertyChange(new MapChangeEvent(this, use.attributeName(), this, key, value, changeType, true));
            }
        }
    }

    /** Return true if this map or a nested one has the listener and the name of the attribute. */
    private boolean isReportedFor(OtherUse use) {
        return this.changeListener == use.listener() && Objects.equals(this.attributeName, use.attributeName())
                || getDelegate() instanceof IndirectMap<K, V> nested && nested.isReportedFor(use);
    }

    /** Remember the current attribute before the map gets another one. */
    private void addOtherUse() {
        if (this.changeListener instanceof AttributeChangeListener listener) {
            OtherUse use = new OtherUse(listener, this.attributeName);
            if (this.otherUses == null) {
                this.otherUses = new ArrayList<>(2);
            } else {
                this.otherUses.removeIf(other -> other.equals(use) || !other.listener().isAttributeValue(other.attributeName(), this));
            }
            this.otherUses.add(use);
        }
    }

    private record OtherUse(AttributeChangeListener listener, String attributeName) {
    }

    /**
     * Report an entry removal or replacement to this map and any delegates nested since iteration
     * began. Hashtable disallows null values, so a null new value denotes removal.
     */
    private void raiseIteratorChangeEvents(Hashtable<K, V> iterated, K key, V oldValue, V newValue) {
        raiseEntryChangeEvents(key, oldValue, newValue);
        if (getDelegate() == iterated) {
            return;
        }
        List<IndirectMap<K, V>> nestedMaps = new ArrayList<>();
        Hashtable<K, V> current = getDelegate();
        while (current != iterated && current instanceof IndirectMap<K, V> nested) {
            nestedMaps.add(nested);
            current = nested.getDelegate();
        }
        // It is a different map after a refresh.
        if (current == iterated) {
            nestedMaps.forEach(nested -> nested.raiseEntryChangeEvents(key, oldValue, newValue));
        }
    }

    private void raiseEntryChangeEvents(K key, V oldValue, V newValue) {
        raiseRemoveChangeEvent(key, oldValue);
        if (newValue != null) {
            raiseAddChangeEvent(key, newValue);
        }
    }

    /**
     * @see java.util.Hashtable#remove(java.lang.Object)
     */
    @Override
    public synchronized V remove(Object key) {
        V value = this.getDelegate().remove(key);
        if (value != null){
            raiseRemoveChangeEvent(key, value);
        }
        return value;
    }

    /**
     * INTERNAL:
     * Set the mapping attribute name, used to raise change events.
     * This is required if the change listener is set.
     */
    @Override
     public void setTrackedAttributeName(String attributeName) {
         if (this.delegate != null && this.changeListener != null && !Objects.equals(this.attributeName, attributeName)
                 && getValueHolder().getValue() instanceof IndirectMap) {
             // Get the delegate again, the nested map reports the changes of another attribute.
             this.delegate = null;
         }
         if (!Objects.equals(this.attributeName, attributeName)) {
             addOtherUse();
         }
         this.attributeName = attributeName;
     }

    /**
     * INTERNAL:
     * Set the property change listener for change tracking.
     */
    @Override
     public void _persistence_setPropertyChangeListener(PropertyChangeListener changeListener) {
         if (this.delegate != null && this.changeListener != changeListener && getValueHolder().getValue() instanceof IndirectMap) {
             // Get the delegate again, it depends on the listeners if the nested map has to be unwrapped.
             this.delegate = null;
         }
         if (changeListener == null) {
             this.otherUses = null;
         } else if (this.changeListener != changeListener) {
             addOtherUse();
         }
         this.changeListener = changeListener;
     }

    /**
     * INTERNAL:
     * Set the value holder.
     */
    @Override
    public void setValueHolder(ValueHolderInterface<Map<K, V>> valueHolder) {
        this.delegate = null;
        this.valueHolder = valueHolder;
    }

    /**
     * @see java.util.Hashtable#size()
     */
    @Override
    public int size() {
        return this.getDelegate().size();
    }

    /**
     * INTERNAL
     * Set whether this collection should attempt do deal with adds and removes without retrieving the
     * collection from the dB
     */
    @Override
    public void setUseLazyInstantiation(boolean useLazyInstantiation){
    }

    /**
     * INTERNAL:
     * Return the elements that have been removed before instantiation.
     */
    @Override
    public Collection<Map.Entry<K, V>> getRemovedElements() {
        return null;
    }

    /**
     * INTERNAL:
     * Return the elements that have been added before instantiation.
     */
    @Override
    public Collection<Map.Entry<K, V>> getAddedElements() {
        return null;
    }

    /**
     * INTERNAL:
     * Return if any elements that have been added or removed before instantiation.
     */
    @Override
    public boolean hasDeferredChanges() {
        return false;
    }

    /**
     * PUBLIC:
     * Use the Hashtable.toString(); but wrap it with braces to indicate
     * there is a bit of indirection.
     * Don't allow this method to trigger a database read.
     * @see java.util.Hashtable#toString()
     */
    @Override
    public String toString() {
        if (ValueHolderInterface.shouldToStringInstantiate) {
            return this.getDelegate().toString();
        }
        if (this.isInstantiated()) {
            return "{" + this.getDelegate().toString() + "}";
        } else {
            return "{" + getClass().getSimpleName() + ": not instantiated}";
        }
    }

    /**
     * @see java.util.Hashtable#values()
     */
    @Override
    public Collection<V> values() {
        return new Collection<>() {
            protected Collection<V> delegateCollection = IndirectMap.this.getDelegate().values();

            @Override
            public int size() {
                return delegateCollection.size();
            }

            @Override
            public boolean isEmpty() {
                return delegateCollection.isEmpty();
            }

            @Override
            public boolean contains(Object o) {
                return delegateCollection.contains(o);
            }

            @Override
            public Iterator<V> iterator() {
                return new Iterator<>() {
                    // The entries have the key of the removed value, several keys can have an equal value.
                    final Iterator<Map.Entry<K, V>> entryIterator = IndirectMap.this.entrySet().iterator();

                    @Override
                    public boolean hasNext() {
                        return this.entryIterator.hasNext();
                    }

                    @Override
                    public V next() {
                        return this.entryIterator.next().getValue();
                    }

                    @Override
                    public void remove() {
                        this.entryIterator.remove();
                    }
                };
            }

            @Override
            public Object[] toArray() {
                return this.delegateCollection.toArray();
            }

            @Override
            public <T> T[] toArray(T[] a) {
                return this.delegateCollection.toArray(a);
            }

            @Override
            public boolean add(V o) {
                return this.delegateCollection.add(o);
            }

            @Override
            public boolean remove(Object o) {
                for (Iterator<Map.Entry<K, V>> entryIt = IndirectMap.this.getDelegate().entrySet().iterator(); entryIt.hasNext(); ) {
                    Map.Entry<K, V> entry = entryIt.next();
                    if (entry.getValue().equals(o)) {
                        IndirectMap.this.raiseRemoveChangeEvent(entry.getKey(), entry.getValue());
                        entryIt.remove();
                        return true;
                    }
                }
                return false;
            }

            @Override
            public boolean containsAll(Collection<?> c) {
                return this.delegateCollection.containsAll(c);
            }

            @Override
            public boolean addAll(Collection<? extends V> c) {
                return this.delegateCollection.addAll(c);
            }

            @Override
            public boolean removeAll(Collection<?> c) {
                return removeIf(c::contains);
            }

            @Override
            public boolean retainAll(Collection<?> c) {
                boolean result = false;
                for (Iterator<Map.Entry<K, V>> iterator = IndirectMap.this.entrySet().iterator(); iterator.hasNext(); ) {
                    Map.Entry<K, V> entry = iterator.next();
                    if (!c.contains(entry.getValue())) {
                        iterator.remove();
                        result = true;
                    }
                }
                return result;
            }

            @Override
            public void clear() {
                IndirectMap.this.clear();
            }

            @Override
            public boolean equals(Object o) {
                return this.delegateCollection.equals(o);
            }

            @Override
            public int hashCode() {
                return this.delegateCollection.hashCode();
            }

            @Override
            public void forEach(Consumer<? super V> action) {
                this.delegateCollection.forEach(action);
            }

            @Override
            public boolean removeIf(Predicate<? super V> filter) {
                boolean hasChanged = false;
                Iterator<V> objects = iterator();
                while (objects.hasNext()) {
                    if (filter.test(objects.next())) {
                        objects.remove();
                        hasChanged |= true;
                    }
                }
                return hasChanged;
            }

            @Override
            public Spliterator<V> spliterator() {
                return this.delegateCollection.spliterator();
            }

            @Override
            public Stream<V> stream() {
                return this.delegateCollection.stream();
            }

            @Override
            public Stream<V> parallelStream() {
                return this.delegateCollection.parallelStream();
            }
        };
    }
}
