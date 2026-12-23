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
//     EclipseLink contributors - initial API and implementation
package org.eclipse.persistence.platform.xml.xdk;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.xml.sax.EntityResolver;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/**
 * Entity resolver installed on the XDK document builder and on schema builders.
 * An in-memory source is returned. A catalog replacement is returned as the
 * application supplied it. A scheme-less id returns null so XDK can absolutize
 * a schema include. An absolute id is opened when the application named that
 * schema, or when a schema include stays inside that schema's directory.
 * A document schema location does not gain the directory.
 */
final class XdkExternalResolver implements EntityResolver {
    private static final String DENIED = "external reference is not allowed: ";

    private final List<URI> explicit = new ArrayList<>();
    private EntityResolver application;
    private String pendingRelative;

    static XdkExternalResolver allowing(URL schema) {
        XdkExternalResolver resolver = new XdkExternalResolver();
        if (schema != null) {
            resolver.replaceAllowed(new Object[] { schema });
        }
        return resolver;
    }

    EntityResolver getApplication() {
        return application;
    }

    void setApplication(EntityResolver application) {
        this.application = application;
    }

    void replaceAllowed(Object[] schemas) {
        explicit.clear();
        pendingRelative = null;
        if (schemas == null) {
            return;
        }
        for (Object schema : schemas) {
            URI uri = toUri(schema);
            if (uri != null && uri.isAbsolute()) {
                explicit.add(uri);
            }
        }
    }

    @Override
    public InputSource resolveEntity(String publicId, String systemId) throws SAXException, IOException {
        InputSource supplied = null;
        if (application != null) {
            supplied = application.resolveEntity(publicId, systemId);
        }
        // Null would tell the parser to open the original system id.
        if (supplied != null) {
            if (supplied.getByteStream() != null || supplied.getCharacterStream() != null
                    || (supplied.getSystemId() != null && !supplied.getSystemId().isEmpty())) {
                return supplied;
            }
            throw new SAXException(DENIED + systemId);
        }
        if (systemId == null || systemId.isEmpty()) {
            throw new SAXException(DENIED + systemId);
        }
        // A scheme-less id is absolutized by XDK only after a null return.
        if (lacksScheme(systemId)) {
            pendingRelative = systemId;
            return null;
        }
        if (permittedSchemaRead(systemId)) {
            pendingRelative = null;
            return null;
        }
        pendingRelative = null;
        throw new SAXException(DENIED + systemId);
    }

    private boolean permittedSchemaRead(String candidate) {
        URI uri = parse(candidate);
        if (uri == null || uri.getScheme() == null) {
            return false;
        }
        boolean includeCaller = calledFrom("parseIncludeAndImport");
        boolean documentHint = calledFrom("processSchemaLocation") && !includeCaller;
        for (URI allowed : explicit) {
            if (sameResource(allowed, uri)) {
                return true;
            }
            if (documentHint || (!insideFileTree(allowed, uri) && !insideJarTree(allowed, uri))) {
                continue;
            }
            if (includeCaller || resolvesPending(allowed, uri)) {
                return true;
            }
        }
        return false;
    }

