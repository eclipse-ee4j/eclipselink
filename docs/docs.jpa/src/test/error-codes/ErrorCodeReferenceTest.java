/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0, which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * This Source Code may also be made available under the following Secondary
 * Licenses when the conditions for such availability set forth in the
 * Eclipse Public License v. 2.0 are satisfied: GNU General Public License,
 * version 2 with the GNU Classpath Exception, which is available at
 * https://www.gnu.org/software/classpath/license.html.
 *
 * SPDX-License-Identifier: EPL-2.0 OR GPL-2.0 WITH Classpath-exception-2.0
 */
// Contributors:
//     Doug Clarke - initial implementation
//     12/30/2026 - Doug Clarke
//       - #3577: tests for single quotes and invalid patterns in bundle messages
// Generated with the assistance of Claude Code (Anthropic)

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/**
 * Regression tests of ErrorCodeReference.java, on small fixture bundles that
 * are compiled here. Run as {@code java ErrorCodeReferenceTest.java
 * <ErrorCodeReference.java>}; exits with 1 when a test fails.
 */
public final class ErrorCodeReferenceTest {

    private static final String PREAMBLE = "[appendix]\n== Error Codes\n\nAll the codes.\n";

    private final Path dir;
    private final Path toolClasses;
    /** Bundles of two exception types, in a directory. */
    private final Path fixtures;
    private final List<String> failures = new ArrayList<>();
    private int tests;
    private int count;

    private ErrorCodeReferenceTest(Path tool, Path dir) throws IOException {
        this.dir = dir;
        this.toolClasses = Files.createDirectory(dir.resolve("tool-classes"));
        compile(toolClasses, tool);
        this.fixtures = classes("fixtures",
                exception("com.example.exceptions", "WidgetException"),
                bundle("com.example.exceptions", "WidgetException",
                        "{ \"7\", \"The widget [{0}] isn''t valid.\\nSee [{1}].\" },"
                        + "{ \"3\", \"No widget named {0}.\" },"
                        + "{ \"12\", \"Plain message with a \\\\ backslash, a * star, a | bar and a <tag>.\" }"),
                exception("com.example.xml", "XMLGadgetException"),
                bundle("com.example.xml", "XMLGadgetException", "{ \"500\", \"Gadget {0} failed.\" }"),
                // the generic headers bundle has no error codes and is ignored
                bundle("com.example.exceptions", "Exception", "{ \"ExceptionHeader\", \"Exception [\" }"));
    }

    public static void main(String... args) throws Exception {
        if (args.length != 1) {
            System.err.println("usage: ErrorCodeReferenceTest <ErrorCodeReference.java>");
            System.exit(2);
        }
        ErrorCodeReferenceTest t = new ErrorCodeReferenceTest(Paths.get(args[0]).toAbsolutePath(),
                Files.createTempDirectory("error-code-reference-test"));
        List<Test> all = List.of(
                t::rendersMessagesAsTheExceptionShowsThem,
                t::rendersCauseAndActionWithParagraphs,
                t::listsCodesWithoutEntriesWithTheirMessage,
                t::ordersSectionsByLowestCodeAndNamesThem,
                t::acceptsMessageForCodeOutsideTheBundle,
                t::skipsComments,
                t::readsBundlesFromJars,
                t::failsOnCodeThatTheBundleDoesNotHave,
                t::failsOnBundleWithoutSection,
                t::failsOnSectionWithoutBundle,
                t::failsOnSectionWithoutIntroduction,
                t::failsOnRepeatedEntryOrSection,
                t::failsOnRepeatedField,
                t::failsOnMalformedDetails,
                t::failsOnCodeInTwoBundles,
                t::failsOnBundleWithoutExceptionClass,
                t::failsOnKeyThatIsNotACode,
                t::failsOnApostropheThatMessageFormatDrops,
                t::failsOnQuotedParameter,
                t::failsOnInvalidPattern,
                t::failsWithoutBundles);
        for (Test test : all) {
            t.tests++;
            try {
                test.run();
            } catch (AssertionError | Exception e) {
                t.failures.add(e.getMessage());
            }
        }
        try (Stream<Path> files = Files.walk(t.dir)) {
            for (Path f : (Iterable<Path>) files.sorted(java.util.Comparator.reverseOrder())::iterator) {
                Files.delete(f);
            }
        }
        System.out.println("ErrorCodeReferenceTest: " + t.tests + " tests, " + t.failures.size() + " failed");
        for (String f : t.failures) {
            System.out.println("  FAILED: " + f);
        }
        System.exit(t.failures.isEmpty() ? 0 : 1);
    }

