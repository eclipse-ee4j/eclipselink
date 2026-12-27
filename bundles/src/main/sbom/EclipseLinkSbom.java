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
// Generated with the assistance of Claude Code (Anthropic)

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonWriter;
import jakarta.json.stream.JsonGenerator;

/**
 * Makes the CycloneDX SBOMs of the EclipseLink distribution bundles describe what they actually ship,
 * and fails the build when an artifact contains something its SBOM does not list (eclipse-ee4j/eclipselink#3061).
 * <p>
 * The CycloneDX Maven plugin describes a module by its Maven dependencies. The bundles do not ship what their
 * dependencies say: {@code eclipselink.jar} embeds provided-scope modules (and any third-party code compiled into
 * them, which must be claimed), and the zips ship a chosen set of jars, some of which embed other components. This tool
 * reads the plugin's SBOMs and the built artifacts, and writes SBOMs that match the artifacts.
 * <p>
 * It runs as a single-file source program ({@code java -cp <jakarta.json-api>:<parsson> EclipseLinkSbom.java ...})
 * so that the build needs no extra module or plugin. Its tests are in bundles/src/test/sbom.
 * <pre>
 * jar --bom &lt;bom.json&gt; --full &lt;bom-full.json&gt; --jar &lt;bundle.jar&gt; [--monitor &lt;monitoring-bom.json&gt;] [options]
 *     Adds the components embedded in the jar to bom.json (in place). Embedded components are found from
 *     META-INF/maven/&lt;groupId&gt;/&lt;artifactId&gt;/pom.properties (identified by the group, artifact and version
 *     recorded there), and from the packages of the classes, which must be EclipseLink's own or be claimed.
 *     With --monitor, also writes a monitoring SBOM: bom.json plus every other component of bom-full.json
 *     (provided-scope dependencies, which the user supplies, and modules shipped only in the zip) with scope optional
 *     and packaging not-in-artifact. It is meant for vulnerability monitoring (for example sbom.eclipse.org) and is
 *     not attached to the build, so it is not distributed.
 * zip --bom &lt;bom.json&gt; --full &lt;bom-full.json&gt; --zip &lt;bundle.zip&gt; --out &lt;zip-bom.json&gt; [--main-jar &lt;bundle.jar&gt;] [options]
 *     Writes the SBOM of the zip: one component per distinct jar in it, matched to a component of bom-full.json by
 *     SHA-256 hash, with every path at which it occurs (evidence.occurrences) and the components embedded in it
 *     nested; the main jar is described by bom.json. The dependencies between shipped jars are kept from
 *     bom-full.json. Fails when a jar in the zip has no component.
 * options:
 *     --claim &lt;package&gt;=&lt;groupId:artifactId&gt;  maps third-party classes in an EclipseLink jar to their upstream component
 *     --own &lt;package&gt;                          another package prefix that holds EclipseLink's own code (for example _dbws)
 *     --baseline &lt;file&gt;    (zip) the package baseline of third-party jars, a YAML file: for each groupId:artifactId,
 *                         the package roots its classes may be in (a root covers its subpackages). A shipped
 *                         third-party jar with classes outside its roots, or with no entry, fails the build: it may
 *                         embed code that nothing identifies (merged without Maven metadata). Review the code, add a
 *                         claim or update the file.
 *     --update-baseline &lt;true|false&gt;  (zip) adds roots for this zip's jars to the baseline instead of checking;
 *                         roots that still cover a class are kept, new ones are the first four package segments
 *     --offline &lt;true|false&gt;, --skipped &lt;true|false&gt;   (any option can also be given as --name=value)
 *         when either is true and the plugin's SBOM is missing (Maven skips SBOM generation offline, and with
 *         -Dcyclonedx.skip), the tool does nothing; otherwise a missing SBOM is an error.
 * </pre>
 * Every embedded component's version must match the version the build resolved for it, if any. Output is
 * reproducible: the serial number is derived from the SBOM's content.
 */
public final class EclipseLinkSbom {

    /** Where third-party code relocated into EclipseLink packages would go; it must be claimed like any other. */
    private static final String RELOCATED_PACKAGES = "org/eclipse/persistence/internal/libraries/";

