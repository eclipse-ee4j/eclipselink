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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.tools.ToolProvider;

import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonString;

/**
 * Regression tests for {@code bundles/src/main/sbom/EclipseLinkSbom.java} (eclipse-ee4j/eclipselink#3061).
 * <p>
 * Builds small jars, zips and SBOMs in a temporary directory, runs the tool on them as the build does, and checks the
 * SBOMs it writes. The first test starts the tool from its source file, as the build does. The other tests run classes
 * that are compiled once, because each start from the source file compiles it again. Run as a single-file source program:
 * {@code java -cp <jakarta.json-api>:<parsson> EclipseLinkSbomTest.java <EclipseLinkSbom.java>}.
 * Exits with 1 when a test fails.
 */
public final class EclipseLinkSbomTest {

    private static final String EL = "org.eclipse.persistence";
    private static final String V = "6.0.0";

    private final Path tool;
    /** Class path of the tool: its compiled classes and the libraries it needs. */
    private final String toolClassPath;
    private final Path dir;
    private final List<String> failures = new ArrayList<>();
    private int tests;

    private EclipseLinkSbomTest(Path tool, Path dir) throws IOException {
        this.tool = tool;
        this.toolClassPath = compile(tool, Files.createDirectory(dir.resolve("tool-classes")));
        this.dir = dir;
    }

    public static void main(String... args) throws Exception {
        if (args.length != 1) {
            System.err.println("usage: EclipseLinkSbomTest <EclipseLinkSbom.java>");
            System.exit(2);
        }
        EclipseLinkSbomTest t = new EclipseLinkSbomTest(Paths.get(args[0]).toAbsolutePath(),
                Files.createTempDirectory("eclipselink-sbom-test"));
        List<Test> all = List.of(
                t::jarAddsEmbeddedModulesAndClaims,
                t::jarRejectsEmbeddedVersionThatDiffersFromResolved,
                t::jarRejectsUnclaimedForeignPackage,
                t::monitorIsSupersetWithOptionalExtras,
                t::zipListsComponentsEmbeddedInThirdPartyJars,
                t::zipKeepsDependenciesBetweenShippedJars,
                t::zipRecordsOneComponentPerJarWithAllLocations,
                t::zipFailsOnUnknownJar,
                t::outputIsReproducible,
                t::missingSbomIsSkippedOnlyWhenGenerationWasSkipped,
                t::baselineCatchesCodeMergedWithoutMetadata,
                t::embeddedComponentsKeepTheirDependencies);
        for (Test test : all) {
            try {
                test.run();
            } catch (Exception | AssertionError e) {
                t.failures.add("test " + t.tests + ": " + e);
            }
        }
        System.out.println("[INFO] EclipseLinkSbomTest: " + t.tests + " tests, " + t.failures.size() + " failures");
        t.failures.forEach(f -> System.err.println("[ERROR]   " + f));
        System.exit(t.failures.isEmpty() ? 0 : 1);
    }

    // ---------------------------------------------------------------- tests

    @FunctionalInterface
    private interface Test {
        void run() throws Exception;
    }

    private void jarAddsEmbeddedModulesAndClaims() throws Exception {
        Path d = test("jar adds embedded modules and claimed third-party code");
        Path jar = jar(d, "eclipselink.jar", Map.of(
                "META-INF/maven/" + EL + "/eclipselink/pom.properties", pom(EL, "eclipselink", V),
                "META-INF/maven/" + EL + "/org.eclipse.persistence.core/pom.properties", pom(EL, "org.eclipse.persistence.core", V),
                "org/eclipse/persistence/Version.class", "x",
                "org/example/embedded/Widget.class", "x"));
        Path bom = write(d, "bom.json", bom(root(EL, "eclipselink"), List.of(), Map.of()));
        Path full = write(d, "bom-full.json", bom(root(EL, "eclipselink"),
                List.of(component(EL, "org.eclipse.persistence.core", V, null), component("org.example", "embedded", "1.0", null)), Map.of()));
        Result r = runFromSource("jar", "--bom", bom, "--full", full, "--jar", jar, "--claim", "org.example.embedded=org.example:embedded");
        expect(r.code == 0, "exit 0, was " + r.code + ": " + r.err);
        JsonObject out = read(bom);
        expect(names(out).containsAll(List.of("org.eclipse.persistence.core", "embedded")), "components " + names(out));
        expect(!names(out).contains("eclipselink"), "the jar's own module is not a component of itself");
    }

