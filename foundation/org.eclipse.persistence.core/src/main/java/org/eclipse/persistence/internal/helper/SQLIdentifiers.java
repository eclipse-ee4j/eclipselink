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
package org.eclipse.persistence.internal.helper;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.persistence.internal.databaseaccess.Platform;

/**
 * INTERNAL:
 * Handles names as they are written in SQL, with an optional catalog and schema and optional delimiters.
 */
public final class SQLIdentifiers {
    private SQLIdentifiers() {
    }

    /**
     * Split a name into its catalog, schema and object identifiers, which keep their delimiters. A dot inside a
     * delimited identifier does not separate.
     */
    public static List<String> split(String sqlName) {
        List<String> identifiers = new ArrayList<>();
        int start = 0;
        char end = 0;
        for (int i = 0; i <= sqlName.length(); i++) {
            char c = i < sqlName.length() ? sqlName.charAt(i) : '.';
            if (i == sqlName.length() || (end == 0 && c == '.')) {
                identifiers.add(sqlName.substring(start, i).trim());
                start = i + 1;
            } else if (end != 0) {
                // A doubled delimiter closes and opens again, which has the same effect
                end = c == end ? 0 : end;
            } else {
                end = endDelimiter(c);
            }
        }
        return identifiers;
    }

    /** Whether the identifier has the standard delimiters, or those of MySQL or SQL Server. */
    public static boolean isDelimited(String identifier) {
        char end = identifier.length() < 2 ? 0 : endDelimiter(identifier.charAt(0));
        return end != 0 && identifier.charAt(identifier.length() - 1) == end;
    }

    /** Return the identifier without its delimiters. */
    public static String withoutDelimiters(String identifier) {
        if (!isDelimited(identifier)) {
            return identifier;
        }
        String end = identifier.substring(identifier.length() - 1);
        return identifier.substring(1, identifier.length() - 1).replace(end + end, end);
    }

    /**
     * Add the standard delimiters to each identifier of the name, for persistence units with delimited identifiers.
     * Delimiters that are already there are part of the identifier then.
     */
    public static String delimit(String sqlName) {
        List<String> identifiers = split(sqlName);
        identifiers.replaceAll(identifier -> identifier.isEmpty() ? identifier : quote(identifier));
        return String.join(".", identifiers);
    }

    /** Add the standard delimiters to the identifier, which is taken literally. */
    public static String quote(String identifier) {
        return '"' + identifier.replace("\"", "\"\"") + '"';
    }

    /** Replace the delimiters of a delimited identifier with those of the platform. */
    public static String withDelimitersOf(Platform platform, String identifier) {
        if (!isDelimited(identifier)) {
            return identifier;
        }
        String end = platform.getEndDelimiter();
        String name = withoutDelimiters(identifier);
        return platform.getStartDelimiter() + (end.isEmpty() ? name : name.replace(end, end + end)) + end;
    }

    /** Replace the standard delimiters in a qualified name, which not all databases accept, with those of the platform. */
    public static String withPlatformDelimiters(Platform platform, String sqlName) {
        if (sqlName == null || sqlName.indexOf('"') < 0 || "\"".equals(platform.getStartDelimiter())) {
            return sqlName;
        }
        List<String> identifiers = split(sqlName);
        identifiers.replaceAll(identifier -> withDelimitersOf(platform, identifier));
        return String.join(".", identifiers);
    }

    private static char endDelimiter(char start) {
        return switch (start) {
            case '"', '`' -> start;
            case '[' -> ']';
            default -> 0;
        };
    }
}
