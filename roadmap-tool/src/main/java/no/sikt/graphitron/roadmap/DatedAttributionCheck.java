package no.sikt.graphitron.roadmap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Fails the build when a page or a source comment says who decided something and when: a dated
 * attribution to Alf or Filip, a ruling dated with no name, or a ruling quoted after a name. A
 * page states what is true in its Diátaxis kind's voice, and the record of a ruling (its words,
 * who signed it off, when) lives in the commit that captured it, so a dated quote on a page is a
 * decision log the documentation does not keep. {@code roadmap/} and commit messages are the
 * history and stay free to quote.
 *
 * <p><b>Habitats.</b> Published pages ({@code .adoc} under {@code docs/}), the guidance fragments
 * and DDL that render into them ({@code .adoc} and {@code .sql} under a module's main resources,
 * the DDL's comments and its {@code COMMENT ON} and rationale strings alike), the comment regions
 * of main and test Java (test string literals being provenance with no consumer surface, as the
 * roadmap-reference guard also treats them), and the instructions a session acts on
 * ({@code CLAUDE.md}, {@code .claude/agents/}, {@code .claude/skills/}). A habitat that yields no
 * file fails, so a moved tree cannot quietly shrink the scan to nothing.
 *
 * <p><b>A ceiling per file, only falling.</b> The attributions present when the check landed are
 * removed page by page, each only once Alf or Filip have settled what the page's rulings say. The
 * ceilings file holds each file's count; a file above its ceiling fails, so nothing new lands
 * while the gardening waits, and a file below it fails too, naming the lower ceiling to write, so
 * the ceiling follows the clean down and is never left room to grow back into.
 *
 * <p><b>What does not match.</b> A role statement with no date ("Alf and Filip decide"), and a
 * defect guidance fragment's review mark, a data format {@code DefectGuidance} reads, by its
 * {@code // reviewed:} prefix, on a fragment's first line or quoted as an example of the format.
 */
final class DatedAttributionCheck {

    /** The ceilings, one {@code <count> <path>} line per file still carrying attributions. */
    static final String CEILINGS = "roadmap-tool/src/main/resources/dated-attribution-ceilings.txt";

    /** The instruction documents scanned by name; every entry must exist. */
    static final List<String> SCANNED_DOCS = List.of("CLAUDE.md");

    /** The instruction trees scanned for {@code .md}; each must yield a file. */
    static final List<String> INSTRUCTION_TREES = List.of(".claude/agents", ".claude/skills");

    /** Directory names never descended into, wherever they sit: build output and VCS. */
    private static final List<String> SKIPPED_DIRS = List.of("target", "node_modules", ".git");

    /** Paths under the root never descended into: the history, and other sessions' worktrees. */
    private static final List<String> SKIPPED_PATHS = List.of("roadmap", ".claude/worktrees");

    /**
     * The shapes of an attribution, each allowed to run across a line break, since a wrapped
     * page or comment splits {@code (Alf,} from its date as often as not. One clause is the
     * window: a period or semicolon ends it, so a name in one sentence and a date in the next
     * are not paired.
     */
    static final List<Pattern> SHAPES = List.of(
        Pattern.compile("\\b(?:Alf|Filip)\\b[^.;]{0,60}?\\b20\\d\\d-\\d\\d"),
        Pattern.compile("\\bruled by (?:Alf|Filip)\\b"),
        Pattern.compile("\\bruled 20\\d\\d-\\d\\d"),
        Pattern.compile("\\b20\\d\\d-\\d\\d(?:-\\d\\d)? ruling\\b"),
        Pattern.compile("\\b(?:Alf|Filip)\\b[^.;\\n]{0,20}?:\\s*[\"“]"));

    /** The guidance review mark, a data format rather than an attribution, up to where a quotation of it ends. */
    private static final Pattern REVIEW_MARK = Pattern.compile("// reviewed:[^)'\\n]*");

    private DatedAttributionCheck() {}

    /** One attribution: the file, its line, and the matched text. */
    record Finding(String file, int line, String text) {}

    /** A scan: the findings, the habitats that yielded nothing, and how many files were read. */
    record Result(List<Finding> findings, List<String> empty, int scanned) {
        Map<String, Integer> counts() {
            Map<String, Integer> counts = new TreeMap<>();
            findings.forEach(f -> counts.merge(f.file(), 1, Integer::sum));
            return counts;
        }
    }

    /**
     * Entry point invoked by {@link Main}: {@code <repo-root> [--print-counts]}. The second form
     * prints each file's count in the ceilings file's own format and fails nothing, for writing
     * a lowered ceiling. Throws {@link BuildFailure} on a finding, for the reason that class
     * gives.
     */
    static int run(List<String> args) throws IOException {
        if (args.isEmpty() || args.size() > 2 || (args.size() == 2 && !args.get(1).equals("--print-counts"))) {
            System.err.println("usage: check-dated-attributions <repo-root> [--print-counts]");
            return 64;
        }
        Path root = Path.of(args.get(0)).toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            System.err.println("not a directory: " + root);
            return 64;
        }
        Result result = scan(root);
        if (args.size() == 2) {
            result.counts().forEach((file, n) -> System.out.println(n + " " + file));
            return 0;
        }
        if (!result.empty().isEmpty()) {
            System.err.println("check-dated-attributions: habitat(s) yielding no file under " + root
                + "; repoint DatedAttributionCheck to where they moved:");
            result.empty().forEach(e -> System.err.println("  " + e));
            throw new BuildFailure("dated-attribution habitat yields no file");
        }
        List<String> problems = compare(result, readCeilings(root.resolve(CEILINGS)));
        if (problems.isEmpty()) {
            System.out.println("check-dated-attributions: " + result.findings().size()
                + " attribution(s) within their ceilings across " + result.scanned() + " file(s).");
            return 0;
        }
        System.err.println("check-dated-attributions: a page states what is true, never who decided"
            + " it or when; the record of a ruling is the commit that captured it, and a ruling"
            + " reaches a page only as a decision Alf or Filip sign off (roadmap/workflow.adoc).");
        problems.forEach(p -> System.err.println("  " + p));
        throw new BuildFailure("dated attributions outside their ceilings");
    }

    /**
     * Each file over its ceiling, with its findings; each file under its ceiling, with the
     * lowered line to write; and each ceiling naming a file that no longer carries any.
     */
    static List<String> compare(Result result, Map<String, Integer> ceilings) {
        List<String> problems = new ArrayList<>();
        Map<String, Integer> counts = result.counts();
        counts.forEach((file, n) -> {
            int ceiling = ceilings.getOrDefault(file, 0);
            if (n > ceiling) {
                problems.add(file + ": " + n + " attribution(s) against a ceiling of " + ceiling
                    + "; state the rule in the page's own voice and put who decided and when in the"
                    + " commit message:");
                result.findings().stream().filter(f -> f.file().equals(file))
                    .forEach(f -> problems.add("    " + f.file() + ":" + f.line() + ": " + f.text()));
            } else if (n < ceiling) {
                problems.add(file + ": " + n + " attribution(s) under a ceiling of " + ceiling
                    + "; lower it in " + CEILINGS + " to: " + n + " " + file);
            }
        });
        ceilings.forEach((file, ceiling) -> {
            if (!counts.containsKey(file) && ceiling > 0) {
                problems.add(file + ": no attribution left under a ceiling of " + ceiling
                    + "; remove its line from " + CEILINGS);
            }
        });
        return problems;
    }

    /** Reads the ceilings file; blank lines and {@code #} comments are skipped. */
    static Map<String, Integer> readCeilings(Path file) throws IOException {
        Map<String, Integer> ceilings = new TreeMap<>();
        if (!Files.isRegularFile(file)) {
            return ceilings;
        }
        for (String line : Files.readAllLines(file)) {
            String t = line.strip();
            if (t.isEmpty() || t.startsWith("#")) continue;
            int space = t.indexOf(' ');
            ceilings.put(t.substring(space + 1).strip(), Integer.parseInt(t.substring(0, space)));
        }
        return ceilings;
    }

    /** Walks every habitat under {@code root} and collects the attributions in each file. */
    static Result scan(Path root) throws IOException {
        List<Finding> findings = new ArrayList<>();
        List<String> empty = new ArrayList<>();
        int scanned = 0;
        for (String doc : SCANNED_DOCS) {
            Path file = root.resolve(doc);
            if (!Files.isRegularFile(file)) {
                empty.add(doc);
                continue;
            }
            findings.addAll(match(doc, Files.readString(file)));
            scanned++;
        }
        for (String tree : INSTRUCTION_TREES) {
            int before = scanned;
            for (Path file : walk(root, root.resolve(tree), ".md")) {
                findings.addAll(match(rel(root, file), Files.readString(file)));
                scanned++;
            }
            if (scanned == before) empty.add(tree);
        }
        int before = scanned;
        for (Path file : walk(root, root.resolve("docs"), ".adoc")) {
            findings.addAll(match(rel(root, file), Files.readString(file)));
            scanned++;
        }
        if (scanned == before) empty.add("docs");
        int sources = 0;
        for (Path file : walk(root, root, null)) {
            String rel = rel(root, file);
            String name = file.getFileName().toString();
            if (rel.contains("/src/main/resources/") && (name.endsWith(".adoc") || name.endsWith(".sql"))) {
                findings.addAll(match(rel, Files.readString(file)));
            } else if ((rel.contains("/src/main/java/") || rel.contains("/src/test/java/")) && name.endsWith(".java")) {
                findings.addAll(match(rel, comments(Files.readString(file))));
            } else {
                continue;
            }
            scanned++;
            sources++;
        }
        if (sources == 0) empty.add("module sources");
        return new Result(findings, empty, scanned);
    }

    /** The attributions in {@code text}, numbered by the line each starts on. */
    static List<Finding> match(String file, String text) {
        String masked = REVIEW_MARK.matcher(text).replaceAll(m -> " ".repeat(m.group().length()));
        List<Finding> out = new ArrayList<>();
        List<int[]> taken = new ArrayList<>();
        for (Pattern shape : SHAPES) {
            Matcher m = shape.matcher(masked);
            while (m.find()) {
                int start = m.start();
                if (taken.stream().anyMatch(r -> start < r[1] && m.end() > r[0])) continue;
                taken.add(new int[] {start, m.end()});
                out.add(new Finding(file, lineOf(masked, start), m.group().replaceAll("\\s+", " ")));
            }
        }
        return out;
    }

    /**
     * {@code source} with everything outside comments blanked and line breaks kept, so a match
     * keeps its line number. Strings, characters and text blocks are skipped, which is what
     * keeps a test's assertion description out of the scan.
     */
    static String comments(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int i = 0;
        int n = source.length();
        while (i < n) {
            char c = source.charAt(i);
            if (source.startsWith("//", i)) {
                int end = source.indexOf('\n', i);
                end = end < 0 ? n : end;
                out.append(source, i, end);
                i = end;
            } else if (source.startsWith("/*", i)) {
                int end = source.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                out.append(source, i, end);
                i = end;
            } else if (source.startsWith("\"\"\"", i)) {
                int end = source.indexOf("\"\"\"", i + 3);
                end = end < 0 ? n : end + 3;
                blank(out, source, i, end);
                i = end;
            } else if (c == '"' || c == '\'') {
                int j = i + 1;
                while (j < n && source.charAt(j) != c && source.charAt(j) != '\n') {
                    j += source.charAt(j) == '\\' ? 2 : 1;
                }
                int end = Math.min(n, j + 1);
                blank(out, source, i, end);
                i = end;
            } else {
                out.append(c == '\n' ? '\n' : ' ');
                i++;
            }
        }
        return out.toString();
    }

    private static void blank(StringBuilder out, String source, int from, int to) {
        for (int k = from; k < to; k++) {
            out.append(source.charAt(k) == '\n' ? '\n' : ' ');
        }
    }

    private static int lineOf(String text, int offset) {
        int line = 1;
        for (int k = 0; k < offset; k++) {
            if (text.charAt(k) == '\n') line++;
        }
        return line;
    }

    /**
     * Regular files under {@code dir} ending in {@code suffix} (any, if null), skipping
     * {@link #SKIPPED_DIRS} by name and {@link #SKIPPED_PATHS} under {@code root}.
     */
    private static List<Path> walk(Path root, Path dir, String suffix) throws IOException {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<Path> files = new ArrayList<>();
        Files.walkFileTree(dir, new java.nio.file.SimpleFileVisitor<>() {
            @Override
            public java.nio.file.FileVisitResult preVisitDirectory(Path d, java.nio.file.attribute.BasicFileAttributes a) {
                boolean skipped = !d.equals(dir) && (SKIPPED_DIRS.contains(d.getFileName().toString())
                    || SKIPPED_PATHS.contains(rel(root, d)));
                return skipped ? java.nio.file.FileVisitResult.SKIP_SUBTREE : java.nio.file.FileVisitResult.CONTINUE;
            }

            @Override
            public java.nio.file.FileVisitResult visitFile(Path f, java.nio.file.attribute.BasicFileAttributes a) {
                if (a.isRegularFile() && (suffix == null || f.getFileName().toString().endsWith(suffix))) {
                    files.add(f);
                }
                return java.nio.file.FileVisitResult.CONTINUE;
            }
        });
        files.sort(null);
        return files;
    }

    private static String rel(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }
}