    private void jarRejectsEmbeddedVersionThatDiffersFromResolved() throws Exception {
        Path d = test("jar rejects an embedded version that differs from the resolved one");
        Path jar = jar(d, "eclipselink.jar", Map.of(
                "META-INF/maven/" + EL + "/org.eclipse.persistence.moxy/pom.properties", pom(EL, "org.eclipse.persistence.moxy", "2.7.0"),
                "org/eclipse/persistence/Version.class", "x"));
        Path bom = write(d, "bom.json", bom(root(EL, "eclipselink"), List.of(), Map.of()));
        Path full = write(d, "bom-full.json", bom(root(EL, "eclipselink"),
                List.of(component(EL, "org.eclipse.persistence.moxy", V, null)), Map.of()));
        Result r = run("jar", "--bom", bom, "--full", full, "--jar", jar);
        expect(r.code == 1, "exit 1, was " + r.code);
        expect(r.err.contains("org.eclipse.persistence.moxy:2.7.0") && r.err.contains(V), "message names both versions: " + r.err);
    }

    private void jarRejectsUnclaimedForeignPackage() throws Exception {
        Path d = test("jar rejects third-party classes that no claim maps, including relocated ones");
        Path jar = jar(d, "eclipselink.jar", Map.of(
                "org/eclipse/persistence/Version.class", "x",
                "org/eclipse/persistence/internal/libraries/asm/ClassReader.class", "x",
                "org/objectweb/asm/ClassReader.class", "x"));
        Path bom = write(d, "bom.json", bom(root(EL, "eclipselink"), List.of(), Map.of()));
        Result r = run("jar", "--bom", bom, "--full", bom, "--jar", jar);
        expect(r.code == 1, "exit 1, was " + r.code);
        expect(r.err.contains("org/objectweb/asm") && r.err.contains("org/eclipse/persistence/internal/libraries/asm"),
                "message names both packages: " + r.err);
    }

    private void monitorIsSupersetWithOptionalExtras() throws Exception {
        Path d = test("monitoring SBOM holds every shipped component plus the others as optional");
        Path jar = jar(d, "eclipselink.jar", Map.of("org/eclipse/persistence/Version.class", "x"));
        JsonObject api = component("jakarta.persistence", "jakarta.persistence-api", "4.0.0", null);
        JsonObject driver = component("com.oracle.database.jdbc", "ojdbc11", "23.3", null);
        Path bom = write(d, "bom.json", bom(root(EL, "eclipselink"), List.of(api), Map.of()));
        Path full = write(d, "bom-full.json", bom(root(EL, "eclipselink"), List.of(api, driver), Map.of()));
        Path monitor = d.resolve("monitor.json");
        Result r = run("jar", "--bom", bom, "--full", full, "--jar", jar, "--monitor", monitor);
        expect(r.code == 0, "exit 0, was " + r.code + ": " + r.err);
        JsonObject m = read(monitor);
        expect(names(m).containsAll(List.of("jakarta.persistence-api", "ojdbc11")), "components " + names(m));
        JsonObject o = find(m, "ojdbc11");
        expect(o != null && "optional".equals(o.getString("scope", "")), "ojdbc11 is optional");
        expect(!names(read(bom)).contains("ojdbc11"), "the distributed SBOM does not list ojdbc11");
    }

