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
package org.eclipse.persistence.jpa.tenant.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.eclipse.persistence.annotations.CacheIndex;
import org.eclipse.persistence.annotations.Multitenant;
import org.eclipse.persistence.annotations.MultitenantType;
import org.eclipse.persistence.annotations.ReadTransformer;
import org.eclipse.persistence.annotations.Transformation;
import org.eclipse.persistence.annotations.WriteTransformer;
import org.eclipse.persistence.sessions.DataRecord;
import org.eclipse.persistence.sessions.Session;

@Entity
@Multitenant(MultitenantType.TABLE_PER_TENANT)
@Table(name = "JPA_TPT_PAGE")
@SecondaryTable(name = "JPA_TPT_PAGE_TEXT")
@IdClass(TenantPage.PageId.class)
@CacheIndex(columnNames = "TITLE")
public class TenantPage {
    @Id
    private int book;
    @Id
    @Column(name = "PAGE_NO")
    private int number;
    @Version
    private int version;
    private String title;
    @Transformation
    @ReadTransformer(method = "readCode")
    @WriteTransformer(method = "writeCode", column = @Column(name = "CODE"))
    private String code;
    @Column(name = "CONTENT", table = "JPA_TPT_PAGE_TEXT")
    private String text;
    @ElementCollection
    @CollectionTable(name = "JPA_TPT_PAGE_LINK")
    private List<Link> links = new ArrayList<>();

    public TenantPage() {
    }

    public TenantPage(int book, int number) {
        this.book = book;
        this.number = number;
        text = "text " + number;
        title = "title " + number;
        code = "code " + number;
    }

    public String readCode(DataRecord row, Session session) {
        return (String) row.get("CODE");
    }

    public String writeCode() {
        return code;
    }

    @Embeddable
    public static class Link {
        private String target;
    }

    public static class PageId {
        private int book;
        private int number;

        public PageId() {
        }

        public PageId(int book, int number) {
            this.book = book;
            this.number = number;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof PageId id && id.book == book && id.number == number;
        }

        @Override
        public int hashCode() {
            return Objects.hash(book, number);
        }
    }
}