    @FunctionalInterface
    interface Test {
        void run() throws Exception;
    }

    // ---------------------------------------------------------------- passing runs

    void rendersMessagesAsTheExceptionShowsThem() throws Exception {
        String out = generate(fixtures, details(widget("") + gadget("")));
        // MessageFormat: '' is one quote, a line break becomes a space,
        // and ] is escaped for the pass:c[] macro
        has(out, "|[[eclipselink-7]]EclipseLink-7\na|pass:c[The widget [{0}\\] isn't valid. See [{1}\\].]");
        has(out, "|[[eclipselink-3]]EclipseLink-3\na|pass:c[No widget named {0}.]");
        // inside pass:c[] only | (which would end the table cell) needs escaping besides ]
        has(out, "EclipseLink-12\na|pass:c[Plain message with a \\ backslash, a * star, a \\| bar and a <tag>.]");
        // one two-column table per section
        has(out, "[cols=\"1,4\",options=\"header\"]\n|===\n|Code |Message, cause and action\n\n|[[eclipselink-3]]");
        has(out, "EclipseLink-500\na|pass:c[Gadget {0} failed.]\n|===\n");
        has(out, "Class: `com.example.exceptions.WidgetException`");
        has(out, "Widget intro.");
        starts(out, "////\n    Generated by");
        has(out, PREAMBLE.strip());
    }

    void rendersCauseAndActionWithParagraphs() throws Exception {
        String out = generate(fixtures, details(widget("""
                === 7
                Cause:: The widget is broken,
                and has been for a while.

                It has \\{0} parts.
                Action:: Replace it.
                """) + gadget("")));
        has(out, "EclipseLink-7\na|pass:c[The widget [{0}\\] isn't valid. See [{1}\\].]\n"
                + "\n*Cause:* The widget is broken,\nand has been for a while.\n\nIt has \\{0} parts.\n"
                + "\n*Action:* Replace it.\n");
    }

    void listsCodesWithoutEntriesWithTheirMessage() throws Exception {
        String out = generate(fixtures, details(widget("=== 12\nAction:: Read it.\n") + gadget("")));
        has(out, "EclipseLink-3\na|pass:c[No widget named {0}.]\n\n|[[eclipselink-7]]");
        has(out, "EclipseLink-12\na|pass:c[Plain message with a \\ backslash, a * star, a \\| bar and a <tag>.]\n"
                + "\n*Action:* Read it.\n");
        not(out, "*Cause:*");
        // codes in numeric order, not in the order of the bundle (7, 3, 12)
        order(out, "EclipseLink-3\n", "EclipseLink-7\n", "EclipseLink-12\n");
    }

    void ordersSectionsByLowestCodeAndNamesThem() throws Exception {
        // the gadget section comes first in the file, but its codes are higher
        String out = generate(fixtures, details(gadget("") + widget("")));
        order(out, "=== Widget Exceptions (3\u201312)", "=== XML Gadget Exceptions (500)");
        has(out, "[[xmlgadgetexception]]\n=== XML Gadget Exceptions (500)");
    }

