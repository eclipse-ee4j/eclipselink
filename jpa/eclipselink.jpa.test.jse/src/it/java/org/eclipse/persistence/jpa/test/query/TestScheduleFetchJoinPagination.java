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
package org.eclipse.persistence.jpa.test.query;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchSchedule;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchSchedule.Badge;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchSchedule.Course;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchSchedule.Lecture;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchSchedule.Lecturer;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchSchedule.Teacher;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Batch reads through a relation table whose targets fetch join a to-one (#3295). Two map keys of one schedule point to
 * the same course, and a list holds a course twice, so the rows of one target repeat with different entries, and each
 * entry must be kept. Lectures fetch join a lecturer that fetch joins its badges, so their rows repeat for one entry,
 * and the repeats must not become entries. From the review of #3335 by Robert Patrick.
 */
@RunWith(EmfRunner.class)
public class TestScheduleFetchJoinPagination {

    private static final String[] BATCHED = { "slots", "cover", "lessons", "courses", "talks", "agenda", "seminars", "rooms" };

    @Emf(createTables = DDLGen.DROP_CREATE, classes = { JoinFetchSchedule.class, Teacher.class, Course.class, Badge.class,
            Lecturer.class, Lecture.class })
    private EntityManagerFactory emf;

    /**
     * Schedule 1 has course 7 on Monday and Tuesday, for teachers 5 and 6, and twice in its list; lecture 1 is in rooms
     * A and B. Schedule 2 has one entry for each target. Schedule 3 has nothing.
     */
    @Before
    public void persistSchedules() throws SQLException {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            if (em.createQuery("SELECT COUNT(s) FROM JoinFetchSchedule s", Long.class).getSingleResult() == 0) {
                TestShapesFetchJoinPagination.dropPrimaryKey(em.unwrap(Connection.class), "JF_SCHED_COURSE", "SCHED_ID", "COURSE_ID");
                Teacher t5 = new Teacher(5);
                Teacher t6 = new Teacher(6);
                Course c7 = new Course(7, t5);
                Course c9 = new Course(9, t6);
                Lecturer lecturer = new Lecturer(3);
                lecturer.getBadges().addAll(List.of(new Badge(32), new Badge(31)));
                Lecture l1 = new Lecture(1, lecturer);
                Lecture l2 = new Lecture(2, lecturer);
                for (Object target : List.of(t5, t6, c7, c9, lecturer.getBadges().get(0), lecturer.getBadges().get(1), lecturer, l1, l2)) {
                    em.persist(target);
                }

                JoinFetchSchedule s1 = new JoinFetchSchedule(1);
                s1.getSlots().putAll(Map.of("Monday", c7, "Tuesday", c7));
                s1.getCover().putAll(Map.of(t5, c7, t6, c7));
                s1.getLessons().putAll(Map.of("Monday", c7, "Tuesday", c7));
                s1.getCourses().addAll(List.of(c7, c7));
                s1.getTalks().addAll(List.of(l1, l2));
                s1.getAgenda().addAll(List.of(l2, l1));
                s1.getSeminars().addAll(List.of(l1, l2));
                s1.getRooms().putAll(Map.of("A", l1, "B", l1, "C", l2));

                JoinFetchSchedule s2 = new JoinFetchSchedule(2);
                s2.getSlots().putAll(Map.of("Monday", c9, "Wednesday", c7));
                s2.getCover().put(t5, c9);
                s2.getLessons().put("Wednesday", c7);
                s2.getCourses().addAll(List.of(c9, c7));
                s2.getTalks().add(l1);
                s2.getAgenda().addAll(List.of(l1, l2));
                s2.getSeminars().add(l2);
                s2.getRooms().put("A", l2);

                for (JoinFetchSchedule schedule : List.of(s1, s2, new JoinFetchSchedule(3))) {
                    em.persist(schedule);
                }
            }
            em.getTransaction().commit();
        }
    }

    @Test
    public void testLazyRead() {
        check("lazy", 1, 0, query -> { });
    }

    @Test
    public void testBatchHint() {
        for (String type : new String[] { "JOIN", "EXISTS", "IN" }) {
            for (int max : new int[] { 1, 2, 100, 0 }) {
                check("batch " + type + ", page " + max, 1, max, query -> {
                    query.setHint(QueryHints.BATCH_TYPE, type);
                    for (String attribute : BATCHED) {
                        query.setHint(QueryHints.BATCH, "s." + attribute);
                    }
                    if (max > 0) {
                        query.setMaxResults(max);
                    }
                });
            }
        }
    }

    /** A page reads the mapped fetch join of the lessons in a batch. */
    @Test
    public void testMappedFetchJoin() {
        for (int max : new int[] { 1, 2, 100, 0 }) {
            for (boolean readOnly : new boolean[] { false, true }) {
                check("page " + max + ", read-only " + readOnly, 1, max, query -> {
                    query.setHint(QueryHints.READ_ONLY, readOnly);
                    if (max > 0) {
                        query.setMaxResults(max);
                    }
                });
            }
        }
        check("first 1", 2, 2, query -> query.setFirstResult(1).setMaxResults(2));
    }

    private void check(String context, int first, int max, Consumer<TypedQuery<JoinFetchSchedule>> configure) {
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            TypedQuery<JoinFetchSchedule> query = em.createQuery("SELECT s FROM JoinFetchSchedule s ORDER BY s.id", JoinFetchSchedule.class);
            configure.accept(query);
            List<JoinFetchSchedule> schedules = query.getResultList();
            int last = max == 0 ? 3 : Math.min(3, first + max - 1);
            List<Long> expectedIds = new ArrayList<>();
            for (long id = first; id <= last; id++) {
                expectedIds.add(id);
            }
            assertEquals(context + ": schedules", expectedIds, schedules.stream().map(JoinFetchSchedule::getId).collect(Collectors.toList()));
            List<String> errors = new ArrayList<>();
            for (JoinFetchSchedule schedule : schedules) {
                String at = context + ", schedule " + schedule.getId();
                long id = schedule.getId();
                expect(errors, at + ": slots", id == 1 ? Map.of("Monday", 7L, "Tuesday", 7L) : id == 2 ? Map.of("Monday", 9L, "Wednesday", 7L) : Map.of(),
                        courseIds(schedule.getSlots()));
                expect(errors, at + ": cover", id == 1 ? Map.of(5L, 7L, 6L, 7L) : id == 2 ? Map.of(5L, 9L) : Map.of(),
                        schedule.getCover().entrySet().stream().collect(Collectors.toMap(entry -> entry.getKey().getId(), entry -> entry.getValue().getId())));
                Map<String, Long> lessons = id == 1 ? Map.of("Monday", 7L, "Tuesday", 7L) : id == 2 ? Map.of("Wednesday", 7L) : Map.of();
                if (max > 0) {
                    expect(errors, at + ": lessons", lessons, courseIds(schedule.getLessons()));
                } else if (!lessons.entrySet().containsAll(courseIds(schedule.getLessons()).entrySet()) || schedule.getLessons().isEmpty() != lessons.isEmpty()) {
                    // An unpaged fetch join can drop an entry whose target repeats (#3324).
                    errors.add(at + ": lessons: expected entries of " + lessons + " but was " + courseIds(schedule.getLessons()));
                }
                expect(errors, at + ": courses", id == 1 ? List.of(7L, 7L) : id == 2 ? List.of(7L, 9L) : List.of(),
                        schedule.getCourses().stream().map(Course::getId).sorted().collect(Collectors.toList()));
                expect(errors, at + ": talks", id == 1 ? List.of(1L, 2L) : id == 2 ? List.of(1L) : List.of(),
                        schedule.getTalks().stream().map(Lecture::getId).sorted().collect(Collectors.toList()));
                expect(errors, at + ": agenda", id == 1 ? List.of(2L, 1L) : id == 2 ? List.of(1L, 2L) : List.of(),
                        schedule.getAgenda().stream().map(Lecture::getId).collect(Collectors.toList()));
                expect(errors, at + ": seminars", id == 1 ? List.of(1L, 2L) : id == 2 ? List.of(2L) : List.of(),
                        schedule.getSeminars().stream().map(Lecture::getId).sorted().collect(Collectors.toList()));
                expect(errors, at + ": rooms", id == 1 ? Map.of("A", 1L, "B", 1L, "C", 2L) : id == 2 ? Map.of("A", 2L) : Map.of(),
                        schedule.getRooms().entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().getId())));
                for (Course course : schedule.getSlots().values()) {
                    expect(errors, at + ": teacher of course " + course.getId(), course.getId() == 7 ? 5L : 6L, course.getTeacher().getId());
                }
                List<Lecture> lectures = new ArrayList<>(schedule.getTalks());
                lectures.addAll(schedule.getAgenda());
                lectures.addAll(schedule.getSeminars());
                lectures.addAll(schedule.getRooms().values());
                for (Lecture lecture : lectures) {
                    expect(errors, at + ": badges of lecture " + lecture.getId(), List.of(32L, 31L),
                            lecture.getLecturer().getBadges().stream().map(Badge::getId).collect(Collectors.toList()));
                }
            }
            if (!errors.isEmpty()) {
                fail(errors.size() + " mismatches:\n  " + String.join("\n  ", errors));
            }
        }
    }

    private static Map<String, Long> courseIds(Map<String, Course> courses) {
        return courses.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().getId()));
    }

    private static void expect(List<String> errors, String what, Object expected, Object actual) {
        if (!expected.equals(actual)) {
            errors.add(what + ": expected " + expected + " but was " + actual);
        }
    }
}