    private static final String PACKAGING_PROPERTY = "eclipselink:packaging";
    private static final String NOT_IN_ARTIFACT = "not-in-artifact";

    /** Packages that EclipseLink code may use; more can be added with --own. */
    private final List<String> ownPackages = new ArrayList<>(List.of("org/eclipse/persistence/"));
    private final Map<String, String> options = new LinkedHashMap<>();
    private final Map<String, String> claims = new TreeMap<>();
    private final List<String> errors = new ArrayList<>();
    /** groupId:artifactId of a shipped third-party jar to the packages of its classes (--baseline). */
    private final Map<String, Set<String>> baselineFound = new TreeMap<>();

    public static void main(String... args) throws Exception {
        if (args.length == 0) {
            usage("missing mode");
        }
        EclipseLinkSbom tool = new EclipseLinkSbom();
        tool.parse(args);
        if (tool.skipped()) {
            return;
        }
        switch (args[0]) {
            case "jar" -> tool.jar();
            case "zip" -> tool.zip();
            default -> usage("unknown mode " + args[0]);
        }
        if (!tool.errors.isEmpty()) {
            System.err.println("[ERROR] The SBOM does not describe what the artifact ships:");
            tool.errors.forEach(e -> System.err.println("[ERROR]   " + e));
            System.exit(1);
        }
    }

    private static void usage(String message) {
        System.err.println("EclipseLinkSbom: " + message);
        System.err.println("usage: jar --bom <bom.json> --full <bom-full.json> --jar <bundle.jar> [--monitor <monitoring-bom.json>] [options]");
        System.err.println("       zip --bom <bom.json> --full <bom-full.json> --zip <bundle.zip> --out <zip-bom.json> [--main-jar <bundle.jar>] [options]");
        System.err.println("options: --claim <package>=<groupId:artifactId>, --own <package>, --baseline <file>, --update-baseline <true|false>, --offline <true|false>, --skipped <true|false>");
        System.exit(2);
    }

    private void parse(String[] args) {
        for (int i = 1; i < args.length; i++) {
            String name = args[i];
            String value;
            int eq = name.indexOf('=');
            if (name.startsWith("--") && eq > 2) {
                // --name=value, so that Maven passes a boolean expression such as ${session.offline} as a string
                value = name.substring(eq + 1);
                name = name.substring(0, eq);
            } else if (name.startsWith("--") && i + 1 < args.length) {
                value = args[++i];
            } else {
                usage("bad argument " + name);
                return;
            }
            if ("--own".equals(name)) {
                ownPackages.add(directory(value));
            } else if ("--claim".equals(name)) {
                int sep = value.indexOf('=');
                if (sep < 1) {
                    usage("bad claim " + value);
                }
                claims.put(directory(value.substring(0, sep)), value.substring(sep + 1));
            } else {
                options.put(name.substring(2), value);
            }
        }
    }

    private static String directory(String pkg) {
        String dir = pkg.replace('.', '/');
        return dir.endsWith("/") ? dir : dir + "/";
    }

    private String option(String name) {
        String value = options.get(name);
        if (value == null) {
            usage("missing --" + name);
        }
        return value;
    }

    /** True when the plugin's SBOMs are missing because Maven skipped generating them. */
    private boolean skipped() {
        List<String> missing = new ArrayList<>();
        for (String name : List.of("bom", "full")) {
            if (!Files.exists(Paths.get(option(name)))) {
                missing.add(option(name));
            }
        }
        if (missing.isEmpty()) {
            return false;
        }
        if ("true".equals(options.get("offline")) || "true".equals(options.get("skipped"))) {
            System.out.println("[WARNING] SBOM generation was skipped (offline or cyclonedx.skip), so the SBOM is not"
                    + " corrected or checked; missing " + missing);
            return true;
        }
        System.err.println("[ERROR] The CycloneDX SBOM to correct is missing: " + missing);
        System.exit(1);
        return true;
    }

    // ---------------------------------------------------------------- jar