    private boolean resolvesPending(URI base, URI candidate) {
        if (pendingRelative == null) {
            return false;
        }
        if (isFile(base) && isFile(candidate)) {
            Path basePath = filePath(base);
            Path candidatePath = filePath(candidate);
            if (basePath == null || candidatePath == null || basePath.getParent() == null) {
                return false;
            }
            Path resolved = basePath.getParent().resolve(pendingRelative).normalize();
            return resolved.equals(candidatePath);
        }
        if ("jar".equalsIgnoreCase(base.getScheme()) && "jar".equalsIgnoreCase(candidate.getScheme())) {
            String entry = jarEntry(base);
            if (entry == null) {
                return false;
            }
            int slash = entry.lastIndexOf('/');
            String directory = slash < 0 ? "" : entry.substring(0, slash + 1);
            String combined = normalizeEntry(directory + pendingRelative);
            return combined != null && combined.equals(jarEntry(candidate));
        }
        try {
            return sameResource(base.resolve(pendingRelative), candidate);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean calledFrom(String method) {
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if (method.equals(frame.getMethodName())
                    && frame.getClassName().startsWith("oracle.xml.parser.schema.")) {
                return true;
            }
        }
        return false;
    }

    private static boolean lacksScheme(String id) {
        URI uri = parse(id);
        return uri != null && uri.getScheme() == null;
    }

    private static URI parse(String id) {
        try {
            return new URI(id);
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static URI stringToUri(String text) {
        try {
            URI uri = new URI(text);
            if (uri.isAbsolute()) {
                return uri;
            }
        } catch (URISyntaxException e) {
            return new File(text).toURI();
        }
        return new File(text).toURI();
    }

    private static URI toUri(Object schema) {
        try {
            if (schema instanceof URL) {
                return ((URL) schema).toURI();
            }
            if (schema instanceof URI) {
                return (URI) schema;
            }
            if (schema instanceof File) {
                return ((File) schema).toURI();
            }
            if (schema instanceof String) {
                return stringToUri((String) schema);
            }
            if (schema instanceof InputSource) {
                String id = ((InputSource) schema).getSystemId();
                if (id == null || id.isEmpty()) {
                    return null;
                }
                return stringToUri(id);
            }
        } catch (URISyntaxException e) {
            return null;
        }
        return null;
    }

    private static boolean sameResource(URI allowed, URI candidate) {
        if (isFile(allowed) && isFile(candidate)) {
            Path allowedPath = filePath(allowed);
            Path candidatePath = filePath(candidate);
            return allowedPath != null && allowedPath.equals(candidatePath);
        }
        return allowed.normalize().equals(candidate.normalize());
    }

    private static boolean insideFileTree(URI schema, URI target) {
        if (!isFile(schema) || !isFile(target)) {
            return false;
        }
        Path schemaPath = filePath(schema);
        Path targetPath = filePath(target);
        if (schemaPath == null || targetPath == null) {
            return false;
        }
        Path dir = schemaPath.getParent();
        if (dir == null || !targetPath.startsWith(dir)) {
            return false;
        }
        Path cursor = dir;
        for (Path part : dir.relativize(targetPath)) {
            cursor = cursor.resolve(part);
            if (Files.isSymbolicLink(cursor)) {
                return false;
            }
        }
        return true;
    }

    private static boolean insideJarTree(URI schema, URI target) {
        if (!"jar".equalsIgnoreCase(schema.getScheme()) || !"jar".equalsIgnoreCase(target.getScheme())) {
            return false;
        }
        String schemaContainer = jarContainer(schema);
        String targetContainer = jarContainer(target);
        if (schemaContainer == null || !schemaContainer.equals(targetContainer)) {
            return false;
        }
        String schemaEntry = jarEntry(schema);
        String targetEntry = jarEntry(target);
        if (schemaEntry == null || targetEntry == null) {
            return false;
        }
        int slash = schemaEntry.lastIndexOf('/');
        if (slash < 0) {
            return true;
        }
        return targetEntry.startsWith(schemaEntry.substring(0, slash + 1));
    }

    private static String jarContainer(URI uri) {
        String specific = uri.getSchemeSpecificPart();
        int bang = specific.indexOf('!');
        if (bang < 0) {
            return null;
        }
        String container = specific.substring(0, bang);
        try {
            URI containerUri = new URI(container);
            if (isFile(containerUri)) {
                Path path = filePath(containerUri);
                return path == null ? null : path.toString();
            }
            return containerUri.normalize().toString();
        } catch (URISyntaxException e) {
            return container;
        }
    }

    private static String jarEntry(URI uri) {
        String specific = uri.getSchemeSpecificPart();
        int bang = specific.indexOf('!');
        if (bang < 0 || bang == specific.length() - 1) {
            return null;
        }
        String entry = specific.substring(bang + 1);
        if (entry.startsWith("/")) {
            entry = entry.substring(1);
        }
        return normalizeEntry(entry);
    }

    private static String normalizeEntry(String entry) {
        String[] parts = entry.split("/");
        List<String> stack = new ArrayList<>();
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part)) {
                continue;
            }
            if ("..".equals(part)) {
                if (stack.isEmpty()) {
                    return null;
                }
                stack.remove(stack.size() - 1);
                continue;
            }
            stack.add(part);
        }
        return String.join("/", stack);
    }

    private static boolean isFile(URI uri) {
        return uri != null && "file".equalsIgnoreCase(uri.getScheme());
    }

    private static Path filePath(URI uri) {
        try {
            return Path.of(uri).normalize();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
