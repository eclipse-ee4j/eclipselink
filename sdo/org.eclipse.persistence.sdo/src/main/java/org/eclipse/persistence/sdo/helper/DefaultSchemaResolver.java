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

import javax.xml.transform.Source;
import javax.xml.transform.stream.StreamSource;

import org.eclipse.persistence.logging.AbstractSessionLog;
import org.xml.sax.InputSource;

/**
 * <p><b>Purpose</b>: Default implementation of the org.eclipse.persistence.sdo.helper.SchemaResolver interface
 * <p><b>Responsibilities</b>:<ul>
 * <li> Given the source schema and namespace and schemaLocation values from an import or include return the referenced Schema
 * <li> A relative schemaLocation is resolved against baseSchemaLocation when that base is set, otherwise against the current schema system id
 * <li> The resolved URI is returned only when it stays under the configured base, or under the first schema of the current definition when that base is unset. Nested documents do not move that boundary. Same scheme, same authority, and a path that does not leave the base directory are required. Absolute http, https, file, and jar locations are skipped unless they stay under the configured base. A jar location must stay inside that jar
 * <li> Jar entries are read from the archive path that already passed the containment check
 * <li> File and http(s) documents are opened here. Only a 2xx body, or a file whose real path is inside the base directory and is not reached through a link, is returned. Every other file or http(s) result is skipped, including a raw query, so the parser does not open that URI. Http(s) requests use the application proxy settings and the normalized path that was allowed. Redirects are not followed. Repeated URLs reuse a cached body for the current definition
 * </ul>
 *
 * @see org.eclipse.persistence.sdo.helper.SchemaResolver
 */
public class DefaultSchemaResolver implements SchemaResolver {
    private static final int MAX_PERCENT_DECODES = 3;
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private String baseSchemaLocation;
    /** First absolute schema system id for the current definition when no base is configured. */
    private String trustedBase;
    /** True only while resolving the schema the caller passed to define. */
    private boolean callerSuppliedSchema;
    /** Schema bodies opened for the current definition, keyed by the request URL. */
    private final Map<String, byte[]> openedBodies = new HashMap<>();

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
     * Null tells the parser to open the original system id.
     * That is used only for a non-file, non-http(s), non-jar id that stays under the base,
     * and for the caller-supplied root when that root is not file, http(s), or jar and no base is set.
     * A raw fragment or query is an empty stream: the jar handler would open the text before '#',
     * and a file URL query is not the path containment checked.
     * File, http(s), and jar results are bytes only for a 2xx body, a file inside the real base
     * directory, or a jar entry from the archive that was checked. Anything else for those schemes
     * is an empty stream with a null system id.
     *
     * @param publicId
     * @param systemId
     * @return an allowed source, an empty source, or null when the parser may open the system id
     */
    @Override
    public InputSource resolveEntity(String publicId, String systemId) {
        if (systemId == null) {
            return null;
        }
        try {
            URI location = new URI(systemId);
            if (location.getRawFragment() != null || location.getRawQuery() != null) {
                return emptyEntity();
            }
            boolean callerRoot = callerSuppliedSchema && getBaseSchemaLocation() == null;
            if (callerRoot && !isFileHttpOrJar(location)) {
                return null;
            }
            String baseLoc = getBaseSchemaLocation();
            if (location.isAbsolute()) {
                String boundary = baseLoc != null ? baseLoc : (callerRoot ? systemId : null);
                if (boundary != null && (callerRoot || staysUnderBase(boundary, location))) {
                    return entityFor(boundary, location);
                }
                return emptyEntity();
            }
            if (baseLoc == null) {
                return emptyEntity();
            }
            URI resolved = resolveRelative(baseLoc, systemId);
            if (resolved == null) {
                return emptyEntity();
            }
            if (resolved.getRawFragment() != null || resolved.getRawQuery() != null || !staysUnderBase(baseLoc, resolved)) {
                return emptyEntity();
            }
            return entityFor(baseLoc, resolved);
        } catch (Exception e) {
            return emptyEntity();
        }
    }

    private static InputSource emptyEntity() {
        return new InputSource(new ByteArrayInputStream(new byte[0]));
    }

    private InputSource entityFor(String boundary, URI opened) throws Exception {
        URI request = requestUri(opened);
        if (request == null || !staysUnderBase(boundary, request)) {
            return emptyEntity();
        }
        String external = request.toURL().toExternalForm();
        Opened live = openIfRequired(boundary, request, external);
        if (live.denied || (live.body == null && isFileHttpOrJar(request))) {
            return emptyEntity();
        }
        if (live.body != null) {
            InputSource source = new InputSource(new ByteArrayInputStream(live.body));
            source.setSystemId(external);
            return source;
        }
        InputSource allowed = new InputSource();
        allowed.setSystemId(external);
        return allowed;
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
        if (live.denied || (live.body == null && isFileHttpOrJar(request))) {
            return null;
        }
        if (live.body != null) {
            return new StreamSource(new ByteArrayInputStream(live.body), external);
        }
        return new StreamSource(external);
    }

