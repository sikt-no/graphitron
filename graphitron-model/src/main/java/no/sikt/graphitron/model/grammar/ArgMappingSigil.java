package no.sikt.graphitron.model.grammar;

import no.sikt.graphitron.model.selection.GraphQLSelectionParseException;
import no.sikt.graphitron.model.selection.GraphQLSelectionParser;
import no.sikt.graphitron.model.selection.ParsedEntry;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Shared owner of the {@code argMapping} sigil vocabulary: {@code $session} binds a Java
 * parameter to the session handle the {@code <sessionState>} mount returned,
 * {@code $source.<column>} binds a routine parameter to a column of the row the routine is
 * applied to, and {@code $parentKeys} binds a condition parameter to the keys of its batch's parents. One owner (the literal set, the parse fork,
 * the messages, unit-pinnable directly), routed through by both the build-side parse
 * ({@code ArgBindingMap.parseArgMapping}) and fact capture's {@code @service} argMapping site,
 * so the two cannot drift on what a sigil is.
 *
 * <p>{@link #entries} divides the string before anything is tokenized, because the shared
 * {@code GraphQLSelectionParser.parseEntries} lexes {@code $}-prefixed text as a
 * {@code VARIABLE} token and hard-rejects it as a value: a sigil is taken as written, and every
 * path goes through {@code parseEntries}. GraphQL names cannot start
 * with {@code $}, so the sigil is lexically disjoint from argument and contextArgument names by
 * construction.
 */
public final class ArgMappingSigil {

    /**
     * Sigil literal. Authors write this exact value as an argMapping entry's right-hand side to
     * bind the Java parameter to the mount's returned session handle.
     */
    public static final String SESSION_LITERAL = "$session";

    /**
     * Sigil prefix of the member form. An entry's right-hand side {@code $session.<member>} binds
     * the parameter to one readable member of the session handle, exactly one name after the dot.
     */
    public static final String SESSION_MEMBER_PREFIX = "$session.";

    /**
     * Sigil prefix. An entry's right-hand side {@code $source.<column>} binds the parameter to that
     * column of the row the routine is applied to: the parent's row where the routine comes first
     * in its path, the table the preceding {@code @reference} reached otherwise. A bare name never
     * binds a column.
     */
    public static final String SOURCE_PREFIX = "$source.";

    /**
     * Sigil literal. At an {@code @outbox} entry's right-hand side, binds the payload key to the
     * field's success outcome: what the write produced, and for a field returning an id, that id.
     */
    public static final String RESULT_LITERAL = "$result";

    /**
     * Sigil prefix of the path form. {@code $result.<path>} binds the key to a member of the
     * outcome; the path is one or more dot-separated names.
     */
    public static final String RESULT_PREFIX = "$result.";

    /**
     * Sigil literal. At an {@code @outbox} entry's right-hand side, binds the payload key to the
     * field's failure outcome: the error the failure was reported as.
     */
    public static final String ERROR_LITERAL = "$error";

    /**
     * Sigil prefix of the path form. {@code $error.<path>} binds the key to a member of the error:
     * {@code __typename}, or a field its error types declare. The path is one or more dot-separated
     * names; whether it fits the message is the store's question, not the site's.
     */
    public static final String ERROR_PREFIX = "$error.";

    /**
     * Sigil prefix. {@code $scope.<member>} binds the key to one member of the field's scope, one
     * {@code graphitron_outbox_scope_member} states. Exactly one name after the dot.
     */
    public static final String SCOPE_PREFIX = "$scope.";

    /**
     * Sigil prefix. {@code $context.<key>} binds the parameter to the value the request context
     * carries under that key, exactly one name after the dot; {@code contextArguments: ["k"]} is
     * the pair {@code k: $context.k}. The store states what such a pair fills and judges which sites
     * read it, {@code @service} alone so far, so {@link #binding} has none for it.
     */
    public static final String CONTEXT_PREFIX = "$context.";

    /**
     * Sigil literal. At a {@code @condition} entry's right-hand side, binds the parameter to the
     * primary keys of the parents in the batch the condition's statement is built for: a field
     * graphitron resolves one batch of parents at a time. Where the occurrence has no such batch, the
     * store refuses it.
     */
    public static final String PARENT_KEYS_LITERAL = "$parentKeys";

    private ArgMappingSigil() {}

    /**
     * One lifted sigil entry's right-hand side, parsed once so every consumer switches on the
     * value instead of re-reading the string: a member cannot silently reach one emitter and not
     * the other. {@link #raw()} is the right-hand side as written, for diagnostics and fact capture.
     */
    public sealed interface Binding permits Binding.SessionHandle, Binding.SessionMember, Binding.SourceColumn,
            Binding.ResultRoot, Binding.ResultPath, Binding.ErrorRoot, Binding.ErrorPath,
            Binding.ScopeMember, Binding.ParentKeys {
        String raw();

        /** {@code $session}: the whole session handle. */
        record SessionHandle() implements Binding {
            @Override public String raw() { return SESSION_LITERAL; }
        }

        /** {@code $session.<member>}: one readable member of the session handle. */
        record SessionMember(String member) implements Binding {
            @Override public String raw() { return SESSION_MEMBER_PREFIX + member; }
        }

        /** {@code $source.<column>}: a column of the row a routine is applied to. */
        record SourceColumn(String column) implements Binding {
            @Override public String raw() { return SOURCE_PREFIX + column; }
        }

        /** {@code $result}: the field's success outcome as a whole. */
        record ResultRoot() implements Binding {
            @Override public String raw() { return RESULT_LITERAL; }
        }

        /** {@code $result.<path>}: a member of the outcome, one or more dot-separated names. */
        record ResultPath(List<String> segments) implements Binding {
            public ResultPath {
                segments = List.copyOf(segments);
            }
            @Override public String raw() { return RESULT_PREFIX + String.join(".", segments); }
        }

        /** {@code $error}: the error the field's failure was reported as, whole. */
        record ErrorRoot() implements Binding {
            @Override public String raw() { return ERROR_LITERAL; }
        }

        /** {@code $error.<path>}: a member of that error, one or more dot-separated names. */
        record ErrorPath(List<String> segments) implements Binding {
            public ErrorPath {
                segments = List.copyOf(segments);
            }
            @Override public String raw() { return ERROR_PREFIX + String.join(".", segments); }
        }

        /** {@code $scope.<member>}: one member of the field's scope. */
        record ScopeMember(String member) implements Binding {
            @Override public String raw() { return SCOPE_PREFIX + member; }
        }

        /** {@code $parentKeys}: the primary keys of the parents in the condition's batch. */
        record ParentKeys() implements Binding {
            @Override public String raw() { return PARENT_KEYS_LITERAL; }
        }
    }

    /**
     * What the {@code $}-prefixed right-hand side {@code rhs} of an {@link Entry} binds its parameter to,
     * whatever the directive: which of them gives it a meaning the store judges. A {@code $context} pair is
     * none of these, and {@link #contextKey} reads it.
     *
     * @throws GraphQLSelectionParseException where {@code rhs} is no sigil, or one in a shape it does not
     *         take
     */
    public static Binding binding(String rhs) {
        if (SESSION_LITERAL.equals(rhs)) {
            return new Binding.SessionHandle();
        }
        if (rhs.startsWith(SESSION_MEMBER_PREFIX)) {
            return new Binding.SessionMember(read(sessionMember(rhs), deepSessionPathMessage(rhs)));
        }
        if (sourceColumn(rhs) != null) {
            return new Binding.SourceColumn(sourceColumn(rhs));
        }
        if (RESULT_LITERAL.equals(rhs)) {
            return new Binding.ResultRoot();
        }
        if (rhs.startsWith(RESULT_PREFIX)) {
            return new Binding.ResultPath(read(resultPath(rhs), malformedResultPathMessage(rhs)));
        }
        if (ERROR_LITERAL.equals(rhs)) {
            return new Binding.ErrorRoot();
        }
        if (rhs.startsWith(ERROR_PREFIX)) {
            return new Binding.ErrorPath(read(errorPath(rhs), malformedErrorPathMessage(rhs)));
        }
        if (rhs.startsWith(SCOPE_PREFIX)) {
            return new Binding.ScopeMember(read(scopeMember(rhs), malformedScopeMemberMessage(rhs)));
        }
        if (PARENT_KEYS_LITERAL.equals(rhs)) {
            return new Binding.ParentKeys();
        }
        throw new GraphQLSelectionParseException(
            rhs.startsWith(CONTEXT_PREFIX) ? malformedContextKeyMessage(rhs) : unknownSigilMessage(rhs));
    }

    private static <T> T read(T parsed, String message) {
        if (parsed == null) {
            throw new GraphQLSelectionParseException(message);
        }
        return parsed;
    }

    /** One entry of an argMapping as written: the parameter it names and what it binds it to. */
    public record Entry(String parameter, String boundTo) {

        /** The entry names the call's tenant rather than a parameter: its left side is {@code $tenant}. */
        public boolean tenant() {
            return TENANT_TARGET.equals(parameter);
        }

        /**
         * The text the entry's right-hand side writes, unescaped, where that side is a literal; NULL
         * where it is a path or a sigil. {@link #entries} admits only a well-formed literal.
         */
        public String literal() {
            return boundTo.startsWith(LITERAL_QUOTE) ? literalValue(boundTo) : null;
        }
    }

    /** What opens and closes a literal right-hand side: a text written as a JSON string. */
    public static final String LITERAL_QUOTE = "\"";

    /** One entry's place in a mapping: from {@code start} up to, not including, {@code end}. */
    public record Span(int start, int end) {}

    /**
     * Where each entry of {@code text} lies: the stretches between the commas that stand outside a
     * literal, so a comma a text holds belongs to it. One more span than there are such commas, so a
     * trailing comma leaves an empty last span. Inside a literal a backslash escapes the character
     * after it; a literal left open runs to the end, which {@link #literalValue} then refuses.
     */
    public static List<Span> spans(String text) {
        return spans(text, false);
    }

    /**
     * {@link #spans(String)} over {@code text} as a reader of the source holds it: where
     * {@code graphqlEscaped}, the content of a single-quoted GraphQL string, still in that string's
     * escaping, so {@code \"} is a quote and {@code \\} a backslash, and every span points into the
     * text as written. A block string's content is what it says and needs no such reading.
     */
    public static List<Span> spans(String text, boolean graphqlEscaped) {
        var spans = new ArrayList<Span>();
        boolean inLiteral = false;
        boolean escapeNext = false;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (graphqlEscaped && c == '\\' && i + 1 < text.length()
                && (text.charAt(i + 1) == '"' || text.charAt(i + 1) == '\\')) {
                c = text.charAt(++i);
            }
            if (escapeNext) {
                escapeNext = false;
            } else if (inLiteral) {
                if (c == '\\') {
                    escapeNext = true;
                } else if (c == '"') {
                    inLiteral = false;
                }
            } else if (c == '"') {
                inLiteral = true;
            } else if (c == ',') {
                spans.add(new Span(start, i));
                start = i + 1;
            }
        }
        spans.add(new Span(start, text.length()));
        return spans;
    }

    /**
     * The text a literal right-hand side writes, its JSON escapes undone: {@code "a\"b"} is
     * {@code a"b}. The side must be one JSON string and nothing after it.
     *
     * @throws GraphQLSelectionParseException where it is not: left open, an unknown escape, or a
     *         control character written as itself
     */
    public static String literalValue(String rhs) {
        if (rhs == null || !rhs.startsWith(LITERAL_QUOTE)) {
            throw new GraphQLSelectionParseException("'" + rhs + "' is not a text; a text is written in double quotes");
        }
        var out = new StringBuilder();
        for (int i = 1; i < rhs.length(); i++) {
            char c = rhs.charAt(i);
            if (c == '"') {
                if (i != rhs.length() - 1) {
                    throw new GraphQLSelectionParseException("The text " + rhs.substring(0, i + 1)
                        + " is followed by '" + rhs.substring(i + 1) + "'; an entry's text is the whole right-hand side");
                }
                return out.toString();
            }
            if (c < 0x20) {
                throw new GraphQLSelectionParseException("The text " + rhs
                    + " holds a control character; write it as an escape, such as \\n");
            }
            if (c != '\\') {
                out.append(c);
                continue;
            }
            if (++i >= rhs.length()) {
                break;
            }
            char escaped = rhs.charAt(i);
            switch (escaped) {
                case '"', '\\', '/' -> out.append(escaped);
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case 'n' -> out.append('\n');
                case 'r' -> out.append('\r');
                case 't' -> out.append('\t');
                case 'u' -> {
                    if (i + 4 >= rhs.length() || !rhs.substring(i + 1, i + 5).matches("[0-9A-Fa-f]{4}")) {
                        throw new GraphQLSelectionParseException("The text " + rhs
                            + " has a \\u escape without four hex digits");
                    }
                    out.append((char) Integer.parseInt(rhs.substring(i + 1, i + 5), 16));
                    i += 4;
                }
                default -> throw new GraphQLSelectionParseException("The text " + rhs + " has the escape \\"
                    + escaped + ", which JSON does not know; the escapes are \\\", \\\\, \\/, \\b, \\f, \\n, \\r, \\t and \\uXXXX");
            }
        }
        throw new GraphQLSelectionParseException("The text " + rhs + " is not closed; end it with a double quote");
    }

    /** Message for a text where the mapping fills a method's parameters. */
    public static String textMessage(String raw) {
        return "the text " + raw + " is a value only an @construct mapping gives a meaning";
    }

    /**
     * The left-side sigil naming the value whose tenant a call runs on. It fills no parameter: the
     * pair's right side is a path like any other, and what it lands on routes the call.
     */
    public static final String TENANT_TARGET = "$tenant";

    /**
     * Every entry of {@code raw} in the order it was written, judging nothing about the site: the one
     * reading an argMapping has wherever it is written, for the store and for whoever reads the schema.
     *
     * <p>An entry is what stands between two commas ({@link #spans}), so a stretch writing two is refused
     * rather than read as its first. A side starting with {@code $}, and a text, is no name to the parser of
     * paths and is taken as written; every other side goes through it. A stretch writing nothing is no entry,
     * and empty or blank is no entries, which is identity for every parameter. A {@code #} comment outside a
     * text says nothing.
     *
     * @throws no.sikt.graphitron.model.selection.GraphQLSelectionParseException where a stretch does not
     *         parse, writes more than one entry, or writes nothing before its colon
     */
    public static List<Entry> entries(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        var entries = new ArrayList<Entry>();
        String text = withoutComments(raw);
        for (Span span : spans(text)) {
            String piece = text.substring(span.start(), span.end());
            int colon = piece.indexOf(':');
            String lhs = colon < 0 ? "" : piece.substring(0, colon).strip();
            String rhs = colon < 0 ? "" : piece.substring(colon + 1).strip();
            // Nothing before the colon names nothing to bind, whatever the right side is.
            if (colon >= 0 && lhs.isEmpty()) {
                throw new GraphQLSelectionParseException(
                    "the entry '" + piece.strip() + "' names nothing before its colon");
            }
            if (rhs.startsWith(LITERAL_QUOTE)) {
                literalValue(rhs);
                entries.add(new Entry(lhs, rhs));
            } else if (rhs.startsWith("$")) {
                if (rhs.chars().anyMatch(Character::isWhitespace)) {
                    throw moreThanOne(piece);
                }
                entries.add(new Entry(lhs, rhs));
            } else if (lhs.startsWith("$")) {
                // The path is read under a name of its own, the one written being none to the parser.
                path(piece, "path:" + piece.substring(colon + 1))
                    .ifPresent(entry -> entries.add(new Entry(lhs, entry.boundTo())));
            } else {
                path(piece, piece).ifPresent(entries::add);
            }
        }
        return entries;
    }

    /** {@code raw} with each {@code #} comment outside a text, up to its line's end, left out. */
    private static String withoutComments(String raw) {
        var out = new StringBuilder();
        boolean inLiteral = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (inLiteral && c == '\\' && i + 1 < raw.length()) {
                out.append(c).append(raw.charAt(++i));
                continue;
            }
            if (c == '"') {
                inLiteral = !inLiteral;
            }
            if (c == '#' && !inLiteral) {
                while (i + 1 < raw.length() && raw.charAt(i + 1) != '\n') {
                    i++;
                }
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    /** The one entry {@code text} writes, a name and a path; empty where it writes nothing. */
    private static Optional<Entry> path(String piece, String text) {
        List<ParsedEntry> parsed = GraphQLSelectionParser.parseEntries(text);
        if (parsed.size() > 1) {
            throw moreThanOne(piece);
        }
        return parsed.stream().findFirst()
            .map(entry -> new Entry(entry.key(), String.join(".", entry.segments())));
    }

    private static GraphQLSelectionParseException moreThanOne(String piece) {
        return new GraphQLSelectionParseException("'" + piece.strip().replaceAll("\\s+", " ")
            + "' writes more than one entry; separate entries with a comma");
    }

    /**
     * The column a {@code $source.<column>} right-hand side names, or {@code null} where
     * {@code rhs} is not that sigil with exactly one name after it.
     */
    public static String sourceColumn(String rhs) {
        if (rhs == null || !rhs.startsWith(SOURCE_PREFIX)) {
            return null;
        }
        String column = rhs.substring(SOURCE_PREFIX.length());
        return column.isEmpty() || column.indexOf('.') >= 0 ? null : column;
    }

    /**
     * The member a {@code $session.<member>} right-hand side names, or {@code null} where
     * {@code rhs} is not that sigil with exactly one non-empty name after the dot.
     */
    public static String sessionMember(String rhs) {
        if (rhs == null || !rhs.startsWith(SESSION_MEMBER_PREFIX)) {
            return null;
        }
        String member = rhs.substring(SESSION_MEMBER_PREFIX.length());
        return member.isEmpty() || member.indexOf('.') >= 0 ? null : member;
    }

    /**
     * The names a {@code $result.<path>} right-hand side walks, or {@code null} where {@code rhs} is
     * not that sigil with one or more non-empty dot-separated names after the prefix.
     */
    public static List<String> resultPath(String rhs) {
        if (rhs == null || !rhs.startsWith(RESULT_PREFIX)) {
            return null;
        }
        String[] segments = rhs.substring(RESULT_PREFIX.length()).split("\\.", -1);
        for (String segment : segments) {
            if (segment.isEmpty()) {
                return null;
            }
        }
        return List.of(segments);
    }

    /**
     * The names a {@code $error.<path>} right-hand side walks, or {@code null} where {@code rhs} is
     * not that sigil with one or more non-empty dot-separated names after the prefix.
     */
    public static List<String> errorPath(String rhs) {
        if (rhs == null || !rhs.startsWith(ERROR_PREFIX)) {
            return null;
        }
        String[] segments = rhs.substring(ERROR_PREFIX.length()).split("\\.", -1);
        for (String segment : segments) {
            if (segment.isEmpty()) {
                return null;
            }
        }
        return List.of(segments);
    }

    /**
     * The member a {@code $scope.<member>} right-hand side names, or {@code null} where {@code rhs}
     * is not that sigil with exactly one non-empty name after the dot.
     */
    public static String scopeMember(String rhs) {
        if (rhs == null || !rhs.startsWith(SCOPE_PREFIX)) {
            return null;
        }
        String member = rhs.substring(SCOPE_PREFIX.length());
        return member.isEmpty() || member.indexOf('.') >= 0 ? null : member;
    }

    /**
     * The key a {@code $context.<key>} right-hand side names, or {@code null} where {@code rhs} is
     * not that sigil with exactly one non-empty name after the dot.
     */
    public static String contextKey(String rhs) {
        if (rhs == null || !rhs.startsWith(CONTEXT_PREFIX)) {
            return null;
        }
        String key = rhs.substring(CONTEXT_PREFIX.length());
        return key.isEmpty() || key.indexOf('.') >= 0 ? null : key;
    }

    /** Canonical message for a {@code $context.} value that is not exactly one key. */
    public static String malformedContextKeyMessage(String raw) {
        return "'" + raw + "' is not a context binding; the form is " + CONTEXT_PREFIX
            + "<key>, exactly one key after the dot.";
    }

    /** Canonical message for a {@code $result.} path with an empty segment. */
    public static String malformedResultPathMessage(String raw) {
        return "'" + raw + "' is not a result binding; the form is " + RESULT_LITERAL + " or "
            + RESULT_PREFIX + "<name>[." + "<name>...], with no empty name between the dots.";
    }

    /** Canonical message for an {@code $error.} path with an empty segment. */
    public static String malformedErrorPathMessage(String raw) {
        return "'" + raw + "' is not an error binding; the form is " + ERROR_LITERAL + " or "
            + ERROR_PREFIX + "<name>[." + "<name>...], with no empty name between the dots.";
    }

    /** Canonical message for a {@code $scope.} value that is not exactly one member name. */
    public static String malformedScopeMemberMessage(String raw) {
        return "'" + raw + "' is not a scope binding; the form is " + SCOPE_PREFIX
            + "<member>, exactly one member name after the dot.";
    }

    /** Canonical message for a {@code $session.} path that is not exactly one member name. */
    public static String deepSessionPathMessage(String raw) {
        return "'" + raw + "' is not a session member binding; the form is " + SESSION_MEMBER_PREFIX
            + "<member>, exactly one member name after the dot (a nested path is not supported).";
    }

    /** Canonical message for a {@code $}-prefixed argMapping value that is not an admitted sigil. */
    public static String unknownSigilMessage(String raw) {
        return "Unknown sigil '" + raw + "' in argMapping; allowed: " + SESSION_LITERAL + ", "
            + SESSION_MEMBER_PREFIX + "<member>, " + SOURCE_PREFIX + "<column>, " + RESULT_LITERAL
            + ", " + RESULT_PREFIX + "<path>, " + ERROR_LITERAL + ", " + ERROR_PREFIX + "<path>, "
            + SCOPE_PREFIX + "<member>, " + CONTEXT_PREFIX + "<key>, " + PARENT_KEYS_LITERAL;
    }
}
