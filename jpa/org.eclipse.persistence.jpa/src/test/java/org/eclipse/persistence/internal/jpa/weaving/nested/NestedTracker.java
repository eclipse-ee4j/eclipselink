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
package org.eclipse.persistence.internal.jpa.weaving.nested;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Transient;

import org.eclipse.persistence.descriptors.changetracking.ChangeTracker;

/**
 * Tracks its changes itself, so it is not woven for that.
 */
@Entity
public class NestedTracker implements ChangeTracker {

    @Id
    private long id;
    private String name;
    @Transient
    private PropertyChangeListener listener;

    @Override
    public PropertyChangeListener _persistence_getPropertyChangeListener() {
        return listener;
    }

    @Override
    public void _persistence_setPropertyChangeListener(PropertyChangeListener listener) {
        this.listener = listener;
    }

    public void setName(String name) {
        listener.propertyChange(new PropertyChangeEvent(this, "name", this.name, name));
        this.name = name;
    }

    public static class Access {

        public static void setName(NestedTracker entity, String value) {
            entity.name = value;
        }
    }
}