    private void jar() throws IOException {
        Path bomFile = Paths.get(option("bom"));
        JsonObject bom = read(bomFile);
        JsonObject fullBom = read(Paths.get(option("full")));
        Components full = new Components(fullBom);
        Path jar = Paths.get(option("jar"));
        JsonObject root = bom.getJsonObject("metadata").getJsonObject("component");

        Map<String, JsonObject> embedded = new LinkedHashMap<>();
        Archive archive = Archive.read(Files.readAllBytes(jar));
        embedded(embedded, full, archive, ga(root), true, jar.getFileName().toString());
        JsonObject corrected = reproducible(addComponents(bom, embedded.values(), dependencies(fullBom)));
        write(bomFile, corrected);
        System.out.println("[INFO] " + bomFile.getFileName() + ": " + embedded.size()
                + " embedded components added for " + jar.getFileName() + " " + embedded.keySet());
        if (options.containsKey("monitor")) {
            monitor(corrected, fullBom, Paths.get(options.get("monitor")));
        }
    }

    /**
     * Writes the monitoring SBOM: every component of the corrected SBOM as it is, plus every other component of the
     * full SBOM with scope optional and packaging not-in-artifact. Checks that it holds everything the corrected one does.
     */
    private void monitor(JsonObject corrected, JsonObject fullBom, Path out) throws IOException {
        List<JsonObject> others = new ArrayList<>();
        Set<String> shippedRefs = refs(components(corrected));
        for (JsonObject c : components(fullBom)) {
            if (!shippedRefs.contains(c.getString("bom-ref"))) {
                others.add(withProperties(c, Map.of(PACKAGING_PROPERTY, NOT_IN_ARTIFACT), "optional"));
            }
        }
        JsonObject base = Json.createObjectBuilder(fullBom)
                .add("metadata", corrected.getJsonObject("metadata"))
                .add("components", array(others))
                .build();
        JsonObject monitoring = reproducible(addComponents(base, components(corrected), dependencies(fullBom)));

        Set<String> monitoredRefs = refs(components(monitoring));
        for (String ref : shippedRefs) {
            if (!monitoredRefs.contains(ref)) {
                errors.add(out.getFileName() + " is missing " + ref + ", which the distributed SBOM lists");
            }
        }
        write(out, monitoring);
        System.out.println("[INFO] " + out.getFileName() + ": " + shippedRefs.size() + " shipped and " + others.size()
                + " " + NOT_IN_ARTIFACT + " (optional) components, for vulnerability monitoring only");
    }

    /**
     * Adds to {@code embedded} the components embedded in an archive: one per pom.properties other than the archive's
     * own, and, when {@code checkPackages}, one per claim that matches the packages of its classes (any unclaimed
     * foreign package is an error).
     */
    private void embedded(Map<String, JsonObject> embedded, Components full, Archive archive, String own,
                          boolean checkPackages, String where) {
        for (Gav gav : archive.metadata) {
            if (gav.ga().equals(own)) {
                continue;
            }
            JsonObject resolved = full.byGroupArtifact(gav.ga());
            JsonObject component;
            if (resolved == null) {
                component = gav.component();
            } else if (!gav.version().equals(resolved.getString("version", ""))) {
                errors.add(where + " embeds " + gav + " (META-INF/maven), but the build resolved "
                        + gav.ga() + ":" + resolved.getString("version", "?"));
                continue;
            } else {
                component = resolved;
            }
            embedded.putIfAbsent(component.getString("bom-ref"),
                    withProperties(component, Map.of(PACKAGING_PROPERTY, "embedded"), "required"));
        }
        if (checkPackages) {
            for (String ga : claimedPackages(archive.packages, where)) {
                JsonObject component = full.byGroupArtifact(ga);
                if (component == null) {
                    errors.add(ga + " (classes embedded in " + where + ") is not a dependency of the module,"
                            + " so no SBOM component describes it");
                } else {
                    embedded.putIfAbsent(component.getString("bom-ref"),
                            withProperties(component, Map.of(PACKAGING_PROPERTY, "embedded"), "required"));
                }
            }
        }
    }

