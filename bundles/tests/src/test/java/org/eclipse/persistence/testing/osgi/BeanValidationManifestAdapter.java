/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

package org.eclipse.persistence.testing.osgi;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Prepares only the Bean Validation manifests used by the OSGi test container. */
public final class BeanValidationManifestAdapter {
    private static final Pattern ACCESSOR_FILE = Pattern.compile("hibernate-accessor-(0\\.1\\.\\d+)\\.jar");
    private static final Pattern API_RANGE = Pattern.compile("(;version=\"\\[[^,\"]+,)(4\\.0\\.0|5\\.0\\.0)(\\)\")");
    private static final String ACCESSOR_RANGE = ";version=\"[0.1.0,0.2.0)\"";

    private BeanValidationManifestAdapter() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 3) {
            throw new IllegalArgumentException("Expected staged plugins directory, manifest directory and resolved Accessor JAR");
        }
        Path plugins = Path.of(args[0]);
        Path output = Path.of(args[1]);
        Manifest validator = prepareValidator(readManifest(plugins.resolve("hibernate-validator.jar")));
        Manifest accessor = prepareAccessor(readManifest(plugins.resolve("hibernate-accessor.jar")), Path.of(args[2]));
        writeManifest(validator, output.resolve("hibernate-validator/META-INF/MANIFEST.MF"));
        writeManifest(accessor, output.resolve("hibernate-accessor/META-INF/MANIFEST.MF"));
    }

    static Manifest readManifest(Path path) throws IOException {
        try (JarFile jar = new JarFile(path.toFile())) {
            if (jar.stream().anyMatch(entry -> entry.getName().matches("(?i)META-INF/[^/]+\\.(SF|RSA|DSA|EC)"))) {
                throw new IOException("Cannot adapt signed OSGi test artifact: " + path);
            }
            Manifest manifest = jar.getManifest();
            if (manifest == null) {
                throw new IOException("Missing manifest in OSGi test artifact: " + path);
            }
            required(manifest.getMainAttributes(), "Manifest-Version");
            return manifest;
        }
    }

    static Manifest prepareValidator(Manifest original) {
        Manifest result = new Manifest(original);
        Attributes attributes = result.getMainAttributes();
        if (!"org.hibernate.validator".equals(required(attributes, "Bundle-SymbolicName"))) {
            throw new IllegalArgumentException("Expected Hibernate Validator bundle identity");
        }
        required(attributes, "Bundle-Version");
        required(attributes, "Export-Package");
        List<String> imports = splitImports(required(attributes, "Import-Package"));
        Set<String> packages = new HashSet<>();
        for (int i = 0; i < imports.size(); i++) {
            String clause = imports.get(i);
            String name = clause.split(";", 2)[0].trim();
            if (!packages.add(name)) {
                throw new IllegalArgumentException("Duplicate import in Hibernate Validator: " + name);
            }
            if (name.equals("jakarta.persistence") || name.equals("jakarta.validation") || name.startsWith("jakarta.validation.")) {
                Matcher range = API_RANGE.matcher(clause);
                if (!range.find()) {
                    throw new IllegalArgumentException("Unsupported Jakarta import range: " + clause);
                }
                imports.set(i, range.replaceFirst(Matcher.quoteReplacement(range.group(1) + "5.0.0" + range.group(3))));
            }
        }
        if (!packages.contains("jakarta.validation") || !packages.contains("jakarta.persistence")) {
            throw new IllegalArgumentException("Missing required Jakarta imports in Hibernate Validator");
        }
        for (String name : List.of("org.hibernate.accessor", "org.hibernate.accessor.spi")) {
            if (packages.add(name)) {
                imports.add(name + ACCESSOR_RANGE);
            } else if (!imports.contains(name + ACCESSOR_RANGE)) {
                throw new IllegalArgumentException("Unsupported Accessor import: " + name);
            }
        }
        attributes.putValue("Import-Package", String.join(",", imports));
        return result;
    }

    static Manifest prepareAccessor(Manifest original, Path resolvedJar) {
        Matcher identity = ACCESSOR_FILE.matcher(resolvedJar.getFileName().toString());
        if (!identity.matches()) {
            throw new IllegalArgumentException("Expected resolved hibernate-accessor-0.1.x.jar, got " + resolvedJar);
        }
        Manifest result = new Manifest(original);
        Attributes attributes = result.getMainAttributes();
        if (!"true".equalsIgnoreCase(required(attributes, "Multi-Release"))) {
            throw new IllegalArgumentException("Hibernate Accessor must retain its multi-release implementation");
        }
        String version = identity.group(1);
        putCompatible(attributes, "Bundle-ManifestVersion", "2");
        putCompatible(attributes, "Bundle-SymbolicName", "org.hibernate.accessor");
        putCompatible(attributes, "Bundle-Version", version);
        // Java 24+ accessors generated in the validated bean's bundle implement this SPI.
        putCompatible(attributes, "Export-Package", "org.hibernate.accessor;version=\"" + version
                + "\";uses:=\"org.hibernate.accessor.spi\",org.hibernate.accessor.spi;version=\"" + version
                + "\",org.hibernate.accessor.classfile.spi;version=\"" + version + "\";uses:=\"org.hibernate.accessor.spi\"");
        // The optional SmallRye classfile backport is not needed by the default paths:
        // reflection on JDK 21 and the native Java 24 multi-release implementation.
        // Logging annotations do not require runtime provisioning either.
        putCompatible(attributes, "Import-Package", "org.jboss.logging;version=\"[3.6.3,4.0.0)\"");
        return result;
    }

    private static void putCompatible(Attributes attributes, String name, String value) {
        String previous = attributes.getValue(name);
        if (previous != null && !previous.equals(value)) {
            throw new IllegalArgumentException("Unexpected existing Accessor header " + name + ": " + previous);
        }
        attributes.putValue(name, value);
    }

    private static String required(Attributes attributes, String name) {
        String value = attributes.getValue(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing required manifest header: " + name);
        }
        return value;
    }

    private static List<String> splitImports(String header) {
        List<String> result = new ArrayList<>();
        boolean quoted = false;
        boolean escaped = false;
        int start = 0;
        for (int i = 0; i < header.length(); i++) {
            char c = header.charAt(i);
            if (escaped) {
                escaped = false;
            } else if (c == '\\' && quoted) {
                escaped = true;
            } else if (c == '"') {
                quoted = !quoted;
            } else if (c == ',' && !quoted) {
                result.add(header.substring(start, i).trim());
                start = i + 1;
            }
        }
        result.add(header.substring(start).trim());
        if (quoted || escaped || result.stream().anyMatch(String::isEmpty)) {
            throw new IllegalArgumentException("Malformed Import-Package header: " + header);
        }
        return result;
    }

    private static void writeManifest(Manifest manifest, Path output) throws IOException {
        Files.createDirectories(output.getParent());
        try (OutputStream stream = Files.newOutputStream(output)) {
            manifest.write(stream);
        }
    }
}