    void acceptsMessageForCodeOutsideTheBundle() throws Exception {
        String out = generate(fixtures, details(widget("""
                === 4002
                Message:: The message of the wrapped `SQLException`.
                Cause:: The driver failed, or a | b.
                """) + gadget("")));
        has(out, "|[[eclipselink-4002]]EclipseLink-4002\na|The message of the wrapped `SQLException`.\n"
                + "\n*Cause:* The driver failed, or a \\| b.\n");
        has(out, "=== Widget Exceptions (3\u20134002)");
    }

    void skipsComments() throws Exception {
        String out = generate(fixtures, "////\nlicense\n////\n// note\n" + details(widget("""
                // a comment in an entry
                === 7
                // another
                Cause:: Broken.
                """) + gadget("")));
        not(out, "license");
        not(out, "comment");
        not(out, "another");
        has(out, "*Cause:* Broken.\n");
    }

    void readsBundlesFromJars() throws Exception {
        Path jar = dir.resolve("fixtures-" + (++count) + ".jar");
        try (OutputStream os = Files.newOutputStream(jar); JarOutputStream j = new JarOutputStream(os);
             Stream<Path> files = Files.walk(fixtures)) {
            for (Path f : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) {
                j.putNextEntry(new JarEntry(fixtures.relativize(f).toString().replace(File.separatorChar, '/')));
                j.write(Files.readAllBytes(f));
                j.closeEntry();
            }
        }
        String out = generate(jar, details(widget("") + gadget("")));
        has(out, "EclipseLink-500\na|pass:c[Gadget {0} failed.]");
    }

    // ---------------------------------------------------------------- failing runs

    void failsOnCodeThatTheBundleDoesNotHave() throws Exception {
        fails(fixtures, details(widget("=== 8\nCause:: Gone.\n") + gadget("")),
                "has no error code 8: remove the entry, or add Message::");
    }

    void failsOnBundleWithoutSection() throws Exception {
        fails(fixtures, details(widget("")),
                "no '== XMLGadgetException' section for com.example.xml.i18n.XMLGadgetExceptionResource");
    }

    void failsOnSectionWithoutBundle() throws Exception {
        fails(fixtures, details(widget("") + gadget("") + "== GoneException\nIntro.\n"),
                "no resource bundle for GoneException");
    }

    void failsOnSectionWithoutIntroduction() throws Exception {
        fails(fixtures, details(widget("") + "== XMLGadgetException\n\n=== 500\nCause:: x\n"),
                "XMLGadgetException has no introduction");
    }

    void failsOnRepeatedEntryOrSection() throws Exception {
        fails(fixtures, details(widget("=== 7\nCause:: a\n=== 7\nCause:: b\n") + gadget("")),
                "second entry for WidgetException 7");
        fails(fixtures, details(widget("") + gadget("") + gadget("")), "second section for XMLGadgetException");
    }

    void failsOnRepeatedField() throws Exception {
        fails(fixtures, details(widget("=== 7\nCause:: a\nCause:: b\n") + gadget("")),
                "second Cause:: for WidgetException 7");
    }

    void failsOnMalformedDetails() throws Exception {
        fails(fixtures, details(widget("=== 7\nloose text\nCause:: a\n") + gadget("")),
                "text before Message::, Cause:: or Action:: in entry 7");
        fails(fixtures, details(widget("=== 7\nCause::\nAction:: a\n") + gadget("")), "empty Cause:: in entry 7");
        fails(fixtures, details(widget("=== 7\n") + gadget("")), "entry WidgetException 7 is empty");
        fails(fixtures, details("Cause:: a\n" + widget("") + gadget("")), "Cause:: outside of an error code entry");
        fails(fixtures, PREAMBLE + "=== 7\nCause:: a\n" + widget("") + gadget(""),
                "error code outside of an exception section");
        fails(fixtures, details(widget("== Widgets\n") + gadget("")),
                "expected '== <Name>Exception' or '=== <code>', found: == Widgets");
        fails(fixtures, details(widget("////\nopen") + gadget("")), "unclosed //// comment block");
    }