    /**
     * Checks every package outside EclipseLink's own against the claims, and returns the claimed groupId:artifactIds.
     * An unclaimed package is an error: it is code the SBOM would not mention.
     */
    private Set<String> claimedPackages(Set<String> packages, String artifact) {
        Set<String> claimed = new TreeSet<>();
        Set<String> unclaimed = new TreeSet<>();
        for (String pkg : packages) {
            String dir = pkg + "/";
            if (ownPackages.stream().anyMatch(dir::startsWith) && !dir.startsWith(RELOCATED_PACKAGES)) {
                continue;
            }
            String claim = claims.entrySet().stream()
                    .filter(e -> dir.startsWith(e.getKey()))
                    .map(Map.Entry::getValue).findFirst().orElse(null);
            if (claim != null) {
                claimed.add(claim);
            } else {
                unclaimed.add(pkg.isEmpty() ? "(default package)" : pkg);
            }
        }
        if (!unclaimed.isEmpty()) {
            errors.add(artifact + " contains classes of packages that are not EclipseLink's and that no --claim maps to an"
                    + " upstream component: " + summarize(unclaimed));
        }
        return claimed;
    }

    private static String summarize(Set<String> packages) {
        List<String> list = new ArrayList<>(packages);
        return list.size() <= 10 ? list.toString() : list.subList(0, 10) + " and " + (list.size() - 10) + " more";
    }

    // ---------------------------------------------------------------- zip

    /** A distinct jar shipped in the zip: its component, the paths it occurs at, and what it embeds. */
    private static final class Shipped {
        JsonObject component;
        final List<String> paths = new ArrayList<>();
        final Map<String, JsonObject> nested = new LinkedHashMap<>();
    }

