package no.sikt.graphitron.model.boot;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Holds the store's readers to the guarded door. The graph's read,
 * {@code StoreReader.read(graphName, query)}, refuses a graph whose capture is unfinished;
 * {@link StoreReader#readStoreWide} asks no graph's progress, so a graph's rows read through it can
 * be read between two gatherers' commits. Every main-source call of the store-wide door is therefore
 * named here with the reason it reads the store as a whole, and a new one fails this test until it
 * either moves to the guarded door or joins the list with a reason.
 *
 * <p>Textual, as the repository's other source gates are: a call is {@code .readStoreWide(}, keyed by
 * its file and the method declared nearest above it. The second case holds the plainest misuse out
 * even of a listed call: a store-wide read that builds a graph's {@code StoreHandle} is a graph's
 * read through the unguarded door.
 */
class StoreWideReadCensusTest {

    /** The modules whose main sources hold the store's readers. */
    private static final List<String> MODULES = List.of(
        "graphitron-model", "graphitron-lsp", "graphitron-mcp", "graphitron-maven-plugin");

    /**
     * Every main-source store-wide read, as {@code module/path/File.java#method}, with why it reads
     * the store across graphs. Every other main-source read names its graphs and goes through the
     * guarded door.
     */
    private static final Map<String, String> STORE_WIDE = Map.of(
        "graphitron-mcp/src/main/java/no/sikt/graphitron/mcp/GraphitronMcpServer.java#slowestAcrossGraphs",
        "status names the slowest statements across every graph the store holds",
        "graphitron-mcp/src/main/java/no/sikt/graphitron/mcp/GraphitronMcpServer.java#graphNames",
        "a call that names a graph is checked against the names the store holds",
        "graphitron-mcp/src/main/java/no/sikt/graphitron/mcp/GraphsTool.java#graphsResult",
        "graphs lists every graph the store holds and how each one's capture stands",
        "graphitron-mcp/src/main/java/no/sikt/graphitron/mcp/CaptureTool.java#captured",
        "capture finds which graph its Maven process read, before reading that graph's rows");

    /**
     * Every main-source call that runs SQL from outside through {@link StoreQueryReader}, which
     * asks no graph's progress either and names the unfinished graphs beside its rows instead.
     */
    private static final Map<String, String> SQL_FROM_OUTSIDE = Map.of(
        "graphitron-mcp/src/main/java/no/sikt/graphitron/mcp/StoreQueryTool.java#queryResult",
        "store.query runs an agent's SQL, and the store cannot tell which graphs it is about");

    private static final Pattern CALL = Pattern.compile("\\.readStoreWide\\(");

    /** A query reader's call, looked for in the files that name the type. */
    private static final Pattern OUTSIDE_CALL = Pattern.compile("\\.query\\(");

    /**
     * A method or constructor declaration's head, nearest above a call: modifiers and a return type
     * or none, a name, and an opening parenthesis, on a line that is not a statement.
     */
    private static final Pattern DECLARATION = Pattern.compile(
        "^\\s*(?:@\\w+\\s+)*(?:(?:public|protected|private|static|final|synchronized|default|abstract)\\s+)*"
            + "(?:<[^>]+>\\s+)?(?:[\\w.<>\\[\\]?, ]+\\s+)?(\\w+)\\s*\\(");

    private static final Set<String> NOT_DECLARATIONS = Set.of(
        "if", "for", "while", "switch", "catch", "return", "new", "throw", "synchronized", "try");

    @Test
    void everyStoreWideReadIsListedWithItsReason() {
        var found = new TreeSet<String>();
        for (var call : calls()) {
            found.add(call.key());
        }
        assertThat(found)
            .as("main-source calls of StoreReader.readStoreWide; a graph's read goes through "
                + "read(graphName, ...), and a read of the store as a whole joins STORE_WIDE with "
                + "its reason")
            .containsExactlyInAnyOrderElementsOf(STORE_WIDE.keySet());
    }

    @Test
    void everyCallThatRunsSqlFromOutsideIsListedWithItsReason() {
        var found = new TreeSet<String>();
        for (var call : calls(OUTSIDE_CALL, "StoreQueryReader")) {
            found.add(call.key());
        }
        assertThat(found)
            .as("main-source calls of StoreQueryReader.query, which reads a graph's rows with its "
                + "capture unfinished; a query written here goes through StoreReader")
            .containsExactlyInAnyOrderElementsOf(SQL_FROM_OUTSIDE.keySet());
    }

    @Test
    void noStoreWideReadBuildsAGraphsHandle() {
        var offenders = new TreeMap<String, String>();
        for (var call : calls()) {
            if (call.argument().contains("new StoreHandle(")) {
                offenders.put(call.key(), call.argument());
            }
        }
        assertThat(offenders)
            .as("a store-wide read that builds a StoreHandle is one graph's read through the "
                + "unguarded door; call read(graphName, ...) instead")
            .isEmpty();
    }

    @Test
    void theScanReachesTheReaderItself() {
        assertThat(sources())
            .as("the census walks the modules' main sources, the reader's own file among them")
            .anyMatch(path -> path.endsWith(Path.of("boot", "StoreReader.java")));
    }

    private record Call(String key, String argument) {}

    private static List<Call> calls() {
        return calls(CALL, "");
    }

    /** The calls {@code pattern} finds in the main sources that contain {@code naming}. */
    private static List<Call> calls(Pattern pattern, String naming) {
        var root = repositoryRoot();
        var calls = new ArrayList<Call>();
        for (Path file : sources()) {
            String text = read(file);
            if (!text.contains(naming)) {
                continue;
            }
            String relative = root.relativize(file).toString().replace('\\', '/');
            Matcher matcher = pattern.matcher(text);
            while (matcher.find()) {
                calls.add(new Call(relative + "#" + enclosingMethod(text, matcher.start()),
                    argument(text, matcher.end())));
            }
        }
        return calls;
    }

    /** The name of the declaration nearest above {@code offset}, or {@code ?} where none is. */
    private static String enclosingMethod(String text, int offset) {
        String[] lines = text.substring(0, offset).split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i];
            if (line.contains(";") || line.contains("->") || line.strip().startsWith("*")
                    || line.strip().startsWith("//")) {
                continue;
            }
            Matcher matcher = DECLARATION.matcher(line);
            if (matcher.find() && !NOT_DECLARATIONS.contains(matcher.group(1))) {
                return matcher.group(1);
            }
        }
        return "?";
    }

    /** The text inside the call's parentheses, from just past its opening one. */
    private static String argument(String text, int from) {
        int depth = 1;
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                return text.substring(from, i);
            }
        }
        return text.substring(from);
    }

    private static List<Path> sources() {
        var root = repositoryRoot();
        var files = new ArrayList<Path>();
        for (String module : MODULES) {
            Path main = root.resolve(module).resolve("src/main/java");
            assertThat(main).as("module %s's main sources", module).isDirectory();
            try (Stream<Path> walk = Files.walk(main)) {
                walk.filter(path -> path.toString().endsWith(".java")).forEach(files::add);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return files;
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Walks up from the module directory surefire runs in to the reactor root. */
    private static Path repositoryRoot() {
        Path cwd = Path.of("").toAbsolutePath();
        for (Path p = cwd; p != null; p = p.getParent()) {
            if (Files.isRegularFile(p.resolve("roadmap/workflow.adoc"))) {
                return p;
            }
        }
        throw new IllegalStateException("could not locate the repository root above " + cwd);
    }
}