    /**
     * HTTP path checks use a decoded, normalized path. Build that path into the URI that is
     * requested so the server is not sent a different location than the one that was allowed.
     */
    private static URI requestUri(URI opened) throws URISyntaxException {
        if (opened == null) {
            return null;
        }
        String scheme = opened.getScheme();
        if (scheme != null && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
            String path = normalizeSegments(opened.getRawPath(), true);
            if (path == null) {
                return null;
            }
            return new URI(scheme, opened.getAuthority(), path, null, null);
        }
        if (scheme != null && "jar".equalsIgnoreCase(scheme)) {
            JarRef ref = JarRef.parse(opened.toString());
            if (ref == null) {
                return null;
            }
            return new URI(ref.identity + encodeJarEntry(ref.entry));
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
        if (cacheKey != null) {
            byte[] cached = openedBodies.get(cacheKey);
            if (cached != null) {
                return Opened.body(cached);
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
        if (!live.denied && live.body != null && cacheKey != null) {
            openedBodies.put(cacheKey, live.body);
        }
        return live;
    }

    private static Opened openFile(String boundary, URI opened) {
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
     */
    private static Opened readBelow(Path realDirectory, Path realTarget) {
        Path relative;
        try {
            relative = realDirectory.relativize(realTarget);
        } catch (IllegalArgumentException ex) {
            return Opened.deny();
        }
        if (relative.isAbsolute() || relative.getNameCount() == 0) {
            return Opened.deny();
        }
        Path current = realDirectory;
        for (int i = 0; i < relative.getNameCount(); i++) {
            String name = relative.getName(i).toString();
            if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
                return Opened.deny();
            }
            current = current.resolve(name);
            if (Files.isSymbolicLink(current)) {
                return Opened.deny();
            }
            boolean last = i == relative.getNameCount() - 1;
            if (!last && !Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                return Opened.deny();
            }
        }
        try (InputStream in = Files.newInputStream(current, LinkOption.NOFOLLOW_LINKS)) {
            byte[] body = in.readAllBytes();
            if (!current.toRealPath().equals(realTarget) || linkBelow(realDirectory, current)) {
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

    private static Opened openHttp(URI opened) {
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
            if (status >= 200 && status < 300) {
                try (InputStream in = http.getInputStream()) {
                    return Opened.body(in.readAllBytes());
                }
            }
            // Includes 3xx. The Location is a different resource and is not requested.
            return Opened.deny();
        } catch (IOException ex) {
            return Opened.deny();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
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
            return openRemoteJar(archive, resolved.entry);
        }
        return Opened.deny();
    }

    private static Opened openLocalJar(URI archive, String entryName) {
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
                return Opened.body(in.readAllBytes());
            }
        } catch (IOException ex) {
            return Opened.deny();
        }
    }

    private Opened openRemoteJar(URI archive, String entryName) {
        if (entryName == null || entryName.isEmpty()) {
            return Opened.deny();
        }
        URI request;
        try {
            request = requestUri(archive);
        } catch (URISyntaxException ex) {
            return Opened.deny();
        }
        if (request == null) {
            return Opened.deny();
        }
        Opened archiveBody = openHttp(request);
        if (archiveBody.denied || archiveBody.body == null) {
            return Opened.deny();
        }
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archiveBody.body))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entryName.equals(entry.getName()) && !entry.isDirectory()) {
                    return Opened.body(zip.readAllBytes());
                }
            }
            return Opened.deny();
        } catch (IOException ex) {
            return Opened.deny();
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

    private static Path fileUriPath(URI uri) {
        if (uri.getScheme() == null || !"file".equalsIgnoreCase(uri.getScheme()) || uri.isOpaque()) {
            return null;
        }
        try {
            return Path.of(uri);
        } catch (IllegalArgumentException ex) {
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
        this.trustedBase = null;
        this.openedBodies.clear();
    }

    /**
     * Start a top-level define on this resolver. The inferred boundary and opened body cache
     * apply only to the current definition so a reused resolver cannot mix directories.
     */
    void beginDefinition() {
        this.trustedBase = null;
        this.openedBodies.clear();
    }

    /**
     * Marks resolution of the schema the caller passed in, as opposed to a later external entity.
     */
    void setCallerSuppliedSchema(boolean callerSuppliedSchema) {
        this.callerSuppliedSchema = callerSuppliedSchema;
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
        URI uri = new URI(prefix + encodeJarEntry(entry));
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
        if (trustedBase == null && currentDocument != null && new URI(currentDocument).isAbsolute()) {
            trustedBase = currentDocument;
        }
        return trustedBase != null ? trustedBase : currentDocument;
    }

    private static String encodeJarEntry(String decodedEntry) {
        StringBuilder encoded = new StringBuilder(decodedEntry.length());
        int start = 0;
        for (int i = 0; i <= decodedEntry.length(); i++) {
            if (i == decodedEntry.length() || decodedEntry.charAt(i) == '/') {
                if (i > start) {
                    encodeJarSegment(decodedEntry.substring(start, i), encoded);
                }
                if (i < decodedEntry.length()) {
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
     * Decode percent-escapes and remove dot segments. {@code collapseAboveRoot} matches
     * hierarchical URL normalization. Jar entries reject a path that climbs out of the jar.
     */
    private static String normalizeSegments(String value, boolean collapseAboveRoot) {
        if (value == null) {
            return null;
        }
        String decoded = fullyDecode(value);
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

    private static String fullyDecode(String value) {
        String current = value;
        for (int pass = 0; pass < MAX_PERCENT_DECODES; pass++) {
            String decoded = decodePercentOnce(current);
            if (decoded == null) {
                return null;
            }
            if (decoded.equals(current)) {
                return current;
            }
            current = decoded;
        }
        return current.indexOf('%') >= 0 ? null : current;
    }

    private static String decodePercentOnce(String value) {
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
        return decoded.toString(StandardCharsets.UTF_8);
    }

    private static final class Opened {
        private final byte[] body;
        private final boolean denied;

        private Opened(byte[] body, boolean denied) {
            this.body = body;
            this.denied = denied;
        }

        private static Opened deny() {
            return new Opened(null, true);
        }

        private static Opened pass() {
            return new Opened(null, false);
        }

        private static Opened body(byte[] body) {
            return new Opened(body, false);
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
}