    private void zipListsComponentsEmbeddedInThirdPartyJars() throws Exception {
        Path d = test("zip lists components embedded in third-party jars, with their own versions");
        byte[] xjc = jarBytes(Map.of(
                "META-INF/maven/com.sun.xml.bind/jaxb-xjc/pom.properties", pom("com.sun.xml.bind", "jaxb-xjc", "4.0.9"),
                "META-INF/maven/org.glassfish.jaxb/xsom/pom.properties", pom("org.glassfish.jaxb", "xsom", "4.0.9"),
                "com/sun/xml/xsom/parser/XSOMParser.class", "x"));
        Path zip = zip(d, Map.of("eclipselink/jlib/jaxb-xjc.jar", xjc));
        Path bom = write(d, "bom.json", bom(root(EL, "eclipselink"), List.of(), Map.of()));
        Path full = write(d, "bom-full.json", bom(root(EL, "eclipselink"),
                List.of(component("com.sun.xml.bind", "jaxb-xjc", "4.0.9", xjc)), Map.of()));
        Path out = d.resolve("zip.json");
        Result r = run("zip", "--bom", bom, "--full", full, "--zip", zip, "--out", out);
        expect(r.code == 0, "exit 0, was " + r.code + ": " + r.err);
        JsonObject x = find(read(out), "jaxb-xjc");
        List<String> nested = x == null || !x.containsKey("components") ? List.of()
                : x.getJsonArray("components").getValuesAs(JsonObject.class).stream()
                        .map(c -> c.getString("group") + ":" + c.getString("name") + ":" + c.getString("version")).toList();
        expect(nested.equals(List.of("org.glassfish.jaxb:xsom:4.0.9")), "nested in jaxb-xjc: " + nested);
    }

    private void zipKeepsDependenciesBetweenShippedJars() throws Exception {
        Path d = test("zip keeps the dependencies between shipped jars");
        byte[] asm = jarBytes(Map.of("org/objectweb/asm/A.class", "asm"));
        byte[] tree = jarBytes(Map.of("org/objectweb/asm/tree/T.class", "tree"));
        byte[] commons = jarBytes(Map.of("org/objectweb/asm/commons/C.class", "commons"));
        JsonObject a = component("org.ow2.asm", "asm", "9.9", asm);
        JsonObject t = component("org.ow2.asm", "asm-tree", "9.9", tree);
        JsonObject c = component("org.ow2.asm", "asm-commons", "9.9", commons);
        Path zip = zip(d, Map.of("jlib/asm.jar", asm, "jlib/asm-tree.jar", tree, "jlib/asm-commons.jar", commons));
        Path bom = write(d, "bom.json", bom(root(EL, "eclipselink"), List.of(), Map.of()));
        Path full = write(d, "bom-full.json", bom(root(EL, "eclipselink"), List.of(a, t, c),
                Map.of(ref(c), List.of(ref(a), ref(t)), ref(t), List.of(ref(a)))));
        Path out = d.resolve("zip.json");
        Result r = run("zip", "--bom", bom, "--full", full, "--zip", zip, "--out", out);
        expect(r.code == 0, "exit 0, was " + r.code + ": " + r.err);
        Map<String, List<String>> deps = dependencies(read(out));
        expect(deps.getOrDefault(ref(c), List.of()).equals(List.of(ref(a), ref(t))), "asm-commons dependsOn " + deps.get(ref(c)));
        expect(deps.getOrDefault(ref(t), List.of()).equals(List.of(ref(a))), "asm-tree dependsOn " + deps.get(ref(t)));
    }

