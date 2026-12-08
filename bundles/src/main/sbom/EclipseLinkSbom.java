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

import java.io.IOException;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import jakarta.json.JsonWriter;
import jakarta.json.stream.JsonGenerator;

/**
 * Makes the CycloneDX SBOMs of the EclipseLink distribution bundles describe what they actually ship,
 * and fails the build when an artifact contains something its SBOM does not list (eclipse-ee4j/eclipselink#3061).
 * <p>
 * The CycloneDX Maven plugin describes a module by its Maven dependencies. The bundles do not ship what their
 * dependencies say: {@code eclipselink.jar} embeds provided-scope modules and third-party code such as
 * {@code commonj.sdo}, and the zips ship a chosen set of jars. This tool reads the plugin's SBOMs and the built
 * artifacts, and writes SBOMs that match the artifacts.
 * <p>
 * It runs as a single-file source program ({@code java -cp <jakarta.json-api>:<parsson> EclipseLinkSbom.java ...})
 * so that the build needs no extra module or plugin.
 * <pre>
 * jar --bom &lt;bom.json&gt; --full &lt;bom-full.json&gt; --jar &lt;bundle.jar&gt; [--monitor &lt;monitoring-bom.json&gt;] [--claim &lt;package&gt;=&lt;groupId:artifactId&gt;]... [--own &lt;package&gt;]...
 *     Adds the modules and third-party code embedded in the jar to bom.json (in place). Embedded modules are
 *     found from META-INF/maven/&lt;groupId&gt;/&lt;artifactId&gt;/pom.properties, third-party code from its packages,
 *     which must be claimed by a component of bom-full.json. Fails on an unclaimed third-party package.
 *     With --monitor, also writes a monitoring SBOM: bom.json plus every other component of bom-full.json
 *     (provided-scope dependencies, which the user supplies, and modules shipped only in the zip) with scope optional and
 *     packaging not-in-artifact. It is meant for vulnerability
 *     monitoring (for example sbom.eclipse.org) and is not attached to the build, so it is not distributed.
 * zip --bom &lt;bom.json&gt; --full &lt;bom-full.json&gt; --zip &lt;bundle.zip&gt; --out &lt;zip-bom.json&gt; [--main-jar &lt;bundle.jar&gt;] [--claim ...]... [--own ...]...
 *     Writes the SBOM of the zip: every jar in it, matched to a component of bom-full.json by SHA-256 hash, and
 *     the main jar, described by bom.json, with its embedded components nested in it. Fails when a jar in the
 *     zip has no component, or when an EclipseLink jar in it contains unclaimed third-party packages.
 * --own &lt;package&gt; names another package prefix that holds EclipseLink's own code (for example _dbws).
 * </pre>
 */
public final class EclipseLinkSbom {

    /** Packages that EclipseLink code may use; more can be added with --own. */
    private final List<String> ownPackages = new ArrayList<>(List.of("org/eclipse/persistence/"));

    /** Where third-party code relocated into EclipseLink packages would go; it must be claimed like any other. */
    private static final String RELOCATED_PACKAGES = "org/eclipse/persistence/internal/libraries/";

    private static final String PACKAGING_PROPERTY = "eclipselink:packaging";
    private static final String PATH_PROPERTY = "eclipselink:path";
    private static final String NOT_SHIPPED = "not-in-artifact";

    private final Map<String, String> options = new LinkedHashMap<>();
    private final Map<String, String> claims = new TreeMap<>();
    private final List<String> errors = new ArrayList<>();

    public static void main(String... args) throws Exception {
        if (args.length == 0) {
            usage("missing mode");
        }
        EclipseLinkSbom tool = new EclipseLinkSbom();
        tool.parse(args);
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
        System.err.println("usage: jar --bom <bom.json> --full <bom-full.json> --jar <bundle.jar> [--monitor <monitoring-bom.json>] [--claim <package>=<groupId:artifactId>]... [--own <package>]...");
        System.err.println("       zip --bom <bom.json> --full <bom-full.json> --zip <bundle.zip> --out <zip-bom.json> [--main-jar <bundle.jar>] [--claim ...]... [--own ...]...");
        System.exit(2);
    }

