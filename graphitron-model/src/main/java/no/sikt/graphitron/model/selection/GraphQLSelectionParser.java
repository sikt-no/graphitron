package no.sikt.graphitron.model.selection;

import java.util.ArrayList;
import java.util.List;

/**
 * Parser for the {@code argMapping} entry syntax, a comma-separated list of
 * {@code key: dotted.path} entries, over the GraphQL-style {@link Lexer}.
 */
public final class GraphQLSelectionParser {

    private GraphQLSelectionParser() {}

    /**
     * Parses {@code input} as a comma-separated list of {@code key: dotted.path} entries.
     *
     * <p>The entry point for {@code argMapping} dot-path expressions. Raises {@link GraphQLSelectionParseException} on syntactic problems. Duplicate-key
     * detection is delegated to the consumer, since "duplicate Java parameter" reads
     * differently from "duplicate GraphQL field" depending on the binder.
     */
    public static List<ParsedEntry> parseEntries(String input) {
        if (input == null || input.isBlank()) {
            return List.of();
        }
        var lexer = new Lexer(input);
        var entries = new ArrayList<ParsedEntry>();
        while (lexer.peek().kind() != TokenKind.EOF) {
            var keyTok = lexer.next();
            if (keyTok.kind() != TokenKind.NAME) {
                throw new GraphQLSelectionParseException(
                    "expected an entry key but got " + keyTok);
            }
            var colon = lexer.next();
            if (colon.kind() != TokenKind.COLON) {
                throw new GraphQLSelectionParseException(
                    "expected ':' after entry key '" + keyTok.value() + "' but got " + colon);
            }
            var valueTok = lexer.next();
            if (valueTok.kind() != TokenKind.NAME) {
                throw new GraphQLSelectionParseException(
                    "expected a value name after ':' for entry '" + keyTok.value()
                    + "' but got " + valueTok);
            }
            // The lexer accepts dots within names, so a dotted path arrives as one token.
            // Split into segments and reject empty ones (e.g. "a..b" or "a.").
            var parts = valueTok.value().split("\\.", -1);
            for (var part : parts) {
                if (part.isEmpty()) {
                    throw new GraphQLSelectionParseException(
                        "entry '" + keyTok.value() + "' has an empty path segment in '"
                        + valueTok.value() + "' — segments must be non-empty identifiers");
                }
            }
            entries.add(new ParsedEntry(keyTok.value(), List.of(parts)));
        }
        return entries;
    }
}