    private void zipRecordsOneComponentPerJarWithAllLocations() throws Exception {
        Path d = test("zip records a jar shipped at two paths as one component with two locations");
        byte[] asm = jarBytes(Map.of("org/objectweb/asm/A.class", "asm"));
        JsonObject a = component("org.ow2.asm", "asm", "9.9", asm);
        Path zip = zip(d, Map.of("jlib/asm.jar", asm, "utils/asm.jar", asm));
        Path bom = write(d, "bom.json", bom(root(EL, "eclipselink"), List.of(), Map.of()));
        Path full = write(d, "bom-full.json", bom(root(EL, "eclipselink"), List.of(a), Map.of()));
        Path out = d.resolve("zip.json");
        Result r = run("zip", "--bom", bom, "--full", full, "--zip", zip, "--out", out);
        expect(r.code == 0, "exit 0, was " + r.code + ": " + r.err);
        JsonObject o = read(out);
        expect(names(o).equals(List.of("asm")), "components " + names(o));
        JsonObject c = find(o, "asm");
        List<String> locations = c == null ? List.of() : c.getJsonObject("evidence").getJsonArray("occurrences")
                .getValuesAs(JsonObject.class).stream().map(x -> x.getString("location")).toList();
        expect(locations.equals(List.of("jlib/asm.jar", "utils/asm.jar")), "locations " + locations);
        List<String> refs = o.getJsonArray("dependencies").getValuesAs(JsonObject.class).stream().map(x -> x.getString("ref")).toList();
        expect(refs.size() == refs.stream().distinct().count(), "dependency refs are unique: " + refs);
    }

    private void zipFailsOnUnknownJar() throws Exception {
        Path d = test("zip fails on a jar that no component describes");
        Path zip = zip(d, Map.of("jlib/unknown.jar", jarBytes(Map.of("x/Y.class", "y"))));
        Path bom = write(d, "bom.json", bom(root(EL, "eclipselink"), List.of(), Map.of()));
        Result r = run("zip", "--bom", bom, "--full", bom, "--zip", zip, "--out", d.resolve("zip.json"));
        expect(r.code == 1 && r.err.contains("jlib/unknown.jar"), "exit 1 naming the jar, was " + r.code + ": " + r.err);
    }

    private void outputIsReproducible() throws Exception {
        Path d = test("the same inputs give byte-identical SBOMs");
        byte[] asm = jarBytes(Map.of("org/objectweb/asm/A.class", "asm"));
        Path zip = zip(d, Map.of("jlib/asm.jar", asm));
        Path bom = write(d, "bom.json", bom(root(EL, "eclipselink"), List.of(), Map.of()));
        Path full = write(d, "bom-full.json", bom(root(EL, "eclipselink"), List.of(component("org.ow2.asm", "asm", "9.9", asm)), Map.of()));
        run("zip", "--bom", bom, "--full", full, "--zip", zip, "--out", d.resolve("1.json"));
        run("zip", "--bom", bom, "--full", full, "--zip", zip, "--out", d.resolve("2.json"));
        expect(Files.mismatch(d.resolve("1.json"), d.resolve("2.json")) == -1, "zip SBOMs differ");
        Path jar = jar(d, "eclipselink.jar", Map.of("org/eclipse/persistence/Version.class", "x"));
        Path b1 = Files.copy(bom, d.resolve("b1.json"));
        Path b2 = Files.copy(bom, d.resolve("b2.json"));
        run("jar", "--bom", b1, "--full", full, "--jar", jar, "--monitor", d.resolve("m1.json"));
        run("jar", "--bom", b2, "--full", full, "--jar", jar, "--monitor", d.resolve("m2.json"));
        expect(Files.mismatch(b1, b2) == -1, "jar SBOMs differ");
        expect(Files.mismatch(d.resolve("m1.json"), d.resolve("m2.json")) == -1, "monitoring SBOMs differ");
        String serial = read(d.resolve("1.json")).getString("serialNumber", "");
        expect(serial.matches("urn:uuid:[0-9a-f-]{36}"), "serial number " + serial);
    }

