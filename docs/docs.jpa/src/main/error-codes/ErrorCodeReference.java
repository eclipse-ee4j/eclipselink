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
//       - #3577: fail on bundle messages that MessageFormat can't show as written
// Generated with the assistance of Claude Code (Anthropic)

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.ListResourceBundle;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Writes the exception error-code reference of the JPA Extensions book: one
 * section per exception type, each with a two-column table of its error codes
 * (the code, then the message with its cause and action).
 * <p>
 * The messages come from the exception resource bundles
 * ({@code <package>.i18n.<Name>ExceptionResource}) found on the class path, so
 * the reference always shows the messages of the code it is built with. The
 * introduction of each exception type, and the cause and action of each error
 * code, come from a hand-written details file. The tool fails when the details
 * file and the bundles disagree:
 * <ul>
 * <li>a bundle has no section in the details file (a new exception type),</li>
 * <li>a section names an exception type that has no bundle,</li>
 * <li>an entry names an error code that the bundle does not have (a removed
 * code), unless the entry gives the message itself (for codes whose message is
 * not in the bundle, such as wrapped driver exceptions),</li>
 * <li>an entry is repeated, or the file has a line it can't read.</li>
 * </ul>
 * Codes that the details file doesn't describe are listed with their message
 * only.
 * <p>
 * Usage: {@code java -cp <class path with the bundles> ErrorCodeReference.java
 * <details.adoc> <output.adoc>}
 * <p>
 * The details file is AsciiDoc-like:
 * <pre>
 * Preamble of the reference (AsciiDoc), up to the first section.
 *
 * == ConcurrencyException
 * Introduction of the exception type (AsciiDoc).
 *
 * === 2011
 * Cause:: What went wrong (AsciiDoc, may span lines and paragraphs).
 * Action:: What to do about it.
 * </pre>
 * An entry may also have {@code Message::}, which replaces the bundle message
 * and is required when the bundle has no message for the code. Lines starting
 * with {@code //} are comments, and {@code ////} blocks are skipped.
 */
public final class ErrorCodeReference {

    /** Resource name of a bundle: {@code a/b/i18n/NameExceptionResource.class}. */
    private static final Pattern BUNDLE = Pattern.compile("(?:[\\w$]+/)+i18n/(\\w+Exception)Resource\\.class");
    /** The generic headers bundle, which has no error codes. */
    private static final String GENERIC_BUNDLE = "org/eclipse/persistence/exceptions/i18n/ExceptionResource.class";
    private static final Pattern FAMILY = Pattern.compile("== (\\w+Exception)\\s*");
    private static final Pattern ENTRY = Pattern.compile("=== (\\d+)\\s*");
    private static final Pattern FIELD = Pattern.compile("(Message|Cause|Action)::(?:\\s+(.*))?");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\d+)}");

    private ErrorCodeReference() {
    }

    public static void main(String... args) throws IOException {
        if (args.length != 2) {
            System.err.println("usage: ErrorCodeReference <details.adoc> <output.adoc>");
            System.exit(2);
        }
        try {
            Map<String, Bundle> bundles = findBundles(System.getProperty("java.class.path"));
            Details details = Details.parse(Paths.get(args[0]));
            String adoc = render(bundles, details);
            Path out = Paths.get(args[1]);
            if (out.getParent() != null) {
                Files.createDirectories(out.getParent());
            }
            Files.writeString(out, adoc, StandardCharsets.UTF_8);
            int codes = adoc.split("]]EclipseLink-", -1).length - 1;
            System.out.println("Error-code reference: " + bundles.size() + " exception types, " + codes
                    + " error codes, " + details.describedCount() + " of them described -> " + out);
        } catch (ReferenceException e) {
            System.err.println("Error-code reference: " + e.getMessage());
            System.exit(1);
        }
    }

    /** A problem with the inputs; the message says what to fix. */
    static final class ReferenceException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        ReferenceException(String message) {
            super(message);
        }
    }

    /** The messages of one exception type, by error code. */
    record Bundle(String exceptionClass, String bundleClass, TreeMap<Integer, String> messages) {
    }

    /** Finds every exception bundle on the class path, by exception simple name. */
    static Map<String, Bundle> findBundles(String classPath) throws IOException {
        List<URL> urls = new ArrayList<>();
        TreeSet<String> resources = new TreeSet<>();
        for (String entry : classPath.split(Pattern.quote(File.pathSeparator))) {
            if (entry.isEmpty()) {
                continue;
            }
            Path p = Paths.get(entry);
            if (Files.isDirectory(p)) {
                urls.add(p.toUri().toURL());
                try (Stream<Path> files = Files.walk(p)) {
                    files.filter(Files::isRegularFile)
                         .map(f -> p.relativize(f).toString().replace(File.separatorChar, '/'))
                         .forEach(resources::add);
                }
            } else if (Files.isRegularFile(p) && entry.endsWith(".jar")) {
                urls.add(p.toUri().toURL());
                try (JarFile jar = new JarFile(p.toFile())) {
                    for (Enumeration<JarEntry> e = jar.entries(); e.hasMoreElements();) {
                        resources.add(e.nextElement().getName());
                    }
                }
            }
        }
        Map<String, Bundle> bundles = new TreeMap<>();
        // A loader of our own: the bundles must not come from anywhere but the given class path.
        try (URLClassLoader loader = new URLClassLoader(urls.toArray(new URL[0]), ClassLoader.getPlatformClassLoader())) {
            for (String resource : resources) {
                Matcher m = BUNDLE.matcher(resource);
                if (!m.matches() || resource.equals(GENERIC_BUNDLE)) {
                    continue;
                }
                String simpleName = m.group(1);
                String bundleClass = resource.substring(0, resource.length() - ".class".length()).replace('/', '.');
                // ExceptionMessageGenerator looks the bundle up as <exception package>.i18n.<Name>Resource
                String exceptionClass = bundleClass.substring(0, bundleClass.lastIndexOf(".i18n.")) + "." + simpleName;
                if (!resources.contains(exceptionClass.replace('.', '/') + ".class")) {
                    throw new ReferenceException("found " + bundleClass + " but not its exception class " + exceptionClass);
                }
                if (bundles.containsKey(simpleName)) {
                    throw new ReferenceException("two bundles for " + simpleName + ": "
                            + bundles.get(simpleName).bundleClass() + " and " + bundleClass);
                }
                bundles.put(simpleName, new Bundle(exceptionClass, bundleClass, load(loader, bundleClass)));
            }
        }
        if (bundles.isEmpty()) {
            throw new ReferenceException("no exception resource bundles on the class path");
        }
        return bundles;
    }

    private static TreeMap<Integer, String> load(ClassLoader loader, String bundleClass) {
        ListResourceBundle bundle;
        try {
            bundle = (ListResourceBundle) Class.forName(bundleClass, true, loader).getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException | ClassCastException e) {
            throw new ReferenceException("can't load " + bundleClass + ": " + e);
        }
        TreeMap<Integer, String> messages = new TreeMap<>();
        for (String key : Collections.list(bundle.getKeys())) {
            int code;
            try {
                code = Integer.parseInt(key);
            } catch (NumberFormatException e) {
                throw new ReferenceException(bundleClass + " has a key that isn't an error code: " + key);
            }
            messages.put(code, bundle.getString(key));
        }
        return messages;
    }

    /** One described error code. */
    static final class Entry {
        final int code;
        final int line;
        String message;
        String cause;
        String action;

        Entry(int code, int line) {
            this.code = code;
            this.line = line;
        }
    }

    /** The introduction of an exception type and its described codes. */
    static final class Family {
        final String name;
        final int line;
        final StringBuilder intro = new StringBuilder();
        final Map<Integer, Entry> entries = new LinkedHashMap<>();

        Family(String name, int line) {
            this.name = name;
            this.line = line;
        }
    }

    /** The parsed details file. */
    static final class Details {
        final Path file;
        final StringBuilder preamble = new StringBuilder();
        final Map<String, Family> families = new LinkedHashMap<>();

        private Details(Path file) {
            this.file = file;
        }

        int describedCount() {
            int n = 0;
            for (Family f : families.values()) {
                n += f.entries.size();
            }
            return n;
        }

        static Details parse(Path file) throws IOException {
            Details d = new Details(file);
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            Family family = null;
            Entry entry = null;
            String field = null;
            StringBuilder text = null;
            boolean inComment = false;
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                int no = i + 1;
                if (line.equals("////")) {
                    inComment = !inComment;
                    continue;
                }
                if (inComment || line.startsWith("//")) {
                    continue;
                }
                Matcher fm = FAMILY.matcher(line);
                Matcher em = ENTRY.matcher(line);
                Matcher xm = FIELD.matcher(line);
                if (fm.matches() || em.matches() || xm.matches()) {
                    d.store(entry, field, text);
                    field = null;
                    text = null;
                }
                if (fm.matches()) {
                    String name = fm.group(1);
                    if (d.families.containsKey(name)) {
                        throw d.error(no, "second section for " + name);
                    }
                    family = new Family(name, no);
                    d.families.put(name, family);
                    entry = null;
                } else if (em.matches()) {
                    if (family == null) {
                        throw d.error(no, "error code outside of an exception section");
                    }
                    int code = Integer.parseInt(em.group(1));
                    if (family.entries.containsKey(code)) {
                        throw d.error(no, "second entry for " + family.name + " " + code);
                    }
                    entry = new Entry(code, no);
                    family.entries.put(code, entry);
                } else if (family != null && line.startsWith("==") && !line.startsWith("====")) {
                    // other headings of these levels are allowed in the preamble only
                    throw d.error(no, "expected '== <Name>Exception' or '=== <code>', found: " + line);
                } else if (xm.matches()) {
                    if (entry == null) {
                        throw d.error(no, xm.group(1) + ":: outside of an error code entry");
                    }
                    field = xm.group(1);
                    if (d.value(entry, field) != null) {
                        throw d.error(no, "second " + field + ":: for " + family.name + " " + entry.code);
                    }
                    text = new StringBuilder(xm.group(2) == null ? "" : xm.group(2));
                } else if (entry != null) {
                    if (field == null) {
                        if (!line.isBlank()) {
                            throw d.error(no, "text before Message::, Cause:: or Action:: in entry " + entry.code);
                        }
                    } else {
                        text.append('\n').append(line);
                    }
                } else if (family != null) {
                    family.intro.append(line).append('\n');
                } else {
                    d.preamble.append(line).append('\n');
                }
            }
            if (inComment) {
                throw d.error(lines.size(), "unclosed //// comment block");
            }
            d.store(entry, field, text);
            for (Family f : d.families.values()) {
                for (Entry e : f.entries.values()) {
                    if (e.message == null && e.cause == null && e.action == null) {
                        throw d.error(e.line, "entry " + f.name + " " + e.code + " is empty");
                    }
                }
            }
            return d;
        }

        private String value(Entry e, String field) {
            return switch (field) {
                case "Message" -> e.message;
                case "Cause" -> e.cause;
                default -> e.action;
            };
        }

        private void store(Entry e, String field, StringBuilder text) {
            if (e == null || field == null) {
                return;
            }
            String v = text.toString().strip();
            if (v.isEmpty()) {
                throw error(e.line, "empty " + field + ":: in entry " + e.code);
            }
            switch (field) {
                case "Message" -> e.message = v;
                case "Cause" -> e.cause = v;
                default -> e.action = v;
            }
        }

        ReferenceException error(int line, String message) {
            return new ReferenceException(file + ":" + line + ": " + message);
        }
    }

    /** Builds the AsciiDoc of the reference, after checking the details against the bundles. */
    static String render(Map<String, Bundle> bundles, Details details) {
        List<String> problems = new ArrayList<>();
        for (String name : bundles.keySet()) {
            if (!details.families.containsKey(name)) {
                problems.add("no '== " + name + "' section for " + bundles.get(name).bundleClass()
                        + ": add one with an introduction of the exception");
            }
        }
        for (Bundle b : bundles.values()) {
            for (Map.Entry<Integer, String> m : b.messages().entrySet()) {
                String problem = patternProblem(m.getValue());
                if (problem != null) {
                    problems.add(b.bundleClass() + " error code " + m.getKey() + ": " + problem);
                }
            }
        }
        // the codes of each section: those of its bundle and those described with a Message:: of their own
        List<Map.Entry<Family, TreeMap<Integer, Entry>>> sections = new ArrayList<>();
        Map<Integer, String> owners = new TreeMap<>();
        for (Family f : details.families.values()) {
            Bundle b = bundles.get(f.name);
            if (b == null) {
                problems.add(details.file + ":" + f.line + ": no resource bundle for " + f.name
                        + " on the class path: remove the section or fix its name");
                continue;
            }
            if (f.intro.toString().isBlank()) {
                problems.add(details.file + ":" + f.line + ": " + f.name + " has no introduction");
            }
            TreeMap<Integer, Entry> codes = new TreeMap<>();
            for (int code : b.messages().keySet()) {
                codes.put(code, f.entries.get(code));
            }
            for (Entry e : f.entries.values()) {
                if (b.messages().containsKey(e.code) || e.message != null) {
                    codes.put(e.code, e);
                } else {
                    problems.add(details.file + ":" + e.line + ": " + f.name + " has no error code " + e.code
                            + ": remove the entry, or add Message:: if the code is thrown with a message from elsewhere");
                }
            }
            for (int code : codes.keySet()) {
                String other = owners.put(code, f.name);
                if (other != null) {
                    problems.add("error code " + code + " is in both " + other + " and " + f.name
                            + ": the reference needs one anchor per code");
                }
            }
            sections.add(Map.entry(f, codes));
        }
        if (!problems.isEmpty()) {
            throw new ReferenceException(problems.size() + " problem(s):" + System.lineSeparator() + "  "
                    + String.join(System.lineSeparator() + "  ", problems));
        }
        sections.sort((x, y) -> Integer.compare(x.getValue().firstKey(), y.getValue().firstKey()));

        StringBuilder out = new StringBuilder();
        out.append("////\n")
           .append("    Generated by docs/docs.jpa/src/main/error-codes/ErrorCodeReference.java from the exception\n")
           .append("    resource bundles and error-code-details.adoc. Do not edit: change those instead.\n")
           .append("////\n\n");
        out.append(details.preamble.toString().strip()).append('\n');
        for (Map.Entry<Family, TreeMap<Integer, Entry>> section : sections) {
            Family f = section.getKey();
            TreeMap<Integer, Entry> codes = section.getValue();
            Bundle b = bundles.get(f.name);
            out.append("\n[[").append(anchor(f.name)).append("]]\n")
               .append("=== ").append(title(f.name)).append(" (")
               .append(range(codes.firstKey(), codes.lastKey())).append(")\n\n")
               .append("Class: `").append(b.exceptionClass()).append("`\n\n")
               .append(f.intro.toString().strip()).append('\n');
            out.append("\n[cols=\"1,4\",options=\"header\"]\n|===\n|Code |Message, cause and action\n");
            for (Map.Entry<Integer, Entry> me : codes.entrySet()) {
                int code = me.getKey();
                Entry e = me.getValue();
                out.append("\n|[[").append(codeAnchor(code)).append("]]EclipseLink-").append(code).append("\na|");
                if (e != null && e.message != null) {
                    out.append(cell(e.message)).append('\n');
                } else {
                    out.append("pass:c[").append(cell(passText(display(b.messages().get(code))))).append("]\n");
                }
                if (e != null && e.cause != null) {
                    out.append("\n*Cause:* ").append(cell(e.cause)).append('\n');
                }
                if (e != null && e.action != null) {
                    out.append("\n*Action:* ").append(cell(e.action)).append('\n');
                }
            }
            out.append("|===\n");
        }
        return out.toString();
    }

    /** Anchor of an exception type section, such as {@code concurrencyexception}. */
    static String anchor(String name) {
        return name.toLowerCase(java.util.Locale.ROOT);
    }

    /** Anchor of an error code, such as {@code eclipselink-2011}. */
    static String codeAnchor(int code) {
        return "eclipselink-" + code;
    }

    /** Section title: {@code XMLMarshalException} becomes {@code XML Marshal Exceptions}. */
    static String title(String name) {
        String base = name.substring(0, name.length() - "Exception".length());
        return String.join(" ", base.split("(?<=[a-z])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")) + " Exceptions";
    }

    static String range(int first, int last) {
        return first == last ? String.valueOf(first) : first + "\u2013" + last;
    }

    /**
     * Why ExceptionMessageGenerator can't show the bundle message as written, or null.
     * It formats every message with MessageFormat, where a single quote starts quoted
     * text: the quote is dropped, and so is any parameter up to the next quote
     * ("query's" shows as "querys"). EclipseLink messages don't quote on purpose, so
     * every apostrophe must be written as ''.
     */
    static String patternProblem(String pattern) {
        if (pattern.replace("''", "").indexOf('\'') >= 0) {
            return "a single quote, which MessageFormat drops (with any parameter up to the next quote):"
                    + " write an apostrophe as '' in \"" + pattern + "\"";
        }
        try {
            new MessageFormat(pattern);
        } catch (IllegalArgumentException e) {
            return "not a valid MessageFormat pattern (" + e.getMessage() + "): \"" + pattern + "\"";
        }
        return null;
    }

    /**
     * The message as the exception shows it, with its parameters as {0}, {1}...:
     * the bundle text goes through MessageFormat, so '' becomes ' and quoted text
     * loses its quotes, just as at run time.
     */
    static String display(String pattern) {
        int max = -1;
        Matcher m = PLACEHOLDER.matcher(pattern);
        while (m.find()) {
            max = Math.max(max, Integer.parseInt(m.group(1)));
        }
        Object[] args = new Object[max + 1];
        for (int i = 0; i <= max; i++) {
            args[i] = "{" + i + "}";
        }
        String text;
        try {
            text = MessageFormat.format(pattern, args);
        } catch (IllegalArgumentException e) {
            text = pattern;
        }
        // one line: the parameters that EclipseLink fills with line breaks stay visible as {n}
        return text.replaceAll("\\s+", " ").strip();
    }

    /**
     * Text for an inline pass:c[] macro, which applies only the special-character
     * substitution. Inside the macro only a closing bracket needs a backslash.
     */
    static String passText(String text) {
        return text.replace("]", "\\]");
    }

    /**
     * Text for a table cell: a vertical bar would end the cell, so it gets a backslash,
     * which Asciidoctor removes when it splits the row into cells.
     */
    static String cell(String text) {
        return text.replace("|", "\\|");
    }
}
