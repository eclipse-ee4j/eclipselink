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
package org.eclipse.persistence.jpa.metamodel.model;

import jakarta.persistence.metamodel.EmbeddableType;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.MappedSuperclassType;
import jakarta.persistence.metamodel.NumericAttribute;
import jakarta.persistence.metamodel.SingularAttribute;
import jakarta.persistence.metamodel.StaticMetamodel;
import jakarta.persistence.metamodel.TextAttribute;

/** The same as the annotation processor generates for {@link NestedModels}, which is not a managed class. */
public class NestedModels_ {

    public static final Class<?> LINE = Order_.Line_.class;

    @StaticMetamodel(NestedModels.Base.class)
    public static class Base_ {
        public static volatile MappedSuperclassType<NestedModels.Base> class_;
        public static volatile NumericAttribute<NestedModels.Base, Integer> id;
    }

    @StaticMetamodel(NestedModels.Address.class)
    public static class Address_ {
        public static volatile EmbeddableType<NestedModels.Address> class_;
        public static volatile TextAttribute<NestedModels.Address> street;
    }

    @StaticMetamodel(NestedModels.Order.class)
    public static class Order_ extends Base_ {
        public static volatile EntityType<NestedModels.Order> class_;
        public static volatile SingularAttribute<NestedModels.Order, NestedModels.Address> address;
        public static volatile SingularAttribute<NestedModels.Order, NestedModels.Order.My$Part> part;
        // The type is private.
        public static volatile SingularAttribute<NestedModels.Order, ? extends Object> state;

        // Not public, like the entity.
        @StaticMetamodel(NestedModels.Order.Line.class)
        static class Line_ {
            public static volatile EntityType<NestedModels.Order.Line> class_;
            public static volatile NumericAttribute<NestedModels.Order.Line, Integer> id;
            public static volatile TextAttribute<NestedModels.Order.Line> text;
        }

        @StaticMetamodel(NestedModels.Order.My$Part.class)
        public static class My$Part_ {
            public static volatile EmbeddableType<NestedModels.Order.My$Part> class_;
            public static volatile TextAttribute<NestedModels.Order.My$Part> part;
        }
    }
}
