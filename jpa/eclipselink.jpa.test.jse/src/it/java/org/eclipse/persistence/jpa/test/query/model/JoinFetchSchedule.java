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

// Contributors:
//     12/26/2026: Doug Clarke
//       - #3295: Batch reads of a target that two entries of one source share, from the review of #3335 by Robert Patrick
//         (developed with AI assistance)
package org.eclipse.persistence.jpa.test.query.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.JoinFetch;
import org.eclipse.persistence.annotations.JoinFetchType;

/**
 * A schedule whose many-to-many collections reach courses that fetch join only their teacher, a to-one. Two map keys
 * point to the same course, and a list can hold a course twice. Lectures fetch join their lecturer, a to-one whose
 * own badges are fetch joined, so their rows repeat although the lecture fetch joins no collection itself.
 */
@Entity(name = "JoinFetchSchedule")
@Table(name = "JF_SCHED")
public class JoinFetchSchedule {

    @Id
    private long id;

    @ManyToMany
    @JoinTable(name = "JF_SCHED_SLOT", joinColumns = @JoinColumn(name = "SCHED_ID"),
            inverseJoinColumns = @JoinColumn(name = "COURSE_ID"))
    @MapKeyColumn(name = "WEEKDAY")
    private Map<String, Course> slots = new HashMap<>();

    @ManyToMany
    @JoinTable(name = "JF_SCHED_COVER", joinColumns = @JoinColumn(name = "SCHED_ID"),
            inverseJoinColumns = @JoinColumn(name = "COURSE_ID"))
    @MapKeyJoinColumn(name = "COVER_ID")
    private Map<Teacher, Course> cover = new HashMap<>();

    @ManyToMany
    @JoinTable(name = "JF_SCHED_LESSON", joinColumns = @JoinColumn(name = "SCHED_ID"),
            inverseJoinColumns = @JoinColumn(name = "COURSE_ID"))
    @MapKeyColumn(name = "LESSON_DAY")
    @JoinFetch(JoinFetchType.OUTER)
    private Map<String, Course> lessons = new HashMap<>();

    /** The test removes the primary key of this join table, so that the list can hold a course more than once. */
    @ManyToMany
    @JoinTable(name = "JF_SCHED_COURSE", joinColumns = @JoinColumn(name = "SCHED_ID"),
            inverseJoinColumns = @JoinColumn(name = "COURSE_ID"))
    private List<Course> courses = new ArrayList<>();

    @ManyToMany
    @JoinTable(name = "JF_SCHED_TALK", joinColumns = @JoinColumn(name = "SCHED_ID"),
            inverseJoinColumns = @JoinColumn(name = "LECTURE_ID"))
    private List<Lecture> talks = new ArrayList<>();

    @ManyToMany
    @JoinTable(name = "JF_SCHED_AGENDA", joinColumns = @JoinColumn(name = "SCHED_ID"),
            inverseJoinColumns = @JoinColumn(name = "LECTURE_ID"))
    @OrderColumn(name = "AGENDA_POS")
    private List<Lecture> agenda = new ArrayList<>();

    @ManyToMany
    @JoinTable(name = "JF_SCHED_SEMINAR", joinColumns = @JoinColumn(name = "SCHED_ID"),
            inverseJoinColumns = @JoinColumn(name = "LECTURE_ID"))
    private Set<Lecture> seminars = new HashSet<>();

    @ManyToMany
    @JoinTable(name = "JF_SCHED_ROOM", joinColumns = @JoinColumn(name = "SCHED_ID"),
            inverseJoinColumns = @JoinColumn(name = "LECTURE_ID"))
    @MapKeyColumn(name = "ROOM")
    private Map<String, Lecture> rooms = new HashMap<>();

    public JoinFetchSchedule() {
    }

    public JoinFetchSchedule(long id) {
        this.id = id;
    }

    public long getId() {
        return id;
    }

    public Map<String, Course> getSlots() {
        return slots;
    }

    public Map<Teacher, Course> getCover() {
        return cover;
    }

    public Map<String, Course> getLessons() {
        return lessons;
    }

    public List<Course> getCourses() {
        return courses;
    }

    public List<Lecture> getTalks() {
        return talks;
    }

    public List<Lecture> getAgenda() {
        return agenda;
    }

    public Set<Lecture> getSeminars() {
        return seminars;
    }

    public Map<String, Lecture> getRooms() {
        return rooms;
    }

    @Entity(name = "SchedTeacher")
    @Table(name = "JF_SCHED_TEACHER")
    public static class Teacher {

        @Id
        private long id;

        public Teacher() {
        }

        public Teacher(long id) {
            this.id = id;
        }

        public long getId() {
            return id;
        }
    }

    /** Fetch joins only a to-one. */
    @Entity(name = "SchedCourse")
    @Table(name = "JF_SCHED_COURSE_T")
    public static class Course {

        @Id
        private long id;

        @ManyToOne
        @JoinFetch(JoinFetchType.OUTER)
        private Teacher teacher;

        public Course() {
        }

        public Course(long id, Teacher teacher) {
            this.id = id;
            this.teacher = teacher;
        }

        public long getId() {
            return id;
        }

        public Teacher getTeacher() {
            return teacher;
        }
    }

    @Entity(name = "SchedBadge")
    @Table(name = "JF_SCHED_BADGE")
    public static class Badge {

        @Id
        private long id;

        public Badge() {
        }

        public Badge(long id) {
            this.id = id;
        }

        public long getId() {
            return id;
        }
    }

    /** Fetch joins its badges, so a lecture that fetch joins its lecturer has one row for each badge. */
    @Entity(name = "SchedLecturer")
    @Table(name = "JF_SCHED_LECTURER")
    public static class Lecturer {

        @Id
        private long id;

        @OneToMany
        @JoinColumn(name = "LECTURER_ID")
        @OrderColumn(name = "BADGE_POS")
        @JoinFetch(JoinFetchType.OUTER)
        private List<Badge> badges = new ArrayList<>();

        public Lecturer() {
        }

        public Lecturer(long id) {
            this.id = id;
        }

        public long getId() {
            return id;
        }

        public List<Badge> getBadges() {
            return badges;
        }
    }

    /** Fetch joins only a to-one, whose target fetch joins a collection. */
    @Entity(name = "SchedLecture")
    @Table(name = "JF_SCHED_LECTURE")
    public static class Lecture {

        @Id
        private long id;

        @ManyToOne
        @JoinFetch(JoinFetchType.OUTER)
        private Lecturer lecturer;

        public Lecture() {
        }

        public Lecture(long id, Lecturer lecturer) {
            this.id = id;
            this.lecturer = lecturer;
        }

        public long getId() {
            return id;
        }

        public Lecturer getLecturer() {
            return lecturer;
        }
    }
}
