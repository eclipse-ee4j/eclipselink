/*
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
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
//     Oracle - initial API and implementation from Oracle TopLink
package org.eclipse.persistence.sdo.helper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLConnection;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.Source;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamSource;

import org.eclipse.persistence.logging.AbstractSessionLog;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/**
 * <p><b>Purpose</b>: Default implementation of the org.eclipse.persistence.sdo.helper.SchemaResolver interface
 * <p><b>Responsibilities</b>:<ul>
 * <li> Given the source schema and namespace and schemaLocation values from an import or include return the referenced Schema
 * <li> A relative schemaLocation is resolved against baseSchemaLocation when that base is set, otherwise against the current schema system id
 * <li> The resolved URI is returned only when it stays under the configured base, or under the first schema of the current definition when that base is unset. Nested documents do not move that boundary. Same scheme, same authority, and a path that does not leave the base directory are required. Absolute http, https, file, and jar locations are skipped unless they stay under the configured base. A jar location must stay inside that jar
 * <li> Jar entries are read from the archive path that already passed the containment check
 * <li> File and http(s) documents are opened here. Only a 2xx response, or a file whose real path is inside the base directory and is not reached through a link, is returned. Every other file or http(s) result is skipped, including a raw query, so the parser does not open that URI. An http(s) schema is parsed here with external entities disabled, and only that document is returned. A document the application catalog must still read is left as a URL for the default parser. Redirects are not followed. One definition keeps a bounded cache of documents it already accepted. The bytes read from one document, and the bytes retained for one definition, are capped
 * <li> Each define keeps that trusted directory, the caller-supplied flag, and the body cache on its own definition. Nested includes share it. Another define on the same resolver does not, including one that runs at the same time. The fallback direct instance does not retain those bytes
 * <li> A location is percent-decoded once. If a further decode would leave that directory, the location is rejected instead of opening a different resource. file://localhost is a local file. Any other file authority is rejected
 * <li> This class is not installed as the parser entity resolver. Imports and includes are opened here. External DTDs and entities stay with the parser and {@code javax.xml.accessExternalDTD}. A subclass that declares {@code resolveEntity} is still installed
 * </ul>
 *
 * @see org.eclipse.persistence.sdo.helper.SchemaResolver
 */
public class DefaultSchemaResolver implements SchemaResolver {
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();
    /** One schema, including a decompressed jar entry, cannot grow without a limit. */
    private static final int MAX_DOCUMENT_BYTES = 8 * 1024 * 1024;
    /** Bytes kept for a single define. Another define starts again. */
    private static final int MAX_BYTES_PER_DEFINITION = 8 * 1024 * 1024;

    private String baseSchemaLocation;
    /**
     * State for calls that are not inside a define. A define installs its own
     * {@link Definition} on this thread and does not read or write this one.
     */
    private final Definition direct = new Definition();
    /** The definition owned by the active {@link SchemaResolverWrapper} on this thread. */
    private final ThreadLocal<ArrayDeque<Definition>> definitions = new ThreadLocal<>();

    public DefaultSchemaResolver() {
    }

    /**
     * Given the source schema and namespace and schemaLocation values from an import
     * or include return the referenced Schema.
     *
     * @param sourceXSD The Source object of the source schema
     * @param namespace The namespace portion of the import/include
     * @param schemaLocation The schemaLocation portion of the import/include
     * @return Source for the referenced Schema or null if processing the referenced
     * schema should be skipped
     */
    @Override
    public Source resolveSchema(Source sourceXSD, String namespace, String schemaLocation) {
        if (schemaLocation == null) {
            return null;
        }
        try {
            URI location = new URI(schemaLocation);
            String configuredBase = getBaseSchemaLocation();
            // Callers parse the system id, so a location outside the base is skipped.
            if (location.isAbsolute()) {
                if (configuredBase == null) {
                    return null;
                }
                return acceptedSource(configuredBase, location.normalize());
            }
            if (configuredBase == null && (sourceXSD == null || sourceXSD.getSystemId() == null)) {
                return null;
            }
            // Resolve against the current document. Confine to the original base, not the nested directory.
            String resolutionBase = configuredBase != null ? configuredBase : sourceXSD.getSystemId();
            String boundary = configuredBase != null ? configuredBase : trustedBoundary(resolutionBase);
            URI resolved = resolveRelative(resolutionBase, schemaLocation);
            if (resolved == null || boundary == null) {
                return null;
            }
            return acceptedSource(boundary, resolved);
        } catch (Exception e) {
            AbstractSessionLog.getLog().log(AbstractSessionLog.WARNING, "sdo_error_processing_referenced_schema", new Object[] { e.getClass().getName(), namespace, schemaLocation });
            AbstractSessionLog.getLog().logThrowable(AbstractSessionLog.FINEST, e);
        }
        return null;
    }

    /**
     * Parser callbacks, including a separate delegate that never opened a definition.
     * Null leaves the entity to the parser and {@code javax.xml.accessExternalDTD}.
     * Schema bytes are opened by {@link #loadCallerSchema}.
     */
    @Override
    public InputSource resolveEntity(String publicId, String systemId) {
        return null;
    }

