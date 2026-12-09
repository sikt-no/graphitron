package no.sikt.graphitron.lsp;

import no.sikt.graphitron.model.test.FactDocuments;
import org.assertj.core.groups.Tuple;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.tuple;

/**
 * A real Java source under a fact document's source root, read back for where its declarations start
 * and what their doc comments say, so a case asserting a jump or a hover into it finds the expected
 * line, column and text in the file rather than hard-coding them.
 *
 * <p>A declaration starts where the parse positions it: at its first modifier or annotation, after
 * its doc comment. {@link #at} walks back to that line from the one naming the declaration.
 */
record JavaSource(String relative, List<String> lines) {

    /** The service corpus's sources, a root a document names. */
    static final String SERVICES = "graphitron-sakila-service/src/main/java";

    /** The generated catalog's sources, a root a document names. */
    static final String CATALOG = "graphitron-sakila-db/target/generated-sources/jooq";

    /** {@code fqn}'s file under the source root {@code root}, as the document names the root. */
    static JavaSource of(String root, String fqn) {
        String relative = fqn.replace('.', '/') + ".java";
        try {
            return new JavaSource(relative, Files.readAllLines(FactDocuments.sourceRoot(root).resolve(relative)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The zero-based line and column the first declaration whose text contains {@code needle} starts
     * at, as a location's start is compared.
     */
    Tuple at(String needle) {
        int line = line(needle);
        return tuple(line, indent(line));
    }

    /** The zero-based line the first declaration whose text contains {@code needle} starts on. */
    int line(String needle) {
        int line = naming(needle);
        // Upward through the modifiers and annotations, an annotation's own lines included: inside
        // its parentheses or braces every line belongs to it, whatever the line ends with.
        int open = 0;
        while (line > 0 && (open > 0 || continuesDeclaration(lines.get(line - 1)))) {
            String previous = lines.get(line - 1);
            open += count(previous, ')') - count(previous, '(') + count(previous, '}') - count(previous, '{');
            line--;
        }
        return line;
    }

    private static int count(String text, char c) {
        return (int) text.chars().filter(ch -> ch == c).count();
    }

    /**
     * The zero-based line and column {@code needle} itself starts at, for a declaration sharing its
     * line with another, such as a record component written on its record's line.
     */
    Tuple token(String needle) {
        int line = naming(needle);
        return tuple(line, lines.get(line).indexOf(needle));
    }

    /** The first line of text in the doc comment above the declaration containing {@code needle}. */
    String doc(String needle) {
        int end = line(needle) - 1;
        if (end < 0 || !lines.get(end).strip().endsWith("*/")) {
            throw new AssertionError("no doc comment above '" + needle + "' in " + relative);
        }
        int start = end;
        while (!lines.get(start).strip().startsWith("/**")) {
            start--;
        }
        for (int i = start; i <= end; i++) {
            String text = lines.get(i).strip();
            text = text.startsWith("/**") ? text.substring(3) : text;
            text = text.endsWith("*/") ? text.substring(0, text.length() - 2) : text;
            text = text.startsWith("*") ? text.substring(1) : text;
            if (!text.isBlank()) {
                return text.strip();
            }
        }
        throw new AssertionError("an empty doc comment above '" + needle + "' in " + relative);
    }

    private int naming(String needle) {
        return IntStream.range(0, lines.size()).filter(i -> lines.get(i).contains(needle)).findFirst()
            .orElseThrow(() -> new AssertionError("no '" + needle + "' in " + relative));
    }

    private int indent(int line) {
        String text = lines.get(line);
        return text.length() - text.stripLeading().length();
    }

    /** Whether {@code previous} is part of the declaration below it: a modifier or annotation line. */
    private static boolean continuesDeclaration(String previous) {
        String text = previous.strip();
        return !text.isEmpty() && !text.startsWith("//") && !text.endsWith("*/")
            && !text.endsWith(";") && !text.endsWith("{") && !text.endsWith("}");
    }
}
