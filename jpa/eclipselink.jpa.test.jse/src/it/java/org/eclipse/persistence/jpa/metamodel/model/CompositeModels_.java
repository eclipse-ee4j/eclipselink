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
import jakarta.persistence.metamodel.ListAttribute;
import jakarta.persistence.metamodel.MappedSuperclassType;
import jakarta.persistence.metamodel.SingularAttribute;
import jakarta.persistence.metamodel.StaticMetamodel;

public abstract class CompositeModels_ {

    @StaticMetamodel(CompositeModels.Named.class)
    public abstract static class Named_ {
        public static volatile MappedSuperclassType<CompositeModels.Named> class_;
        public static volatile SingularAttribute<CompositeModels.Named, Integer> id;
        public static volatile SingularAttribute<CompositeModels.Named, String> name;
    }

    @StaticMetamodel(CompositeModels.Country.class)
    public abstract static class Country_ extends Named_ {
        public static volatile EntityType<CompositeModels.Country> class_;
        public static volatile SingularAttribute<CompositeModels.Country, CompositeModels.Area> area;
        public static volatile ListAttribute<CompositeModels.Country, String> languages;
        public static volatile SingularAttribute<CompositeModels.Country, CompositeModels.City> capital;
    }

    @StaticMetamodel(CompositeModels.Area.class)
    public abstract static class Area_ {
        public static volatile EmbeddableType<CompositeModels.Area> class_;
        public static volatile SingularAttribute<CompositeModels.Area, Integer> land;
        public static volatile SingularAttribute<CompositeModels.Area, Integer> water;
    }

    @StaticMetamodel(CompositeModels.City.class)
    public abstract static class City_ extends Named_ {
        public static volatile EntityType<CompositeModels.City> class_;
        public static volatile SingularAttribute<CompositeModels.City, Integer> inhabitants;
    }

    /** Not the default name: found because the member lists this class. */
    @StaticMetamodel(CompositeStreet.class)
    public abstract static class StreetFields {
        public static volatile EntityType<CompositeStreet> class_;
        public static volatile SingularAttribute<CompositeStreet, Integer> city;
        public static volatile SingularAttribute<CompositeStreet, Integer> number;
    }

    /** A second metamodel class of the shared superclass, found only if a member lists it. */
    @StaticMetamodel(CompositeModels.Named.class)
    public abstract static class NamedFields {
        public static volatile SingularAttribute<CompositeModels.Named, String> name;
    }
}
