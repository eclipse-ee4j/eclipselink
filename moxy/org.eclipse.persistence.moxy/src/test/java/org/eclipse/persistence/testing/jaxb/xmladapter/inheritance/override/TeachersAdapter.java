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
package org.eclipse.persistence.testing.jaxb.xmladapter.inheritance.override;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import jakarta.xml.bind.annotation.XmlAttribute;
import jakarta.xml.bind.annotation.adapters.XmlAdapter;

public class TeachersAdapter extends XmlAdapter<TeachersAdapter.Teachers, Set<Teacher>> {

    public static class Teachers {
        public List<AdaptedTeacher> teacher = new ArrayList<>();
    }

    public static class AdaptedTeacher {
        @XmlAttribute
        public String name;
    }

    @Override
    public Set<Teacher> unmarshal(Teachers adapted) {
        Set<Teacher> teachers = new LinkedHashSet<>();
        for (AdaptedTeacher next : adapted.teacher) {
            teachers.add(new NamedTeacher(next.name));
        }
        return teachers;
    }

    @Override
    public Teachers marshal(Set<Teacher> teachers) {
        if (teachers == null) {
            return null;
        }
        Teachers adapted = new Teachers();
        for (Teacher next : teachers) {
            AdaptedTeacher teacher = new AdaptedTeacher();
            teacher.name = next.getName();
            adapted.teacher.add(teacher);
        }
        return adapted;
    }
}