    private void missingSbomIsSkippedOnlyWhenGenerationWasSkipped() throws Exception {
        Path d = test("a missing SBOM is skipped offline or with cyclonedx.skip, and is an error otherwise");
        Path missing = d.resolve("bom.json");
        Path zip = zip(d, Map.of("jlib/a.jar", jarBytes(Map.of("a/A.class", "a"))));
        Path out = d.resolve("zip.json");
        Result offline = run("zip", "--offline=true", "--skipped=${cyclonedx.skip}",
                "--bom", missing, "--full", missing, "--zip", zip, "--out", out);
        expect(offline.code == 0 && !Files.exists(out), "offline: exit 0 and no output, was " + offline.code + ": " + offline.err);
        Result skipped = run("zip", "--offline", "false", "--skipped", "true",
                "--bom", missing, "--full", missing, "--zip", zip, "--out", out);
        expect(skipped.code == 0 && !Files.exists(out), "skipped: exit 0 and no output, was " + skipped.code);
        Result online = run("zip", "--offline", "false", "--skipped", "${cyclonedx.skip}",
                "--bom", missing, "--full", missing, "--zip", zip, "--out", out);
        expect(online.code == 1, "online, not skipped: exit 1, was " + online.code);
    }

    private void baselineCatchesCodeMergedWithoutMetadata() throws Exception {
        Path d = test("the package baseline catches code merged into a third-party jar without Maven metadata");
        byte[] before = jarBytes(Map.of("com/sun/tools/xjc/Driver.class", "x"));
        // a new subpackage under a root is fine; a new root is not
        byte[] after = jarBytes(Map.of("com/sun/tools/xjc/Driver.class", "x", "com/sun/tools/xjc/api/util/Util.class", "x",
                "org/objectweb/asm/ClassReader.class", "x"));
        Path baseline = d.resolve("baseline.yaml");
        for (byte[] jar : List.of(before, after)) {
            Path zip = zip(d, Map.of("jlib/jaxb-xjc.jar", jar));
            Path bom = write(d, "bom.json", bom(root(EL, "eclipselink"), List.of(), Map.of()));
            Path full = write(d, "bom-full.json", bom(root(EL, "eclipselink"),
                    List.of(component("com.sun.xml.bind", "jaxb-xjc", "4.0.9", jar)), Map.of()));
            Path out = d.resolve("zip.json");
            if (jar == before) {
                Result missing = run("zip", "--bom", bom, "--full", full, "--zip", zip, "--out", out, "--baseline", baseline);
                expect(missing.code == 1 && missing.err.contains("no entry"), "no entry: exit 1, was " + missing.code);
                Result update = run("zip", "--bom", bom, "--full", full, "--zip", zip, "--out", out,
                        "--baseline", baseline, "--update-baseline", "true");
                expect(update.code == 0 && Files.readString(baseline).contains("com.sun.xml.bind:jaxb-xjc:\n  - com.sun.tools.xjc\n"),
                        "update writes the entry: " + update.err);
                Result ok = run("zip", "--bom", bom, "--full", full, "--zip", zip, "--out", out, "--baseline", baseline);
                expect(ok.code == 0, "matching jar: exit 0, was " + ok.code + ": " + ok.err);
            } else {
                Result merged = run("zip", "--bom", bom, "--full", full, "--zip", zip, "--out", out, "--baseline", baseline);
                expect(merged.code == 1 && merged.err.contains("org/objectweb/asm") && !merged.err.contains("xjc/api"),
                        "merged asm classes: exit 1 naming the package, was " + merged.code + ": " + merged.err);
            }
        }
    }

