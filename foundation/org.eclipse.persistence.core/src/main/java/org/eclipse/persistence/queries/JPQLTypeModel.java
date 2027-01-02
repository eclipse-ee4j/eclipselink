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

package org.eclipse.persistence.queries;

import java.util.List;

/**
 * This interface gives a {@link JPAQueryBuilder} the information about the classes of a persistence unit it needs to
 * find the type of the results of a query without a session. The classes may not be compiled yet, so they are identified
 * by their names.
 *
 * @see JPAQueryBuilder#getResultTypeName(CharSequence, JPQLTypeModel)
 */
public interface JPQLTypeModel {

    /**
     * Returns the class of an entity.
     *
     * @param entityName The name of the entity
     * @return The name of its class, or <code>null</code> if there is no such entity
     */
    String getEntityClassName(String entityName);

    /**
     * Returns an attribute of an entity, embeddable or mapped superclass, which can be an inherited one.
     *
     * @param className The name of the class
     * @param name The name of the attribute
     * @return The attribute, or <code>null</code> if there is no such attribute
     */
    Attribute getAttribute(String className, String name);

    /**
     * Returns the attribute which is the identifier of an entity.
     *
     * @param className The name of the class
     * @return The attribute, or <code>null</code> if there is none or if the identifier has several attributes
     */
    Attribute getIdAttribute(String className);

    /**
     * Returns the attribute which is the version of an entity.
     *
     * @param className The name of the class
     * @return The attribute, or <code>null</code> if there is none
     */
    Attribute getVersionAttribute(String className);

    /**
     * Returns whether there is a class with the given name.
     *
     * @param className The name of the class
     * @return <code>true</code> if the class exists; <code>false</code> otherwise
     */
    boolean isClass(String className);

    /**
     * An attribute of an entity, embeddable or mapped superclass.
     *
     * @param type The name of its class, for example <code>int</code>, <code>byte[]</code> or <code>java.util.List</code>
     * @param typeArguments The names of the classes of the elements of a collection, or of the keys and values of a map;
     * empty for an attribute with a single value
     */
    record Attribute(String type, List<String> typeArguments) {
    }
}