    private void zip() throws IOException {
        JsonObject bom = read(Paths.get(option("bom")));
        JsonObject fullBom = read(Paths.get(option("full")));
        Components full = new Components(fullBom);
        Path zipFile = Paths.get(option("zip"));
        Path out = Paths.get(option("out"));
        String mainJarHash = options.containsKey("main-jar") ? sha256(Files.readAllBytes(Paths.get(options.get("main-jar")))) : null;

        JsonObject jarRoot = bom.getJsonObject("metadata").getJsonObject("component");
        String zipPurl = withType(jarRoot.getString("purl"), "zip");
        JsonObject zipRoot = Json.createObjectBuilder(jarRoot)
                .add("bom-ref", zipPurl).add("purl", zipPurl).remove("hashes")
                .add("hashes", hashes(Files.readAllBytes(zipFile)))
                .build();

        // one entry per distinct jar (by SHA-256), however many paths it occurs at
        Map<String, Shipped> shipped = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zipFile))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                if (e.isDirectory() || !e.getName().endsWith(".jar")) {
                    continue;
                }
                byte[] bytes = in.readAllBytes();
                String hash = sha256(bytes);
                Shipped jar = shipped.get(hash);
                if (jar != null) {
                    jar.paths.add(e.getName());
                    continue;
                }
                jar = new Shipped();
                jar.paths.add(e.getName());
                String where = zipFile.getFileName() + "!/" + e.getName();
                if (hash.equals(mainJarHash)) {
                    jar.component = Json.createObjectBuilder(jarRoot).add("hashes", hashes(bytes)).build();
                    for (JsonObject c : components(bom)) {
                        if ("embedded".equals(property(c, PACKAGING_PROPERTY))) {
                            jar.nested.put(c.getString("bom-ref"), c);
                        }
                    }
                } else {
                    jar.component = full.bySha256(hash);
                    if (jar.component == null) {
                        errors.add(where + " matches no SBOM component (by SHA-256)");
                        continue;
                    }
                    boolean eclipselink = jar.component.getString("group", "").startsWith("org.eclipse.persistence");
                    Archive archive = Archive.read(bytes);
                    embedded(jar.nested, full, archive, ga(jar.component), eclipselink, where);
                    if (!eclipselink) {
                        baselineFound.computeIfAbsent(ga(jar.component), k -> new TreeSet<>()).addAll(archive.packages);
                    }
                }
                shipped.put(hash, jar);
            }
        }

        if (options.containsKey("baseline")) {
            baseline(Paths.get(options.get("baseline")), zipFile.getFileName().toString());
        }

        // bom-refs must be unique across the SBOM: a nested component that is also shipped (or nested elsewhere)
        // gets a bom-ref qualified by the jar that embeds it
        Set<String> used = new LinkedHashSet<>();
        shipped.values().forEach(s -> used.add(s.component.getString("bom-ref")));
        Set<String> shippedRefs = new LinkedHashSet<>(used);
        Map<String, List<String>> fullDependencies = dependencies(fullBom);
        Map<String, Set<String>> dependencies = new LinkedHashMap<>();
        List<JsonObject> components = new ArrayList<>();
        for (Shipped s : shipped.values()) {
            dependencies.put(s.component.getString("bom-ref"), new LinkedHashSet<>());
            // the build's bom-ref of each nested component, to the bom-ref it has in this SBOM
            Map<String, String> nestedRefs = new LinkedHashMap<>();
            List<JsonObject> nested = new ArrayList<>();
            for (JsonObject n : s.nested.values()) {
                String original = n.getString("bom-ref");
                String nestedRef = original;
                if (!used.add(nestedRef)) {
                    nestedRef = nestedRef + "#embedded-in=" + s.component.getString("name");
                    used.add(nestedRef);
                    n = Json.createObjectBuilder(n).add("bom-ref", nestedRef).build();
                }
                nestedRefs.put(original, nestedRef);
                nested.add(n);
            }
            // a nested component keeps its dependencies on the other components of the same jar and on shipped jars
            nestedRefs.forEach((original, nestedRef) -> {
                Set<String> on = new LinkedHashSet<>();
                for (String target : fullDependencies.getOrDefault(original, List.of())) {
                    if (nestedRefs.containsKey(target) && !target.equals(original)) {
                        on.add(nestedRefs.get(target));
                    } else if (shippedRefs.contains(target)) {
                        on.add(target);
                    }
                }
                dependencies.put(nestedRef, on);
            });
            JsonArrayBuilder occurrences = Json.createArrayBuilder();
            s.paths.stream().sorted().forEach(p -> occurrences.add(Json.createObjectBuilder().add("location", p)));
            JsonObjectBuilder b = Json.createObjectBuilder(withProperties(s.component, Map.of(PACKAGING_PROPERTY, "bundled"), "required"))
                    .add("evidence", Json.createObjectBuilder().add("occurrences", occurrences));
            if (!nested.isEmpty()) {
                b.add("components", array(nested));
            }
            components.add(b.build());
        }
        // keep the dependencies between shipped jars that the build knows about
        for (String ref : shippedRefs) {
            for (String on : fullDependencies.getOrDefault(ref, List.of())) {
                if (shippedRefs.contains(on) && !on.equals(ref)) {
                    dependencies.get(ref).add(on);
                }
            }
        }
        dependencies.put(zipPurl, new LinkedHashSet<>(shippedRefs));

        JsonObject metadata = Json.createObjectBuilder(bom.getJsonObject("metadata")).add("component", zipRoot).build();
        JsonObject zipBom = reproducible(Json.createObjectBuilder(bom)
                .add("metadata", metadata)
                .add("components", array(components))
                .add("dependencies", dependencyArray(dependencies))
                .build());
        write(out, zipBom);
        int paths = shipped.values().stream().mapToInt(s -> s.paths.size()).sum();
        System.out.println("[INFO] " + out.getFileName() + ": " + shipped.size() + " distinct jars (" + paths
                + " entries) of " + zipFile.getFileName() + " described");
    }

    /**
     * Checks the third-party jars of the zip against the package baseline, or updates their entries in it.
     * The file is a YAML map of groupId:artifactId to a list of package roots (dotted names). Only that form is
     * read: comments, "key:" lines and "  - root" lines.
     */
    private void baseline(Path file, String zipName) throws IOException {
        Map<String, Set<String>> baseline = new TreeMap<>();
        if (Files.exists(file)) {
            Set<String> roots = null;
            int n = 0;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                n++;
                String text = line.strip();
                if (text.isEmpty() || text.startsWith("#") || "---".equals(text)) {
                    continue;
                }
                if (!Character.isWhitespace(line.charAt(0)) && text.endsWith(":")) {
                    roots = new TreeSet<>();
                    baseline.put(unquote(text.substring(0, text.length() - 1)), roots);
                } else if (roots != null && text.startsWith("- ")) {
                    roots.add(unquote(text.substring(2)).replace('.', '/'));
                } else {
                    errors.add(file.getFileName() + ":" + n + ": expected \"groupId:artifactId:\" or \"  - package.root\", was: " + text);
                }
            }
        }
        if ("true".equals(options.get("update-baseline"))) {
            baselineFound.forEach((ga, found) -> {
                Set<String> old = baseline.getOrDefault(ga, Set.of());
                Set<String> roots = new TreeSet<>();
                for (String pkg : found) {
                    String root = old.stream().filter(r -> covers(r, pkg)).findFirst().orElse(null);
                    roots.add(root != null ? root : prefix(pkg));
                }
                roots.removeIf(r -> roots.stream().anyMatch(o -> !o.equals(r) && covers(o, r)));
                baseline.put(ga, roots);
            });
            StringBuilder text = new StringBuilder()
                    .append("# Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.\n")
                    .append("# SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause\n")
                    .append("# Generated by bundles/src/main/sbom/EclipseLinkSbom.java (written with the assistance of Claude Code (Anthropic))\n")
                    .append("#\n")
                    .append("# Package baseline of the third-party jars shipped in the EclipseLink zips (#3061).\n")
                    .append("# groupId:artifactId: the package roots its classes may be in; a root covers its subpackages.\n")
                    .append("# The build fails when a shipped third-party jar has no entry, or has classes outside its roots:\n")
                    .append("# they may be code merged from another component without Maven metadata, which the SBOM would\n")
                    .append("# not list. Check what the jar contains, then update with\n")
                    .append("#   mvn package -pl bundles/eclipselink,bundles/moxy-standalone -Dsbom.updateBaseline=true\n")
                    .append("# and review the diff. Roots can be edited by hand; an update keeps roots that still match.\n");
            baseline.forEach((ga, roots) -> {
                text.append(ga).append(":\n");
                roots.forEach(r -> text.append("  - ").append(r.replace('/', '.')).append('\n'));
            });
            Files.writeString(file, text, StandardCharsets.UTF_8);
            System.out.println("[INFO] " + file.getFileName() + ": updated " + baselineFound.size() + " entries for " + zipName);
            return;
        }
        baselineFound.forEach((ga, found) -> {
            Set<String> roots = baseline.get(ga);
            if (roots == null) {
                errors.add(zipName + " ships " + ga + ", which has no entry in " + file.getFileName()
                        + "; check what it contains, then update the baseline (-Dsbom.updateBaseline=true)");
                return;
            }
            Set<String> unexpected = new TreeSet<>();
            for (String pkg : found) {
                if (roots.stream().noneMatch(r -> covers(r, pkg))) {
                    unexpected.add(pkg);
                }
            }
            if (!unexpected.isEmpty()) {
                errors.add(ga + " in " + zipName + " has classes in packages outside its roots in " + file.getFileName()
                        + ": " + summarize(unexpected) + "; they may be code embedded from another component."
                        + " Identify it (--claim, or Maven metadata), then update the baseline (-Dsbom.updateBaseline=true)");
            }
        });
    }

    /** Whether package root (slashed) covers package pkg: the same package or one of its subpackages. */
    private static boolean covers(String root, String pkg) {
        return pkg.equals(root) || pkg.startsWith(root + "/");
    }

    /** The first four segments of a package (com/sun/tools/xjc for com/sun/tools/xjc/api/util). */
    private static String prefix(String pkg) {
        String[] parts = pkg.isEmpty() ? new String[] {"(default package)"} : pkg.split("/");
        return String.join("/", java.util.Arrays.copyOf(parts, Math.min(4, parts.length)));
    }

    private static String unquote(String s) {
        s = s.strip();
        return s.length() > 1 && (s.startsWith("\"") && s.endsWith("\"") || s.startsWith("'") && s.endsWith("'"))
                ? s.substring(1, s.length() - 1) : s;
    }

    // ---------------------------------------------------------------- archives

    private record Gav(String group, String artifact, String version) {
        String ga() {
            return group + ":" + artifact;
        }

        JsonObject component() {
            String purl = "pkg:maven/" + group + "/" + artifact + "@" + version + "?type=jar";
            return Json.createObjectBuilder()
                    .add("type", "library").add("bom-ref", purl)
                    .add("group", group).add("name", artifact).add("version", version).add("purl", purl)
                    .build();
        }

        @Override
        public String toString() {
            return group + ":" + artifact + ":" + version;
        }
    }

    /** The class packages of a jar and the Maven coordinates recorded in its META-INF/maven pom.properties files. */
    private static final class Archive {
        final Set<String> packages = new TreeSet<>();
        final List<Gav> metadata = new ArrayList<>();

        static Archive read(byte[] jar) throws IOException {
            Archive archive = new Archive();
            try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(jar))) {
                for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                    String name = e.getName();
                    String[] parts = name.split("/");
                    if (name.startsWith("META-INF/maven/") && name.endsWith("/pom.properties") && parts.length == 5) {
                        Properties p = new Properties();
                        p.load(new ByteArrayInputStream(in.readAllBytes()));
                        archive.metadata.add(new Gav(p.getProperty("groupId", parts[2]),
                                p.getProperty("artifactId", parts[3]), p.getProperty("version", "")));
                    } else {
                        addPackage(archive.packages, name);
                    }
                }
            }
            archive.metadata.sort((a, b) -> a.toString().compareTo(b.toString()));
            return archive;
        }
    }

    /** Adds the package of a class entry, ignoring module-info and the META-INF/versions prefix. */
    private static void addPackage(Set<String> packages, String name) {
        if (!name.endsWith(".class")) {
            return;
        }
        if (name.startsWith("META-INF/versions/")) {
            int slash = name.indexOf('/', "META-INF/versions/".length());
            name = name.substring(slash + 1);
        } else if (name.startsWith("META-INF/")) {
            return;
        }
        if (name.endsWith("module-info.class")) {
            return;
        }
        int slash = name.lastIndexOf('/');
        packages.add(slash < 0 ? "" : name.substring(0, slash));
    }

    // ---------------------------------------------------------------- JSON helpers

    /** Components of the SBOM, indexed by groupId:artifactId and by SHA-256. */
    private static final class Components {
        private final Map<String, JsonObject> byGa = new LinkedHashMap<>();
        private final Map<String, JsonObject> bySha = new LinkedHashMap<>();

        Components(JsonObject bom) {
            for (JsonObject c : components(bom)) {
                byGa.putIfAbsent(ga(c), c);
                if (c.containsKey("hashes")) {
                    for (JsonObject h : c.getJsonArray("hashes").getValuesAs(JsonObject.class)) {
                        if ("SHA-256".equals(h.getString("alg"))) {
                            bySha.putIfAbsent(h.getString("content").toLowerCase(), c);
                        }
                    }
                }
            }
        }

        JsonObject byGroupArtifact(String ga) {
            return byGa.get(ga);
        }

        JsonObject bySha256(String sha) {
            return bySha.get(sha);
        }
    }

    private static String ga(JsonObject component) {
        return component.getString("group", "") + ":" + component.getString("name");
    }

    private static List<JsonObject> components(JsonObject bom) {
        JsonArray array = bom.getJsonArray("components");
        return array == null ? List.of() : array.getValuesAs(JsonObject.class);
    }

    private static Set<String> refs(Collection<JsonObject> components) {
        Set<String> refs = new LinkedHashSet<>();
        components.forEach(c -> refs.add(c.getString("bom-ref")));
        return refs;
    }

    private static Map<String, List<String>> dependencies(JsonObject bom) {
        Map<String, List<String>> map = new LinkedHashMap<>();
        JsonArray deps = bom.getJsonArray("dependencies");
        if (deps != null) {
            for (JsonObject d : deps.getValuesAs(JsonObject.class)) {
                List<String> on = new ArrayList<>();
                JsonArray dependsOn = d.getJsonArray("dependsOn");
                if (dependsOn != null) {
                    dependsOn.getValuesAs(JsonString.class).forEach(s -> on.add(s.getString()));
                }
                map.put(d.getString("ref"), on);
            }
        }
        return map;
    }

    private static JsonArray dependencyArray(Map<String, Set<String>> dependencies) {
        JsonArrayBuilder deps = Json.createArrayBuilder();
        dependencies.forEach((ref, on) -> {
            JsonArrayBuilder a = Json.createArrayBuilder();
            on.forEach(a::add);
            deps.add(Json.createObjectBuilder().add("ref", ref).add("dependsOn", a));
        });
        return deps.build();
    }

    private static String property(JsonObject component, String name) {
        JsonArray props = component.getJsonArray("properties");
        if (props != null) {
            for (JsonObject p : props.getValuesAs(JsonObject.class)) {
                if (name.equals(p.getString("name", null))) {
                    return p.getString("value", null);
                }
            }
        }
        return null;
    }

    /** A copy of the component with the given scope and properties (replacing properties of the same name). */
    private static JsonObject withProperties(JsonObject component, Map<String, String> props, String scope) {
        JsonArrayBuilder all = Json.createArrayBuilder();
        JsonArray existing = component.getJsonArray("properties");
        if (existing != null) {
            for (JsonObject p : existing.getValuesAs(JsonObject.class)) {
                if (!props.containsKey(p.getString("name", ""))) {
                    all.add(p);
                }
            }
        }
        new TreeMap<>(props).forEach((k, v) -> all.add(Json.createObjectBuilder().add("name", k).add("value", v)));
        return Json.createObjectBuilder(component).add("scope", scope).add("properties", all).build();
    }

    /**
     * The SBOM with the given components added (replacing ones with the same bom-ref), each a dependency of the root
     * and each with its own dependencies from {@code graph} (the build's dependency graph) on components of the SBOM.
     */
    private static JsonObject addComponents(JsonObject bom, Collection<JsonObject> added, Map<String, List<String>> graph) {
        Map<String, JsonObject> byRef = new LinkedHashMap<>();
        components(bom).forEach(c -> byRef.put(c.getString("bom-ref"), c));
        added.forEach(c -> byRef.put(c.getString("bom-ref"), c));

        String rootRef = bom.getJsonObject("metadata").getJsonObject("component").getString("bom-ref");
        Map<String, Set<String>> dependencies = new LinkedHashMap<>();
        dependencies(bom).forEach((ref, on) -> dependencies.put(ref, new LinkedHashSet<>(on)));
        dependencies.computeIfAbsent(rootRef, r -> new LinkedHashSet<>()).addAll(refs(added));
        for (String ref : refs(added)) {
            Set<String> on = dependencies.computeIfAbsent(ref, r -> new LinkedHashSet<>());
            for (String target : graph.getOrDefault(ref, List.of())) {
                if (byRef.containsKey(target) && !target.equals(ref)) {
                    on.add(target);
                }
            }
        }
        return Json.createObjectBuilder(bom)
                .add("components", array(byRef.values()))
                .add("dependencies", dependencyArray(dependencies))
                .build();
    }

    /** The SBOM with a serial number derived from its content, so that the same inputs give the same output. */
    private static JsonObject reproducible(JsonObject bom) {
        byte[] content = json(Json.createObjectBuilder(bom).remove("serialNumber").build());
        return Json.createObjectBuilder(bom).add("serialNumber", "urn:uuid:" + UUID.nameUUIDFromBytes(content)).build();
    }

    private static JsonArray array(Collection<JsonObject> values) {
        JsonArrayBuilder b = Json.createArrayBuilder();
        values.forEach(b::add);
        return b.build();
    }

    private static String withType(String purl, String type) {
        int q = purl.indexOf('?');
        String base = q < 0 ? purl : purl.substring(0, q);
        return base + "?type=" + type;
    }

    private static JsonArray hashes(byte[] bytes) {
        JsonArrayBuilder b = Json.createArrayBuilder();
        for (String alg : List.of("SHA-1", "SHA-256", "SHA-512")) {
            b.add(Json.createObjectBuilder().add("alg", alg).add("content", digest(alg, bytes)));
        }
        return b.build();
    }

    private static String sha256(byte[] bytes) {
        return digest("SHA-256", bytes);
    }

    private static String digest(String alg, byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance(alg).digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JsonObject read(Path file) throws IOException {
        try (Reader r = Files.newBufferedReader(file); JsonReader reader = Json.createReader(r)) {
            return reader.readObject();
        }
    }

    private static byte[] json(JsonObject json) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (JsonWriter writer = Json.createWriterFactory(Map.of(JsonGenerator.PRETTY_PRINTING, true))
                .createWriter(out, StandardCharsets.UTF_8)) {
            writer.writeObject(json);
        }
        return out.toByteArray();
    }

    private static void write(Path file, JsonObject json) throws IOException {
        Files.write(file, json(json));
    }
}