    private void embeddedComponentsKeepTheirDependencies() throws Exception {
        Path d = test("embedded components keep their own dependencies from the build's graph");
        JsonObject core = component(EL, "org.eclipse.persistence.core", V, null);
        JsonObject asm = component("org.ow2.asm", "asm", "9.9", null);
        JsonObject driver = component("com.oracle.database.jdbc", "ojdbc11", "23.3", null);
        Path jar = jar(d, "eclipselink.jar", Map.of(
                "META-INF/maven/" + EL + "/org.eclipse.persistence.core/pom.properties", pom(EL, "org.eclipse.persistence.core", V),
                "org/eclipse/persistence/Version.class", "x"));
        Path bom = write(d, "bom.json", bom(root(EL, "eclipselink"), List.of(asm), Map.of()));
        Path full = write(d, "bom-full.json", bom(root(EL, "eclipselink"), List.of(core, asm, driver),
                Map.of(ref(core), List.of(ref(asm), ref(driver)))));
        Result r = run("jar", "--bom", bom, "--full", full, "--jar", jar);
        expect(r.code == 0, "exit 0, was " + r.code + ": " + r.err);
        List<String> on = dependencies(read(bom)).getOrDefault(ref(core), List.of());
        expect(on.equals(List.of(ref(asm))), "core dependsOn (only listed components) " + on);

        byte[] xjc = jarBytes(Map.of(
                "META-INF/maven/org.glassfish.jaxb/xsom/pom.properties", pom("org.glassfish.jaxb", "xsom", "4.0.9"),
                "META-INF/maven/org.glassfish.jaxb/codemodel/pom.properties", pom("org.glassfish.jaxb", "codemodel", "4.0.9"),
                "com/sun/xml/xsom/X.class", "x"));
        JsonObject bundle = component("com.sun.xml.bind", "jaxb-xjc", "4.0.9", xjc);
        JsonObject xsom = component("org.glassfish.jaxb", "xsom", "4.0.9", null);
        JsonObject codemodel = component("org.glassfish.jaxb", "codemodel", "4.0.9", null);
        Path zip = zip(d, Map.of("jlib/jaxb-xjc.jar", xjc));
        Path full2 = write(d, "bom-full2.json", bom(root(EL, "eclipselink"), List.of(bundle, xsom, codemodel),
                Map.of(ref(xsom), List.of(ref(codemodel)))));
        Path out = d.resolve("zip.json");
        Result z = run("zip", "--bom", bom, "--full", full2, "--zip", zip, "--out", out);
        expect(z.code == 0, "zip exit 0, was " + z.code + ": " + z.err);
        List<String> xsomOn = dependencies(read(out)).getOrDefault(ref(xsom), List.of());
        expect(xsomOn.equals(List.of(ref(codemodel))), "nested xsom dependsOn " + xsomOn);
    }

    // ---------------------------------------------------------------- helpers

    private Path test(String name) throws IOException {
        tests++;
        System.out.println("[INFO] test: " + name);
        return Files.createDirectories(dir.resolve("t" + tests));
    }

    private void expect(boolean ok, String message) {
        if (!ok) {
            failures.add("test " + tests + ": " + message);
        }
    }

    private record Result(int code, String err) {
    }

    private static String compile(Path tool, Path classes) {
        String libraries = System.getProperty("java.class.path");
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-cp", libraries, "-d", classes.toString(), tool.toString());
        if (result != 0) {
            throw new IllegalStateException("Cannot compile " + tool);
        }
        return classes + File.pathSeparator + libraries;
    }

    private Result run(Object... args) throws Exception {
        return start(toolClassPath, "EclipseLinkSbom", args);
    }

    /** Runs the tool as the build does. The compiled classes must not be on the class path then. */
    private Result runFromSource(Object... args) throws Exception {
        return start(System.getProperty("java.class.path"), tool.toString(), args);
    }