    /**
     * Open a caller-supplied schema that already passed containment.
     * Not used for parser entity callbacks. {@link Loaded#denied()} is a refusal.
     * {@link Loaded#unhandled()} leaves the caller's own source in place.
     * A fragment, a query, or a failed file or http(s) open is a refusal so the
     * parser cannot fetch that URI itself.
     */
    Loaded loadCallerSchema(String publicId, String systemId) {
        Definition definition = state();
        if (systemId == null) {
            return Loaded.deny();
        }
        try {
            URI location = new URI(systemId);
            if (location.getRawFragment() != null || location.getRawQuery() != null) {
                return Loaded.deny();
            }
            boolean callerRoot = definition.callerSuppliedSchema && getBaseSchemaLocation() == null;
            if (callerRoot && !isFileHttpOrJar(location)) {
                return Loaded.unhandled();
            }
            String baseLoc = getBaseSchemaLocation();
            if (location.isAbsolute()) {
                String boundary = baseLoc != null ? baseLoc : (callerRoot ? systemId : null);
                if (boundary != null && (callerRoot || staysUnderBase(boundary, location))) {
                    return loaded(boundary, location);
                }
                return Loaded.deny();
            }
            if (baseLoc == null) {
                return Loaded.unhandled();
            }
            URI resolved = resolveRelative(baseLoc, systemId);
            if (resolved == null) {
                return Loaded.deny();
            }
            if (resolved.getRawFragment() != null || resolved.getRawQuery() != null || !staysUnderBase(baseLoc, resolved)) {
                return Loaded.deny();
            }
            return loaded(baseLoc, resolved);
        } catch (Exception e) {
            return Loaded.deny();
        }
    }

    private Loaded loaded(String boundary, URI opened) throws Exception {
        URI request = requestUri(opened);
        if (request == null || !staysUnderBase(boundary, request)) {
            return Loaded.deny();
        }
        String external = request.toURL().toExternalForm();
        Opened live = openIfRequired(boundary, request, external);
        Source source = toSource(live, request, external);
        if (source == null) {
            return Loaded.deny();
        }
        return Loaded.of(source);
    }

    /**
     * Return the schema to parse, or null when it must be skipped.
     * A fragment or query is rejected before the parser can open a different resource.
     */
    private Source acceptedSource(String boundary, URI resolved) throws Exception {
        if (resolved.getRawFragment() != null || resolved.getRawQuery() != null) {
            return null;
        }
        URI opened = new URI(resolved.toURL().toExternalForm());
        if (opened.getRawFragment() != null || opened.getRawQuery() != null || !staysUnderBase(boundary, opened)) {
            return null;
        }
        URI request = requestUri(opened);
        if (request == null || !staysUnderBase(boundary, request)) {
            return null;
        }
        String external = request.toURL().toExternalForm();
        Opened live = openIfRequired(boundary, request, external);
        return toSource(live, request, external);
    }

    /**
     * A file or jar entry keeps the bytes and the system id together. An http(s)
     * document parsed here is a DOM. A catalog document is the URL alone so the
     * default parser, not this pre-parse, resolves its DTD.
     */
    private static Source toSource(Opened live, URI request, String external) {
        if (live.denied) {
            return null;
        }
        if (live.document != null) {
            return new DOMSource(live.document, external);
        }
        if (live.parserUrl) {
            return new StreamSource(external);
        }
        if (live.body != null) {
            // StreamSource drops its system id once a stream is set, so a relative
            // DTD in this document would resolve against the working directory.
            InputSource inputSource = new InputSource(new ByteArrayInputStream(live.body));
            inputSource.setSystemId(external);
            return new SAXSource(inputSource);
        }
        if (isFileHttpOrJar(request)) {
            return null;
        }
        return new StreamSource(external);
    }

    /**
     * Containment allowed the once-decoded path. Percent-encode that path and parse the ASCII
     * form. Building a URI from the decoded characters makes the HTTP client send raw UTF-8
     * bytes, and the server then sees a different name than the one that was checked.
     */
    private static URI requestUri(URI opened) throws URISyntaxException {
        if (opened == null) {
            return null;
        }
        String scheme = opened.getScheme();
        if (scheme != null && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
            String path = normalizeSegments(opened.getRawPath(), true);
            String authority = opened.getRawAuthority();
            if (path == null || authority == null || authority.isEmpty()) {
                return null;
            }
            return new URI(scheme + "://" + authority + encodePath(path));
        }
        if (scheme != null && "jar".equalsIgnoreCase(scheme)) {
            JarRef ref = JarRef.parse(opened.toString());
            if (ref == null) {
                return null;
            }
            return new URI(ref.identity + encodePath(ref.entry));
        }
        return opened;
    }

    private static boolean isFileOrHttp(URI uri) {
        String scheme = uri.getScheme();
        return scheme != null && ("file".equalsIgnoreCase(scheme)
                || "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme));
    }

    private static boolean isFileHttpOrJar(URI uri) {
        return isFileOrHttp(uri) || isJar(uri);
    }

    /**
     * Open a file, http(s), or jar document that already passed the path check.
     * The caller owns a returned body. A connection opened and then rejected is closed here.
     */
    private Opened openIfRequired(String boundary, URI opened, String cacheKey) {
        Definition definition = state();
        // direct is shared by later defines on a delegate, so it must not keep documents.
        Map<String, Opened> openedBodies = definition == direct ? null : definition.cached;
        if (openedBodies != null && cacheKey != null) {
            Opened cached = openedBodies.get(cacheKey);
            if (cached != null) {
                return cached;
            }
        }
        String scheme = opened.getScheme();
        if (scheme == null) {
            return Opened.pass();
        }
        Opened live;
        if ("file".equalsIgnoreCase(scheme)) {
            live = openFile(boundary, opened);
        } else if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
            live = openHttp(opened);
        } else if ("jar".equalsIgnoreCase(scheme)) {
            live = openJar(boundary, opened);
        } else {
            live = Opened.pass();
        }
        if (openedBodies != null && cacheKey != null && live.cacheable()) {
            openedBodies.put(cacheKey, live);
        }
        return live;
    }