    private void parse(String[] args) {
        for (int i = 1; i < args.length; i++) {
            String name = args[i];
            if (!name.startsWith("--") || i + 1 == args.length) {
                usage("bad argument " + name);
            }
            String value = args[++i];
            if ("--own".equals(name)) {
                String prefix = value.replace('.', '/');
                ownPackages.add(prefix.endsWith("/") ? prefix : prefix + "/");
            } else if ("--claim".equals(name)) {
                int eq = value.indexOf('=');
                if (eq < 1) {
                    usage("bad claim " + value);
                }
                String prefix = value.substring(0, eq).replace('.', '/');
                claims.put(prefix.endsWith("/") ? prefix : prefix + "/", value.substring(eq + 1));
            } else {
                options.put(name.substring(2), value);
            }
        }
    }

    private String option(String name) {
        String value = options.get(name);
        if (value == null) {
            usage("missing --" + name);
        }
        return value;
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
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            for (String ga : embeddedModules(zip, root.getString("group", "") + ":" + root.getString("name"))) {
                addEmbedded(embedded, full, ga, "embedded module listed in " + jar.getFileName() + " META-INF/maven");
            }
            for (String ga : claimedPackages(packagesOf(zip), jar.getFileName().toString())) {
                addEmbedded(embedded, full, ga, "classes embedded in " + jar.getFileName());
            }
        }
        JsonObject corrected = addComponents(bom, embedded.values());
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
        Set<String> shippedRefs = new LinkedHashSet<>();
        components(corrected).forEach(c -> shippedRefs.add(c.getString("bom-ref")));
        for (JsonObject c : components(fullBom)) {
            if (!shippedRefs.contains(c.getString("bom-ref"))) {
                others.add(withProperties(c, Map.of(PACKAGING_PROPERTY, NOT_SHIPPED), "optional"));
            }
        }
        JsonObject base = Json.createObjectBuilder(fullBom)
                .add("metadata", corrected.getJsonObject("metadata"))
                .add("components", array(others))
                .add("serialNumber", "urn:uuid:" + UUID.randomUUID())
                .build();
        JsonObject monitoring = addComponents(base, components(corrected));