    void failsOnCodeInTwoBundles() throws Exception {
        Path clash = classes("clash",
                exception("com.example.exceptions", "WidgetException"),
                bundle("com.example.exceptions", "WidgetException", "{ \"7\", \"Widget.\" }"),
                exception("com.example.other", "OtherException"),
                bundle("com.example.other", "OtherException", "{ \"7\", \"Other.\" }"));
        fails(clash, details(widget("") + "== OtherException\nOther intro.\n"),
                "error code 7 is in both WidgetException and OtherException");
        // a Message:: entry can't reuse a code of another type either
        fails(fixtures, details(widget("") + gadget("=== 7\nMessage:: Again.\n")),
                "error code 7 is in both WidgetException and XMLGadgetException");
    }

    void failsOnBundleWithoutExceptionClass() throws Exception {
        Path orphan = classes("orphan", bundle("com.example.exceptions", "WidgetException", "{ \"7\", \"x\" }"));
        fails(orphan, details(widget("")),
                "found com.example.exceptions.i18n.WidgetExceptionResource but not its exception class "
                        + "com.example.exceptions.WidgetException");
    }

    void failsOnKeyThatIsNotACode() throws Exception {
        Path bad = classes("bad",
                exception("com.example.exceptions", "WidgetException"),
                bundle("com.example.exceptions", "WidgetException", "{ \"seven\", \"x\" }"));
        fails(bad, details(widget("")), "has a key that isn't an error code: seven");
    }

    void failsOnApostropheThatMessageFormatDrops() throws Exception {
        // at run time "query's interaction" shows as "querys interaction"
        Path bad = classes("apostrophe",
                exception("com.example.exceptions", "WidgetException"),
                bundle("com.example.exceptions", "WidgetException",
                        "{ \"7\", \"Set it on the query's interaction.\" }, { \"8\", \"It isn''t set.\" }"));
        fails(bad, details(widget("")), "WidgetExceptionResource error code 7: a single quote, which MessageFormat drops");
        String out = run(bad, details(widget(""))).output();
        if (out.contains("error code 8")) {
            throw new AssertionError("failsOnApostropheThatMessageFormatDrops: '' was reported: " + out);
        }
    }

    void failsOnQuotedParameter() throws Exception {
        // a quoted '{0}' shows the text {0} instead of the value
        Path bad = classes("quoted",
                exception("com.example.exceptions", "WidgetException"),
                bundle("com.example.exceptions", "WidgetException", "{ \"3\", \"No widget named '{0}'.\" }"));
        fails(bad, details(widget("")), "WidgetExceptionResource error code 3: a single quote");
    }

    void failsOnInvalidPattern() throws Exception {
        Path bad = classes("invalid",
                exception("com.example.exceptions", "WidgetException"),
                bundle("com.example.exceptions", "WidgetException", "{ \"3\", \"Widget {0 is missing.\" }"));
        fails(bad, details(widget("")), "WidgetExceptionResource error code 3: not a valid MessageFormat pattern");
    }

    void failsWithoutBundles() throws Exception {
        fails(toolClasses, details(widget("")), "no exception resource bundles on the class path");
    }

    // ---------------------------------------------------------------- helpers

    private static String details(String sections) {
        return PREAMBLE + "\n" + sections;
    }

    private static String widget(String entries) {
        return "== WidgetException\nWidget intro.\n\n" + entries;
    }

    private static String gadget(String entries) {
        return "== XMLGadgetException\nGadget intro.\n\n" + entries;
    }

    private static String[] exception(String pkg, String name) {
        return new String[] {pkg.replace('.', '/') + "/" + name + ".java",
                "package " + pkg + "; public class " + name + " extends RuntimeException {}"};
    }