    private Opened openFile(String boundary, URI opened) {
        if (opened.getRawQuery() != null || opened.getRawFragment() != null) {
            return Opened.deny();
        }
        Path target = fileUriPath(opened);
        Path directory = baseDirectory(boundary);
        if (target == null || directory == null) {
            return Opened.deny();
        }
        Path realDirectory;
        try {
            realDirectory = directory.toRealPath();
        } catch (IOException ex) {
            return Opened.deny();
        }
        if (linkBetween(directory, target)) {
            return Opened.deny();
        }
        Path realTarget;
        try {
            realTarget = target.toRealPath();
        } catch (IOException ex) {
            return Opened.deny();
        }
        // Name elements, not a string prefix, so a sibling such as safe-extra is outside safe.
        if (!isInsideDirectory(realDirectory, realTarget)) {
            return Opened.deny();
        }
        return readBelow(realDirectory, realTarget);
    }

    /**
     * Read {@code realTarget} by walking down from {@code realDirectory}.
     * {@link LinkOption#NOFOLLOW_LINKS} covers only the final element, so the bytes are kept
     * only when {@code toRealPath} still matches and no component below the directory is a link.
     * The stream is opened on {@code realTarget} after the walk agrees that path is the one
     * inside the directory. The walked names are not opened, so a different path cannot be substituted.
     */
    private Opened readBelow(Path realDirectory, Path realTarget) {
        if (!isInsideDirectory(realDirectory, realTarget)) {
            return Opened.deny();
        }
        Path relative;
        try {
            relative = realDirectory.relativize(realTarget);
        } catch (IllegalArgumentException ex) {
            return Opened.deny();
        }
        if (relative.isAbsolute() || relative.getNameCount() == 0) {
            return Opened.deny();
        }
        Path walked = realDirectory;
        for (int i = 0; i < relative.getNameCount(); i++) {
            String name = relative.getName(i).toString();
            if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
                return Opened.deny();
            }
            walked = walked.resolve(name);
            if (Files.isSymbolicLink(walked)) {
                return Opened.deny();
            }
            boolean last = i == relative.getNameCount() - 1;
            if (!last && !Files.isDirectory(walked, LinkOption.NOFOLLOW_LINKS)) {
                return Opened.deny();
            }
        }
        try {
            if (!walked.toRealPath().equals(realTarget)) {
                return Opened.deny();
            }
        } catch (IOException ex) {
            return Opened.deny();
        }
        Path accepted = realTarget;
        try (InputStream in = Files.newInputStream(accepted, LinkOption.NOFOLLOW_LINKS)) {
            byte[] body = readCapped(in);
            if (body == null || !accepted.toRealPath().equals(realTarget) || linkBelow(realDirectory, accepted)) {
                return Opened.deny();
            }
            return Opened.body(body);
        } catch (IOException ex) {
            return Opened.deny();
        }
    }

    /**
     * True when a component strictly below {@code realDirectory} is a symbolic link.
     */
    private static boolean linkBelow(Path realDirectory, Path opened) {
        Path current = opened;
        while (current != null && !current.equals(realDirectory)) {
            if (Files.isSymbolicLink(current)) {
                return true;
            }
            Path parent = current.getParent();
            if (parent == null || parent.equals(current)) {
                return true;
            }
            current = parent;
        }
        return false;
    }

    private Opened openHttp(URI opened) {
        if (opened.getRawQuery() != null || opened.getRawFragment() != null) {
            return Opened.deny();
        }
        HttpURLConnection connection = null;
        try {
            // Use the JVM default proxy selector so an application proxy still applies.
            URLConnection raw = opened.toURL().openConnection();
            if (!(raw instanceof HttpURLConnection http)) {
                return Opened.deny();
            }
            connection = http;
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(true);
            http.setConnectTimeout(5000);
            http.setReadTimeout(5000);
            int status = http.getResponseCode();
            if (status < 200 || status >= 300) {
                // Includes 3xx. The Location is a different resource and is not requested.
                return Opened.deny();
            }
            String external = opened.toURL().toExternalForm();
            try (InputStream in = http.getInputStream()) {
                try {
                    // Parsed here so the shared unmarshaller is not given this response stream.
                    Document document = parseSecure(bounded(in), external);
                    return Opened.document(document);
                } catch (SAXException ex) {
                    if (disallowDoctypeDecl(ex)) {
                        // Only that feature failure is left as a URL for a catalog or the default parser.
                        return Opened.parserUrl();
                    }
                    return Opened.deny();
                }
            }
        } catch (IOException ex) {
            return Opened.deny();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * Parse schema text with external entities disabled. The factory and the
     * builder stay in this method so the configuration is the one that parses.
     */
    private static Document parseSecure(InputStream in, String systemId) throws IOException, SAXException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        try {
            factory.setNamespaceAware(true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            InputSource input = new InputSource(in);
            input.setSystemId(systemId);
            return builder.parse(input);
        } catch (ParserConfigurationException ex) {
            throw new IOException(ex);
        }
    }

    /** True only when the secure builder rejected a DOCTYPE. Other "doctype" text is not that failure. */
    private static boolean disallowDoctypeDecl(Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && message.contains("disallow-doctype-decl")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private InputStream bounded(InputStream in) {
        return new BoundedInputStream(in, documentCap(), state());
    }

    private int documentCap() {
        Definition definition = state();
        if (definition == direct) {
            return MAX_DOCUMENT_BYTES;
        }
        return Math.min(MAX_DOCUMENT_BYTES, Math.max(definition.bytesRemaining, 0));
    }

    private byte[] readCapped(InputStream in) throws IOException {
        int cap = documentCap();
        if (cap <= 0) {
            return null;
        }
        byte[] data = in.readNBytes(cap + 1);
        if (data.length > cap) {
            return null;
        }
        charge(data.length);
        return data;
    }

    private void charge(int count) {
        Definition definition = state();
        if (definition == direct || count <= 0) {
            return;
        }
        definition.bytesRemaining -= count;
    }

    /**
     * Read a jar entry from the archive URI that already passed the containment check.
     * Local archives are opened by file path. Remote archives are fetched without redirects.
     */
    private Opened openJar(String boundary, URI opened) {
        JarRef resolved = JarRef.parse(opened.toString());
        JarRef base = JarRef.parse(boundary);
        if (resolved == null) {
            return Opened.deny();
        }
        if (base != null && !base.identity.equals(resolved.identity)) {
            return Opened.deny();
        }
        URI archive;
        try {
            archive = resolved.archiveUri();
        } catch (URISyntaxException ex) {
            return Opened.deny();
        }
        if (archive == null) {
            return Opened.deny();
        }
        String scheme = archive.getScheme();
        if (scheme != null && "file".equalsIgnoreCase(scheme)) {
            return openLocalJar(archive, resolved.entry);
        }
        if (scheme != null && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
            return openRemoteJar(opened, archive, resolved.entry);
        }
        return Opened.deny();
    }

    private Opened openLocalJar(URI archive, String entryName) {
        Path path = fileUriPath(archive);
        if (path == null || entryName == null || entryName.isEmpty()) {
            return Opened.deny();
        }
        if (Files.isSymbolicLink(path)) {
            // The path that passed the string check was a link; refuse rather than open a different file.
            return Opened.deny();
        }
        Path real;
        try {
            // Resolve once and open that file so a later link change cannot swap the archive.
            real = path.toRealPath();
        } catch (IOException ex) {
            return Opened.deny();
        }
        File jarFile = real.toFile();
        try (JarFile jar = new JarFile(jarFile, true, JarFile.OPEN_READ)) {
            if (!real.equals(jarFile.toPath().toRealPath())) {
                return Opened.deny();
            }
            ZipEntry entry = jar.getEntry(entryName);
            if (entry == null || entry.isDirectory()) {
                return Opened.deny();
            }
            try (InputStream in = jar.getInputStream(entry)) {
                byte[] body = readCapped(in);
                if (body == null) {
                    return Opened.deny();
                }
                return Opened.body(body);
            }
        } catch (IOException ex) {
            return Opened.deny();
        }
    }

    private Opened openRemoteJar(URI jarLocation, URI archive, String entryName) {
        if (entryName == null || entryName.isEmpty()) {
            return Opened.deny();
        }
        URI request;
        try {
            request = requestUri(archive);
        } catch (URISyntaxException ex) {
            return Opened.deny();
        }
        if (request == null || request.getRawQuery() != null || request.getRawFragment() != null) {
            return Opened.deny();
        }
        // One ceiling for the download and every decompressed entry, including on a delegate
        // that has no definition. The archive is not buffered, so it is not kept with the entry.
        ByteBudget budget = newJarBudget();
        HttpURLConnection connection = null;
        try {
            URLConnection raw = request.toURL().openConnection();
            if (!(raw instanceof HttpURLConnection http)) {
                return Opened.deny();
            }
            connection = http;
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(true);
            http.setConnectTimeout(5000);
            http.setReadTimeout(5000);
            int status = http.getResponseCode();
            if (status < 200 || status >= 300) {
                return Opened.deny();
            }
            String external = jarLocation.toURL().toExternalForm();
            try (InputStream in = http.getInputStream();
                    ZipInputStream zip = new ZipInputStream(new BudgetStream(in, budget))) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    boolean wanted = entryName.equals(entry.getName()) && !entry.isDirectory();
                    if (!wanted) {
                        if (!discardEntry(zip, budget)) {
                            return Opened.deny();
                        }
                        continue;
                    }
                    byte[] body = readEntry(zip, budget);
                    if (body == null) {
                        return Opened.deny();
                    }
                    try {
                        return Opened.document(parseSecure(new ByteArrayInputStream(body), external));
                    } catch (SAXException ex) {
                        // A doctype in a remote archive is not handed to a client that follows redirects.
                        return Opened.deny();
                    }
                }
                return Opened.deny();
            }
        } catch (IOException ex) {
            return Opened.deny();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** Eight MiB shared by this jar's download and its decompressed entries. */
    private ByteBudget newJarBudget() {
        Definition definition = state();
        int cap = MAX_DOCUMENT_BYTES;
        if (definition != direct) {
            cap = Math.min(cap, Math.max(definition.bytesRemaining, 0));
        }
        return new ByteBudget(cap, definition != direct);
    }

    /** Count decompressed bytes from an entry we do not keep. Stop when the ceiling is hit. */
    private boolean discardEntry(InputStream in, ByteBudget budget) throws IOException {
        byte[] buffer = new byte[8192];
        while (true) {
            if (budget.remaining() <= 0) {
                return in.read() < 0;
            }
            int count = in.read(buffer, 0, Math.min(buffer.length, budget.remaining()));
            if (count < 0) {
                return true;
            }
            if (!budget.take(count)) {
                return false;
            }
        }
    }

    /** Keep one entry only while it fits in the bytes still left. */
    private byte[] readEntry(InputStream in, ByteBudget budget) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        while (true) {
            if (budget.remaining() <= 0) {
                return in.read() < 0 ? out.toByteArray() : null;
            }
            int count = in.read(buffer, 0, Math.min(buffer.length, budget.remaining()));
            if (count < 0) {
                return out.toByteArray();
            }
            if (!budget.take(count)) {
                return null;
            }
            out.write(buffer, 0, count);
        }
    }

    private static boolean isInsideDirectory(Path directory, Path candidate) {
        if (candidate.getNameCount() <= directory.getNameCount()) {
            return false;
        }
        return candidate.startsWith(directory);
    }

    /**
     * True when a component strictly below the trusted directory is a symbolic link.
     * Dot segments are removed before the directory comparison, so a link above that
     * directory, or the directory itself, is not a denial.
     */
    private static boolean linkBetween(Path directory, Path target) {
        Path root = directory.normalize();
        Path current = target;
        while (current != null && !current.normalize().equals(root)) {
            if (Files.isSymbolicLink(current)) {
                return true;
            }
            Path parent = current.getParent();
            if (parent == null || parent.equals(current)) {
                return false;
            }
            current = parent;
        }
        return false;
    }

    /**
     * {@code file://localhost/...} is a local file. {@link Path#of(URI)} rejects a file URI
     * with an authority, so that host is removed first. Any other file authority is rejected,
     * including a UNC host.
     */
    private static Path fileUriPath(URI uri) {
        URI local = localFileUri(uri);
        if (local == null) {
            return null;
        }
        try {
            return Path.of(local);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static URI localFileUri(URI uri) {
        if (uri.getScheme() == null || !"file".equalsIgnoreCase(uri.getScheme()) || uri.isOpaque()) {
            return null;
        }
        String authority = uri.getAuthority();
        if (authority == null || authority.isEmpty()) {
            return uri;
        }
        if (uri.getUserInfo() != null || uri.getPort() != -1 || uri.getHost() == null
                || !"localhost".equalsIgnoreCase(uri.getHost())) {
            return null;
        }
        String path = uri.getPath();
        if (path == null || path.isEmpty()) {
            return null;
        }
        try {
            return new URI("file", "", path, null, null);
        } catch (URISyntaxException ex) {
            return null;
        }
    }

    private static Path baseDirectory(String boundary) {
        URI uri;
        try {
            uri = new URI(boundary);
        } catch (URISyntaxException ex) {
            return null;
        }
        Path path = fileUriPath(uri);
        if (path == null) {
            return null;
        }
        String raw = uri.getRawPath();
        if (raw != null && raw.endsWith("/")) {
            return path;
        }
        return path.getParent();
    }

    /**
    * Optional baseSchemaLocation can be specified
    * If set, all schemaLocations passed into the resolveSchema methods will be resolved
    * against this base location according to the java.net.URI API
    *
    * @param baseSchemaLocation optional baseSchemaLocation
    */
    public void setBaseSchemaLocation(String baseSchemaLocation) {
        this.baseSchemaLocation = baseSchemaLocation;
        direct.reset();
        Definition current = state();
        if (current != direct) {
            current.reset();
        }
    }

    /**
     * Install the definition owned by one {@link SchemaResolverWrapper} for this thread.
     * Nested includes on that wrapper keep using it. A define on another thread has its own.
     */
    Definition openDefinition() {
        Definition definition = new Definition();
        ArrayDeque<Definition> stack = definitions.get();
        if (stack == null) {
            stack = new ArrayDeque<>();
            definitions.set(stack);
        }
        stack.push(definition);
        return definition;
    }

    /** Drop a definition installed by {@link #openDefinition()} once its define has finished. */
    void closeDefinition(Definition definition) {
        ArrayDeque<Definition> stack = definitions.get();
        if (stack == null) {
            return;
        }
        if (!stack.isEmpty() && stack.peek() == definition) {
            stack.pop();
        }
        if (stack.isEmpty()) {
            definitions.remove();
        }
    }

    private Definition state() {
        ArrayDeque<Definition> stack = definitions.get();
        if (stack == null || stack.isEmpty()) {
            return direct;
        }
        return stack.peek();
    }

    /**
     * Marks resolution of the schema the caller passed in, as opposed to a later external entity.
     * The flag is stored on the definition for this thread, not on the shared resolver.
     */
    void setCallerSuppliedSchema(boolean callerSuppliedSchema) {
        state().callerSuppliedSchema = callerSuppliedSchema;
    }

    /**
     * True when a subclass declares entity resolution. The stock method opens schema
     * documents, and installing it on the parser skips {@code javax.xml.accessExternalDTD}.
     */
    boolean resolvesParserEntities() {
        Class<?> type = getClass();
        while (type != null && type != DefaultSchemaResolver.class) {
            if (declaresResolveEntity(type)) {
                return true;
            }
            type = type.getSuperclass();
        }
        return false;
    }

    private static boolean declaresResolveEntity(Class<?> type) {
        return hasDeclared(type, String.class, String.class)
                || hasDeclared(type, String.class, String.class, String.class, String.class);
    }

    private static boolean hasDeclared(Class<?> type, Class<?>... parameters) {
        try {
            type.getDeclaredMethod("resolveEntity", parameters);
            return true;
        } catch (NoSuchMethodException ex) {
            return false;
        }
    }

    public String getBaseSchemaLocation() {
        return baseSchemaLocation;
    }

    private static URI resolveRelative(String baseLoc, String schemaLocation) throws URISyntaxException {
        URI base = new URI(baseLoc);
        if (isJar(base)) {
            return resolveJarRelative(baseLoc, schemaLocation);
        }
        if (base.isOpaque()) {
            return null;
        }
        URI resolved = base.resolve(new URI(schemaLocation));
        if (!resolved.isAbsolute()) {
            return null;
        }
        return resolved;
    }

    private static URI resolveJarRelative(String baseLoc, String schemaLocation) throws URISyntaxException {
        int bang = jarSeparator(baseLoc);
        if (bang < 0) {
            return null;
        }
        String prefix = baseLoc.substring(0, bang + 2);
        String baseEntry = normalizeSegments(baseLoc.substring(bang + 2), false);
        if (baseEntry == null) {
            return null;
        }
        String entry;
        if (schemaLocation.startsWith("/")) {
            entry = normalizeSegments(schemaLocation, false);
        } else {
            entry = normalizeSegments(directoryPrefix(baseEntry) + schemaLocation, false);
        }
        if (entry == null) {
            return null;
        }
        // The containment check used the decoded entry. Percent-encode it again so a space or
        // hash cannot become an illegal URI or a fragment. The opened entry is the one we allowed.
        URI uri = new URI(prefix + encodePath(entry));
        if (uri.getFragment() != null) {
            return null;
        }
        return uri;
    }

    /**
     * Directory of the first absolute schema for this definition. Later documents resolve
     * relatively against themselves but may not leave this directory.
     */
    private String trustedBoundary(String currentDocument) throws URISyntaxException {
        Definition definition = state();
        if (currentDocument == null) {
            return definition.trustedBase;
        }
        // A delegate has no per-define wrapper. The first directory must not
        // stay in direct and reject, or accept, the next definition's files.
        if (definition == direct && definition.trustedBase != null) {
            URI current = new URI(currentDocument);
            if (current.isAbsolute() && !staysUnderBase(definition.trustedBase, current)) {
                definition.trustedBase = null;
            }
        }
        if (definition.trustedBase == null && new URI(currentDocument).isAbsolute()) {
            definition.trustedBase = currentDocument;
        }
        return definition.trustedBase != null ? definition.trustedBase : currentDocument;
    }

    private static String encodePath(String decodedPath) {
        StringBuilder encoded = new StringBuilder(decodedPath.length());
        int start = 0;
        for (int i = 0; i <= decodedPath.length(); i++) {
            if (i == decodedPath.length() || decodedPath.charAt(i) == '/') {
                if (i > start) {
                    encodeJarSegment(decodedPath.substring(start, i), encoded);
                }
                if (i < decodedPath.length()) {
                    encoded.append('/');
                }
                start = i + 1;
            }
        }
        return encoded.toString();
    }

    private static void encodeJarSegment(String segment, StringBuilder encoded) {
        byte[] bytes = segment.getBytes(StandardCharsets.UTF_8);
        for (byte value : bytes) {
            int b = value & 0xff;
            if (isUnreserved(b)) {
                encoded.append((char) b);
            } else {
                encoded.append('%');
                encoded.append(HEX[b >>> 4]);
                encoded.append(HEX[b & 0xf]);
            }
        }
    }

    private static boolean isUnreserved(int b) {
        return (b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z') || (b >= '0' && b <= '9')
                || b == '-' || b == '.' || b == '_' || b == '~';
    }

    private static boolean staysUnderBase(String baseLoc, URI resolved) throws URISyntaxException {
        URI base = new URI(baseLoc);
        if (isJar(base) || isJar(resolved)) {
            return isJar(base) && isJar(resolved) && jarStaysUnder(baseLoc, resolved.toString());
        }
        if (!sameScheme(base, resolved) || !sameAuthority(base, resolved)) {
            return false;
        }
        String basePath = normalizeSegments(base.getRawPath(), true);
        String resolvedPath = normalizeSegments(resolved.getRawPath(), true);
        if (basePath == null || resolvedPath == null) {
            return false;
        }
        // Same scheme and authority are not enough: the path must stay inside the base directory.
        return isWithinDirectory(directoryPrefix(basePath), resolvedPath);
    }

    private static boolean jarStaysUnder(String baseLoc, String resolvedLoc) {
        JarRef base = JarRef.parse(baseLoc);
        JarRef resolved = JarRef.parse(resolvedLoc);
        if (base == null || resolved == null || !base.identity.equals(resolved.identity)) {
            return false;
        }
        if (base.directory.isEmpty()) {
            return resolved.entry.indexOf("..") < 0;
        }
        return isWithinDirectory(base.directory, resolved.entry);
    }

    /**
     * {@code directory} must end with {@code /}. A bare string prefix would treat the sibling
     * directory {@code application} as inside {@code app}.
     */
    private static boolean isWithinDirectory(String directory, String candidate) {
        return directory != null && candidate != null && directory.endsWith("/") && candidate.startsWith(directory);
    }

    private static boolean sameScheme(URI base, URI resolved) {
        return base.getScheme() != null && resolved.getScheme() != null
                && base.getScheme().equalsIgnoreCase(resolved.getScheme());
    }

    private static boolean sameAuthority(URI base, URI resolved) {
        if (!sameToken(base.getUserInfo(), resolved.getUserInfo()) || base.getPort() != resolved.getPort()) {
            return false;
        }
        String leftHost = base.getHost();
        String rightHost = resolved.getHost();
        if (leftHost != null || rightHost != null) {
            return leftHost != null && rightHost != null && leftHost.equalsIgnoreCase(rightHost);
        }
        return sameToken(base.getAuthority(), resolved.getAuthority());
    }

    private static boolean sameToken(String left, String right) {
        if (left == null || left.isEmpty()) {
            return right == null || right.isEmpty();
        }
        return left.equals(right);
    }

    private static boolean isJar(URI uri) {
        return uri.getScheme() != null && "jar".equalsIgnoreCase(uri.getScheme());
    }

    private static int jarSeparator(String value) {
        if (value == null) {
            return -1;
        }
        int scheme = value.indexOf(':');
        if (scheme <= 0 || !value.regionMatches(true, 0, "jar", 0, scheme)) {
            return -1;
        }
        int bang = value.indexOf("!/", scheme + 1);
        if (bang < 0 || value.indexOf("!/", bang + 2) >= 0) {
            return -1;
        }
        return bang;
    }

    private static String directoryPrefix(String path) {
        if (path == null || path.isEmpty()) {
            return "";
        }
        if (path.endsWith("/")) {
            return path;
        }
        int slash = path.lastIndexOf('/');
        if (slash < 0) {
            return "";
        }
        return path.substring(0, slash + 1);
    }

    /**
     * Percent-decode once and remove dot segments. {@code collapseAboveRoot} matches
     * hierarchical URL normalization. Jar entries reject a path that climbs out of the jar.
     * A second decode that would leave the once-decoded directory is rejected. The named
     * resource is the once-decoded path, not a later decoding of that name.
     */
    private static String normalizeSegments(String value, boolean collapseAboveRoot) {
        if (value == null) {
            return null;
        }
        String decoded = decodeOnceStrict(value);
        if (decoded == null || ambiguousEncoding(decoded, collapseAboveRoot)) {
            return null;
        }
        return removeDotSegments(decoded, collapseAboveRoot);
    }

    /**
     * True when another successful decode would leave the directory of {@code decoded}.
     * A literal percent in a file name stays. An encoding that can also mean a parent
     * directory or a different folder is not opened as either resource.
     */
    private static boolean ambiguousEncoding(String decoded, boolean collapseAboveRoot) {
        if (decoded.indexOf('%') < 0) {
            return false;
        }
        String twice = decodeOnceStrict(decoded);
        if (twice == null) {
            return containsWellFormedPercentEscape(decoded);
        }
        if (twice.equals(decoded)) {
            return false;
        }
        String oncePath = removeDotSegments(decoded, collapseAboveRoot);
        String twicePath = removeDotSegments(twice, collapseAboveRoot);
        if (oncePath == null || twicePath == null) {
            return true;
        }
        return !directoryPrefix(oncePath).equals(directoryPrefix(twicePath));
    }

    private static boolean containsWellFormedPercentEscape(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) != '%') {
                continue;
            }
            if (i + 2 >= value.length()) {
                return false;
            }
            if (Character.digit(value.charAt(i + 1), 16) >= 0 && Character.digit(value.charAt(i + 2), 16) >= 0) {
                return true;
            }
        }
        return false;
    }

    private static String removeDotSegments(String decoded, boolean collapseAboveRoot) {
        if (decoded == null) {
            return null;
        }
        decoded = decoded.replace('\\', '/');
        if (decoded.indexOf('\0') >= 0) {
            return null;
        }
        if (!collapseAboveRoot && decoded.indexOf('!') >= 0) {
            return null;
        }
        boolean absolute = decoded.startsWith("/");
        String[] parts = decoded.split("/", -1);
        ArrayDeque<String> stack = new ArrayDeque<>();
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part)) {
                continue;
            }
            if ("..".equals(part)) {
                if (stack.isEmpty()) {
                    if (!collapseAboveRoot) {
                        return null;
                    }
                    continue;
                }
                stack.removeLast();
                continue;
            }
            stack.addLast(part);
        }
        StringBuilder path = new StringBuilder();
        if (collapseAboveRoot) {
            path.append('/');
        }
        boolean first = true;
        for (String part : stack) {
            if (!first) {
                path.append('/');
            }
            first = false;
            path.append(part);
        }
        if (decoded.endsWith("/") && (path.length() == 0 || path.charAt(path.length() - 1) != '/')) {
            path.append('/');
        }
        if (path.length() == 0) {
            return absolute || collapseAboveRoot ? "/" : "";
        }
        return path.toString();
    }

    /**
     * One strict UTF-8 percent-decode. Invalid escapes and byte sequences that are not UTF-8
     * are rejected so a replacement character cannot select a different resource.
     */
    private static String decodeOnceStrict(String value) {
        ByteArrayOutputStream decoded = new ByteArrayOutputStream(value.length());
        for (int i = 0; i < value.length(); ) {
            char current = value.charAt(i);
            if (current == '%') {
                if (i + 2 >= value.length()) {
                    return null;
                }
                int high = Character.digit(value.charAt(i + 1), 16);
                int low = Character.digit(value.charAt(i + 2), 16);
                if (high < 0 || low < 0) {
                    return null;
                }
                decoded.write((high << 4) + low);
                i += 3;
                continue;
            }
            if (current == '\0') {
                return null;
            }
            if (current > 127) {
                byte[] utf8 = String.valueOf(current).getBytes(StandardCharsets.UTF_8);
                decoded.write(utf8, 0, utf8.length);
            } else {
                decoded.write(current);
            }
            i++;
        }
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            return decoder.decode(ByteBuffer.wrap(decoded.toByteArray())).toString();
        } catch (CharacterCodingException ex) {
            return null;
        }
    }

    private static final class Opened {
        private final byte[] body;
        private final Document document;
        private final boolean denied;
        private final boolean parserUrl;

        private Opened(byte[] body, Document document, boolean denied, boolean parserUrl) {
            this.body = body;
            this.document = document;
            this.denied = denied;
            this.parserUrl = parserUrl;
        }

        private static Opened deny() {
            return new Opened(null, null, true, false);
        }

        private static Opened pass() {
            return new Opened(null, null, false, false);
        }

        private static Opened body(byte[] body) {
            return new Opened(body, null, false, false);
        }

        private static Opened document(Document document) {
            return new Opened(null, document, false, false);
        }

        private static Opened parserUrl() {
            return new Opened(null, null, false, true);
        }

        private boolean cacheable() {
            return !denied && (body != null || document != null || parserUrl);
        }
    }

    /** Result of opening a caller-supplied schema. Denial is not the same as leaving it alone. */
    static final class Loaded {
        private static final Loaded DENIED = new Loaded(null, true);
        private static final Loaded UNHANDLED = new Loaded(null, false);

        private final Source source;
        private final boolean denied;

        private Loaded(Source source, boolean denied) {
            this.source = source;
            this.denied = denied;
        }

        static Loaded deny() {
            return DENIED;
        }

        static Loaded unhandled() {
            return UNHANDLED;
        }

        static Loaded of(Source source) {
            return new Loaded(source, false);
        }

        boolean denied() {
            return denied;
        }

        Source source() {
            return source;
        }
    }

    /** Bytes still allowed for one remote jar: the download and every decompressed entry. */
    private final class ByteBudget {
        private int remaining;
        private final boolean track;

        private ByteBudget(int remaining, boolean track) {
            this.remaining = remaining;
            this.track = track;
        }

        private int remaining() {
            return remaining;
        }

        private boolean take(int count) {
            if (count < 0 || count > remaining) {
                return false;
            }
            remaining -= count;
            if (track && count > 0) {
                charge(count);
            }
            return true;
        }
    }

    /** Counts archive bytes against the jar ceiling and stops instead of reading past it. */
    private static final class BudgetStream extends InputStream {
        private final InputStream in;
        private final ByteBudget budget;

        private BudgetStream(InputStream in, ByteBudget budget) {
            this.in = in;
            this.budget = budget;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int count = read(one, 0, 1);
            return count < 0 ? -1 : (one[0] & 0xff);
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (length == 0) {
                return 0;
            }
            if (budget.remaining() <= 0) {
                int extra = in.read();
                if (extra < 0) {
                    return -1;
                }
                throw new IOException("schema document exceeds the byte limit");
            }
            int count = in.read(buffer, offset, Math.min(length, budget.remaining()));
            if (count < 0) {
                return -1;
            }
            if (!budget.take(count)) {
                throw new IOException("schema document exceeds the byte limit");
            }
            return count;
        }

        @Override
        public void close() throws IOException {
            in.close();
        }
    }

    /**
     * Stops a schema read at the definition budget. Returning EOF would let a
     * truncated document parse as success, so an oversized read fails instead.
     */
    private final class BoundedInputStream extends InputStream {
        private final InputStream in;
        private int remaining;
        private final boolean track;
        private boolean eof;

        private BoundedInputStream(InputStream in, int cap, Definition definition) {
            this.in = in;
            this.remaining = cap;
            this.track = definition != direct;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int count = read(one, 0, 1);
            return count < 0 ? -1 : (one[0] & 0xff);
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (length == 0) {
                return 0;
            }
            if (eof) {
                return -1;
            }
            if (remaining <= 0) {
                throw new IOException("schema document exceeds the byte limit");
            }
            int count = in.read(buffer, offset, Math.min(length, remaining));
            if (count < 0) {
                eof = true;
                return -1;
            }
            remaining -= count;
            if (track) {
                charge(count);
            }
            if (remaining == 0) {
                int extra = in.read();
                if (extra < 0) {
                    eof = true;
                } else {
                    throw new IOException("schema document exceeds the byte limit");
                }
            }
            return count;
        }

        @Override
        public void close() throws IOException {
            in.close();
        }
    }

    private static final class JarRef {
        private final String identity;
        private final String entry;
        private final String directory;
        private final String archive;

        private JarRef(String identity, String entry, String directory, String archive) {
            this.identity = identity;
            this.entry = entry;
            this.directory = directory;
            this.archive = archive;
        }

        private URI archiveUri() throws URISyntaxException {
            return archive == null ? null : new URI(archive);
        }

        private static JarRef parse(String value) {
            int bang = jarSeparator(value);
            if (bang < 0) {
                return null;
            }
            // The jar handler opens the entry before '#'. Do not fold the fragment into '..' removal.
            if (value.indexOf('#') >= 0) {
                return null;
            }
            try {
                String archiveText = value.substring(value.indexOf(':') + 1, bang);
                URI inner = new URI(archiveText).normalize();
                String entry = normalizeSegments(value.substring(bang + 2), false);
                if (entry == null) {
                    return null;
                }
                String identity = "jar:" + inner.toString() + "!/";
                return new JarRef(identity, entry, directoryPrefix(entry), inner.toString());
            } catch (URISyntaxException e) {
                return null;
            }
        }
    }

    /**
     * Trusted directory, caller-supplied flag, and opened bodies for one define.
     * {@link SchemaResolverWrapper} owns the instance. The resolver only publishes it
     * on the define's thread so nested includes and entity callbacks share it.
     */
    static final class Definition {
        private String trustedBase;
        private boolean callerSuppliedSchema;
        private int bytesRemaining = MAX_BYTES_PER_DEFINITION;
        private final Map<String, Opened> cached = new HashMap<>();

        private void reset() {
            trustedBase = null;
            callerSuppliedSchema = false;
            bytesRemaining = MAX_BYTES_PER_DEFINITION;
            cached.clear();
        }
    }
}