        Set<String> monitoredRefs = new LinkedHashSet<>();
        components(monitoring).forEach(c -> monitoredRefs.add(c.getString("bom-ref")));
        for (String ref : shippedRefs) {
            if (!monitoredRefs.contains(ref)) {
                errors.add(out.getFileName() + " is missing " + ref + ", which " + "the distributed SBOM lists");
            }
        }
        write(out, monitoring);
        System.out.println("[INFO] " + out.getFileName() + ": " + shippedRefs.size() + " shipped and " + others.size()
                + " not-in-artifact (optional) components, for vulnerability monitoring only");
    }

    private void addEmbedded(Map<String, JsonObject> embedded, Components full, String ga, String why) {
        JsonObject component = full.byGroupArtifact(ga);
        if (component == null) {
            errors.add(ga + " (" + why + ") is not a dependency of the module, so no SBOM component describes it");
        } else {
            embedded.putIfAbsent(ga, withProperties(component, Map.of(PACKAGING_PROPERTY, "embedded"), "required"));
        }
    }

    /** The groupId:artifactId of every module whose pom.properties the jar carries, except the jar's own. */
    private static Set<String> embeddedModules(ZipFile zip, String own) {
        Set<String> modules = new TreeSet<>();
        zip.stream().map(ZipEntry::getName)
                .filter(n -> n.startsWith("META-INF/maven/") && n.endsWith("/pom.properties"))
                .forEach(n -> {
                    String[] parts = n.split("/");
                    if (parts.length == 5) {
                        modules.add(parts[2] + ":" + parts[3]);
                    }
                });
        modules.remove(own);
        return modules;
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

    /** The packages of the classes in a jar, ignoring module-info and the META-INF/versions prefix. */
    private static Set<String> packagesOf(ZipFile zip) {
        Set<String> packages = new TreeSet<>();
        zip.stream().map(ZipEntry::getName).forEach(n -> addPackage(packages, n));
        return packages;
    }

    private static Set<String> packagesOf(byte[] jar) throws IOException {
        Set<String> packages = new TreeSet<>();
        try (ZipInputStream in = new ZipInputStream(new java.io.ByteArrayInputStream(jar))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                addPackage(packages, e.getName());
            }
        }
        return packages;
    }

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

    // ---------------------------------------------------------------- zip

    private void zip() throws IOException, NoSuchAlgorithmException {
        JsonObject bom = read(Paths.get(option("bom")));
        Components full = new Components(read(Paths.get(option("full"))));
        Path zipFile = Paths.get(option("zip"));
        Path out = Paths.get(option("out"));
        String mainJarHash = options.containsKey("main-jar") ? sha256(Files.readAllBytes(Paths.get(options.get("main-jar")))) : null;

        JsonObject jarRoot = bom.getJsonObject("metadata").getJsonObject("component");
        String zipPurl = withType(jarRoot.getString("purl"), "zip");
        JsonObject zipRoot = Json.createObjectBuilder(jarRoot)
                .add("bom-ref", zipPurl).add("purl", zipPurl).remove("hashes")
                .add("hashes", hashes(Files.readAllBytes(zipFile)))
                .build();

        Map<String, JsonObject> shipped = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zipFile))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                if (e.isDirectory() || !e.getName().endsWith(".jar")) {
                    continue;
                }
                byte[] bytes = in.readAllBytes();
                String hash = sha256(bytes);
                Map<String, String> props = Map.of(PACKAGING_PROPERTY, "bundled", PATH_PROPERTY, e.getName());
                if (hash.equals(mainJarHash)) {
                    shipped.put(e.getName(), mainJar(bom, jarRoot, bytes, props));
                    continue;
                }
                JsonObject component = full.bySha256(hash);
                if (component == null) {
                    errors.add(zipFile.getFileName() + "!/" + e.getName() + " matches no SBOM component (by SHA-256)");
                    continue;
                }
                JsonObject described = withProperties(component, props, "required");
                if (component.getString("group", "").startsWith("org.eclipse.persistence")) {
                    Map<String, JsonObject> nested = new LinkedHashMap<>();
                    for (String ga : claimedPackages(packagesOf(bytes), e.getName())) {
                        addEmbedded(nested, full, ga, "classes embedded in " + e.getName());
                    }
                    if (!nested.isEmpty()) {
                        described = Json.createObjectBuilder(described).add("components", array(nested.values())).build();
                    }
                }
                shipped.put(e.getName(), described);
            }
        }

        JsonArrayBuilder rootDeps = Json.createArrayBuilder();
        JsonArrayBuilder dependencies = Json.createArrayBuilder();
        for (JsonObject c : shipped.values()) {
            rootDeps.add(c.getString("bom-ref"));
            JsonArrayBuilder inner = Json.createArrayBuilder();
            if (c.containsKey("components")) {
                c.getJsonArray("components").getValuesAs(JsonObject.class).forEach(n -> inner.add(n.getString("bom-ref")));
            }
            dependencies.add(Json.createObjectBuilder().add("ref", c.getString("bom-ref")).add("dependsOn", inner));
        }
        dependencies.add(Json.createObjectBuilder().add("ref", zipPurl).add("dependsOn", rootDeps));

        JsonObject metadata = Json.createObjectBuilder(bom.getJsonObject("metadata")).add("component", zipRoot).build();
        JsonObject zipBom = Json.createObjectBuilder(bom)
                .add("serialNumber", "urn:uuid:" + UUID.randomUUID())
                .add("metadata", metadata)
                .add("components", array(shipped.values()))
                .add("dependencies", dependencies)
                .build();
        write(out, zipBom);
        System.out.println("[INFO] " + out.getFileName() + ": " + shipped.size() + " jars of " + zipFile.getFileName()
                + " described");
    }

    /** The main jar as a component of the zip SBOM, with the components embedded in it (per bom.json) nested. */
    private static JsonObject mainJar(JsonObject bom, JsonObject jarRoot, byte[] bytes, Map<String, String> props) {
        List<JsonObject> nested = new ArrayList<>();
        for (JsonObject c : components(bom)) {
            if ("embedded".equals(property(c, PACKAGING_PROPERTY))) {
                nested.add(c);
            }
        }
        JsonObjectBuilder b = Json.createObjectBuilder(withProperties(jarRoot, props, "required"))
                .add("hashes", hashes(bytes));
        if (!nested.isEmpty()) {
            b.add("components", array(nested));
        }
        return b.build();
    }

    // ---------------------------------------------------------------- JSON helpers

    /** Components of the SBOM, indexed by groupId:artifactId and by SHA-256. */
    private static final class Components {
        private final Map<String, JsonObject> byGa = new LinkedHashMap<>();
        private final Map<String, JsonObject> bySha = new LinkedHashMap<>();

        Components(JsonObject bom) {
            for (JsonObject c : components(bom)) {
                byGa.putIfAbsent(c.getString("group", "") + ":" + c.getString("name"), c);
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

    private static List<JsonObject> components(JsonObject bom) {
        JsonArray array = bom.getJsonArray("components");
        return array == null ? List.of() : array.getValuesAs(JsonObject.class);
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

    /** bom.json with the given components added (replacing ones with the same bom-ref), each a dependency of the root. */
    private static JsonObject addComponents(JsonObject bom, java.util.Collection<JsonObject> added) {
        Map<String, JsonObject> byRef = new LinkedHashMap<>();
        components(bom).forEach(c -> byRef.put(c.getString("bom-ref"), c));
        added.forEach(c -> byRef.put(c.getString("bom-ref"), c));

        String rootRef = bom.getJsonObject("metadata").getJsonObject("component").getString("bom-ref");
        Set<String> addedRefs = new LinkedHashSet<>();
        added.forEach(c -> addedRefs.add(c.getString("bom-ref")));
        JsonArrayBuilder dependencies = Json.createArrayBuilder();
        Set<String> seen = new LinkedHashSet<>();
        JsonArray existing = bom.getJsonArray("dependencies");
        if (existing != null) {
            for (JsonObject d : existing.getValuesAs(JsonObject.class)) {
                seen.add(d.getString("ref"));
                if (rootRef.equals(d.getString("ref"))) {
                    Set<String> on = new LinkedHashSet<>();
                    JsonArray dependsOn = d.getJsonArray("dependsOn");
                    if (dependsOn != null) {
                        dependsOn.getValuesAs(JsonString.class).forEach(s -> on.add(s.getString()));
                    }
                    on.addAll(addedRefs);
                    JsonArrayBuilder a = Json.createArrayBuilder();
                    on.forEach(a::add);
                    d = Json.createObjectBuilder(d).add("dependsOn", a).build();
                }
                dependencies.add(d);
            }
        }
        for (String ref : addedRefs) {
            if (seen.add(ref)) {
                dependencies.add(Json.createObjectBuilder().add("ref", ref).add("dependsOn", JsonValue.EMPTY_JSON_ARRAY));
            }
        }
        return Json.createObjectBuilder(bom)
                .add("components", array(byRef.values()))
                .add("dependencies", dependencies)
                .build();
    }

    private static JsonArray array(java.util.Collection<JsonObject> values) {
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
        for (String[] alg : new String[][] {{"SHA-1", "SHA-1"}, {"SHA-256", "SHA-256"}, {"SHA-512", "SHA-512"}}) {
            b.add(Json.createObjectBuilder().add("alg", alg[0]).add("content", digest(alg[1], bytes)));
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

    private static void write(Path file, JsonObject json) throws IOException {
        try (OutputStream out = Files.newOutputStream(file);
             JsonWriter writer = Json.createWriterFactory(Map.of(JsonGenerator.PRETTY_PRINTING, true)).createWriter(out)) {
            writer.writeObject(json);
        }
    }
}
