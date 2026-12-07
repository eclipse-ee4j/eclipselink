/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0, or the Eclipse Distribution License
 * v. 1.0 which is available at http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.jpa.test.query.methodnative;

import java.util.Optional;

import jakarta.data.page.CursoredPage;
import jakarta.data.page.PageRequest;
import jakarta.data.repository.BasicRepository;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import jakarta.persistence.query.JakartaQuery;
import jakarta.persistence.query.NativeQuery;

@Repository
public interface MethodQueryRepository extends BasicRepository<MethodNativeBook, Integer>, BookTitleQueries {
    @Query("SELECT b FROM MethodNativeBook b ORDER BY b.id")
    CursoredPage<MethodNativeBook> books(PageRequest page);

    @Query("SELECT b.title FROM MethodNativeBook b ORDER BY b.id")
    String[] allTitles();

    @JakartaQuery("SELECT b.id, b.title FROM MethodNativeBook b ORDER BY b.id")
    MethodNativeResults.Summary[] summaries();

    @NativeQuery("SELECT TITLE FROM JPA_METHOD_NATIVE_BOOK WHERE ID = ?1")
    Optional<String> nativeTitle(int id);
}
