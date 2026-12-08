package no.sikt.graphitron.lsp;

import no.sikt.graphitron.model.test.FactGraphs;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A fact document's one rendered schema file, read back for a case that opens the document's own
 * text as its buffer: its path, its URI as a location names it, and its text, with the line and
 * column lookups such a case finds its cursors and expected sites by, rather than hard-coding them.
 */
record RenderedDocument(String path, String uri, String text) {

    /** {@code path}'s rendered file, capturing its graph first if no class has yet. */
    static RenderedDocument of(FactGraphs.Reader facts, String path) {
        var files = StoreFixture.documentFiles(facts, path);
        assertThat(files).as("%s renders one schema file", path).hasSize(1);
        var file = files.getFirst();
        try {
            return new RenderedDocument(path, file.toUri().toString(), Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    String[] lines() {
        return text.split("\n", -1);
    }

    /** The one zero-based line containing {@code needle}. */
    int lineOf(String needle) {
        var lines = lines();
        var found = IntStream.range(0, lines.length).filter(i -> lines[i].contains(needle)).toArray();
        assertThat(found).as("lines of %s containing '%s'", path, needle).hasSize(1);
        return found[0];
    }

    /** The first zero-based line from {@code anchor}'s on that contains {@code needle}. */
    int lineAfter(String anchor, String needle) {
        var lines = lines();
        int from = lineOf(anchor);
        return IntStream.range(from, lines.length).filter(i -> lines[i].contains(needle)).findFirst()
            .orElseThrow(() -> new AssertionError("no '" + needle + "' after '" + anchor + "' in " + path));
    }

    /** Where {@code needle} starts on one zero-based line. */
    int column(int line, String needle) {
        int column = lines()[line].indexOf(needle);
        assertThat(column).as("'%s' on line %d of %s", needle, line, path).isNotNegative();
        return column;
    }

    /** The line and the column {@code needle} starts at on it, as a location's start is compared. */
    org.assertj.core.groups.Tuple at(int line, String needle) {
        return org.assertj.core.api.Assertions.tuple(line, column(line, needle));
    }

    /** The text with the first {@code from} on one line replaced by {@code to}. */
    String edited(int line, String from, String to) {
        var lines = lines();
        assertThat(lines[line]).contains(from);
        lines[line] = lines[line].replaceFirst(Pattern.quote(from), Matcher.quoteReplacement(to));
        return String.join("\n", lines);
    }
}