    private static Result start(String classPath, String main, Object... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", classPath, main));
        for (Object a : args) {
            cmd.add(a.toString());
        }
        Process p = new ProcessBuilder(cmd).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        String err = new String(p.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
        return new Result(p.waitFor(), err);
    }

    private static String pom(String group, String artifact, String version) {
        return "groupId=" + group + "\nartifactId=" + artifact + "\nversion=" + version + "\n";
    }

    private static byte[] jarBytes(Map<String, String> entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, String> e : new java.util.TreeMap<>(entries).entrySet()) {
                ZipEntry entry = new ZipEntry(e.getKey());
                entry.setTime(0);
                out.putNextEntry(entry);
                out.write(e.getValue().getBytes(StandardCharsets.UTF_8));
            }
        }
        return bytes.toByteArray();
    }

    private static Path jar(Path d, String name, Map<String, String> entries) throws IOException {
        return Files.write(d.resolve(name), jarBytes(entries));
    }

    private static Path zip(Path d, Map<String, byte[]> entries) throws IOException {
        Path zip = d.resolve("bundle.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (Map.Entry<String, byte[]> e : new java.util.TreeMap<>(entries).entrySet()) {
                ZipEntry entry = new ZipEntry(e.getKey());
                entry.setTime(0);
                out.putNextEntry(entry);
                out.write(e.getValue());
            }
        }
        return zip;
    }

    private static String ref(JsonObject component) {
        return component.getString("bom-ref");
    }

    private static JsonObject root(String group, String artifact) {
        return component(group, artifact, V, null);
    }

    private static JsonObject component(String group, String artifact, String version, byte[] jar) {
        String purl = "pkg:maven/" + group + "/" + artifact + "@" + version + "?type=jar";
        JsonObjectBuilder b = Json.createObjectBuilder().add("type", "library").add("bom-ref", purl)
                .add("group", group).add("name", artifact).add("version", version).add("purl", purl);
        if (jar != null) {
            b.add("hashes", Json.createArrayBuilder().add(Json.createObjectBuilder()
                    .add("alg", "SHA-256").add("content", sha256(jar))));
        }
        return b.build();
    }

    private static JsonObject bom(JsonObject root, List<JsonObject> components, Map<String, List<String>> deps) {
        JsonArrayBuilder cs = Json.createArrayBuilder();
        components.forEach(cs::add);
        Map<String, List<String>> all = new LinkedHashMap<>();
        all.put(ref(root), components.stream().map(EclipseLinkSbomTest::ref).toList());
        components.forEach(c -> all.put(ref(c), deps.getOrDefault(ref(c), List.of())));
        JsonArrayBuilder ds = Json.createArrayBuilder();
        all.forEach((ref, on) -> {
            JsonArrayBuilder a = Json.createArrayBuilder();
            on.forEach(a::add);
            ds.add(Json.createObjectBuilder().add("ref", ref).add("dependsOn", a));
        });
        return Json.createObjectBuilder()
                .add("bomFormat", "CycloneDX").add("specVersion", "1.6").add("serialNumber", "urn:uuid:00000000-0000-0000-0000-000000000000")
                .add("version", 1).add("metadata", Json.createObjectBuilder().add("component", root))
                .add("components", cs).add("dependencies", ds).build();
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Path write(Path d, String name, JsonObject json) throws IOException {
        return Files.writeString(d.resolve(name), json.toString());
    }

    private static JsonObject read(Path file) throws IOException {
        return Json.createReader(new StringReader(Files.readString(file))).readObject();
    }

    private static List<String> names(JsonObject bom) {
        return bom.getJsonArray("components").getValuesAs(JsonObject.class).stream().map(c -> c.getString("name")).toList();
    }

    private static JsonObject find(JsonObject bom, String name) {
        return bom.getJsonArray("components").getValuesAs(JsonObject.class).stream()
                .filter(c -> name.equals(c.getString("name"))).findFirst().orElse(null);
    }

    private static Map<String, List<String>> dependencies(JsonObject bom) {
        Map<String, List<String>> map = new LinkedHashMap<>();
        for (JsonObject d : bom.getJsonArray("dependencies").getValuesAs(JsonObject.class)) {
            map.put(d.getString("ref"), d.getJsonArray("dependsOn").getValuesAs(JsonString.class).stream()
                    .map(JsonString::getString).toList());
        }
        return map;
    }
}