    private static String[] bundle(String pkg, String name, String contents) {
        return new String[] {pkg.replace('.', '/') + "/i18n/" + name + "Resource.java",
                "package " + pkg + ".i18n; public final class " + name + "Resource extends java.util.ListResourceBundle {"
                        + " protected Object[][] getContents() { return new Object[][] {" + contents + "}; } }"};
    }

    /** Compiles the given (path, source) pairs into a new class directory. */
    private Path classes(String name, String[]... sources) throws IOException {
        Path src = Files.createDirectory(dir.resolve(name + "-src"));
        Path out = Files.createDirectory(dir.resolve(name));
        List<Path> files = new ArrayList<>();
        for (String[] s : sources) {
            Path f = src.resolve(s[0]);
            Files.createDirectories(f.getParent());
            Files.writeString(f, s[1]);
            files.add(f);
        }
        compile(out, files.toArray(new Path[0]));
        return out;
    }

    private static void compile(Path out, Path... sources) throws IOException {
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        List<String> args = new ArrayList<>(List.of("-d", out.toString(), "-nowarn"));
        for (Path s : sources) {
            args.add(s.toString());
        }
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        if (javac.run(null, null, err, args.toArray(new String[0])) != 0) {
            throw new IOException("compilation failed: " + err.toString(StandardCharsets.UTF_8));
        }
    }

    private record Run(int exit, String output, String adoc) {
    }

    private Run run(Path classPath, String details) throws IOException, InterruptedException {
        int n = ++count;
        Path in = dir.resolve("details-" + n + ".adoc");
        Path out = dir.resolve("out-" + n + "/error_codes.adoc");
        Files.writeString(in, details);
        Process p = new ProcessBuilder(Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", toolClasses + File.pathSeparator + classPath, "ErrorCodeReference", in.toString(), out.toString())
                .redirectErrorStream(true).start();
        String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = p.waitFor();
        return new Run(exit, output, Files.exists(out) ? Files.readString(out) : null);
    }

    private String generate(Path classPath, String details) throws Exception {
        Run r = run(classPath, details);
        if (r.exit() != 0 || r.adoc() == null) {
            throw new AssertionError(caller() + ": expected success, got exit " + r.exit() + ": " + r.output());
        }
        return r.adoc();
    }

    private void fails(Path classPath, String details, String expected) throws Exception {
        Run r = run(classPath, details);
        if (r.exit() != 1 || !r.output().contains(expected) || r.adoc() != null) {
            throw new AssertionError(caller() + ": expected exit 1 with \"" + expected + "\" and no output file, got exit "
                    + r.exit() + ": " + r.output());
        }
    }

    private static void has(String text, String expected) {
        if (!text.contains(expected)) {
            throw new AssertionError(caller() + ": missing \"" + expected + "\" in:\n" + text);
        }
    }

    private static void not(String text, String unexpected) {
        if (text.contains(unexpected)) {
            throw new AssertionError(caller() + ": unexpected \"" + unexpected + "\" in:\n" + text);
        }
    }

    private static void starts(String text, String expected) {
        if (!text.startsWith(expected)) {
            throw new AssertionError(caller() + ": doesn't start with \"" + expected + "\":\n" + text);
        }
    }

    private static void order(String text, String... parts) {
        int at = -1;
        for (String p : parts) {
            int i = text.indexOf(p);
            if (i <= at) {
                throw new AssertionError(caller() + ": expected the order " + String.join(", ", parts) + " in:\n" + text);
            }
            at = i;
        }
    }

    /** The test method that failed. */
    private static String caller() {
        for (StackTraceElement e : new Throwable().getStackTrace()) {
            String m = e.getMethodName();
            if (e.getClassName().equals(ErrorCodeReferenceTest.class.getName()) && !m.equals("fails")
                    && (m.startsWith("renders") || m.startsWith("lists") || m.startsWith("orders")
                    || m.startsWith("accepts") || m.startsWith("skips") || m.startsWith("reads")
                    || m.startsWith("fails"))) {
                return m;
            }
        }
        return "?";
    }
}
