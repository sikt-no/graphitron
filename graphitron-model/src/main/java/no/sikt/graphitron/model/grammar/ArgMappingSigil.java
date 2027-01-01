package no.sikt.graphitron.model.grammar;

import no.sikt.graphitron.model.selection.GraphQLSelectionParseException;
import no.sikt.graphitron.model.selection.GraphQLSelectionParser;
import no.sikt.graphitron.model.selection.ParsedEntry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared owner of the {@code argMapping} sigil vocabulary: {@code $session} binds a Java
 * parameter to the session handle the {@code <sessionState>} mount returned,
 * {@code $source.<column>} binds a routine parameter to a column of the row the routine is
 * applied to, and {@code $parentKeys} binds a condition parameter to the keys of its batch's parents. One owner (the literal set, the parse fork, the admitted-site predicate,
 * the canonical messages, unit-pinnable directly), routed through by both the build-side parse
 * ({@code ArgBindingMap.parseArgMapping}) and fact capture's {@code @service} argMapping site,
 * so the two cannot drift on what a sigil is.
 *
 * <p>The scan runs on the raw string <em>before</em> tokenization, because the shared
 * {@code GraphQLSelectionParser.parseEntries} lexes {@code $}-prefixed text as a
 * {@code VARIABLE} token and hard-rejects it as a value; sigil entries are lifted out here and
 * the residual entries delegate to {@code parseEntries} unchanged. GraphQL names cannot start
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
     * read it, {@code @service} alone so far; {@link #scan}, the parse of the sites still read off
     * the schema, refuses it at each.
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
     * The argMapping sites, for the per-site admission rule: {@code $session} (whole handle or one
     * member) is admitted at the {@code @service} and {@code @condition} argMappings, and one member
     * of it at {@code @outbox}, whose payload is JSON and so cannot carry a whole handle; every other
     * site rejects it naming the admitted ones (the {@code $source} precedent exactly).
     * {@link #REFERENCE_STEP}, the path-step condition, is not one of them.
     */
    public enum Site {
        SERVICE("@service argMapping"),
        CONDITION("@condition argMapping"),
        REFERENCE_STEP("a @reference/@referenceFor path condition's argMapping"),
        ROUTINE("@routine argMapping"),
        RECORD("@record argMapping"),
        EXTERNAL_FIELD("@externalField argMapping"),
        ENUM("@enum argMapping"),
        OUTBOX("@outbox argMapping");

        private final String description;

        Site(String description) {
            this.description = description;
        }

        /** The site named in the non-admission message. */
        public String description() {
            return description;
        }

        /** True only at the admitted site; parse, diagnostics and completions read one predicate. */
        public boolean admitsSessionSigil() {
            return this == SERVICE || this == CONDITION || this == OUTBOX;
        }

        /**
         * True where the whole session handle may be bound: a Java parameter takes it, and a JSON
         * payload does not, so the outbox site admits the sigil by member only.
         */
        public boolean admitsSessionHandle() {
            return this == SERVICE || this == CONDITION;
        }

        /** True only at the routine site, the one whose call reads the row it is applied to. */
        public boolean admitsSourceSigil() {
            return this == ROUTINE;
        }

        /** True only at the outbox site, the one whose payload describes what a write produced. */
        public boolean admitsResultSigil() {
            return this == OUTBOX;
        }

        /**
         * True only at the outbox site, the one whose payload can describe a failure. Admission is per
         * site; whether the error fits a given message is a question of the message's outcome, which
         * the store judges.
         */
        public boolean admitsErrorSigil() {
            return this == OUTBOX;
        }

        /** True only at the outbox site, the one whose payload describes the field it was written on. */
        public boolean admitsScopeSigil() {
            return this == OUTBOX;
        }

        /**
         * True only at the condition site: a condition is folded into the statement graphitron builds
         * for a batch, the one directive with a batch whose keys it could mean.
         */
        public boolean admitsParentKeysSigil() {
            return this == CONDITION;
        }
    }

    /**
     * Outcome of {@link #scan}: the recognized sigil entries lifted out (Java parameter name to
     * parsed {@link Binding}, document order) plus the residual raw string for {@code parseEntries}, or
     * the canonical rejection.
     *
     * <p>{@code sigilPositions} carries each lifted entry's 0-based position in the argMapping as
     * the author wrote it. The lift removes entries from the middle of the list, so the residual's
     * own numbering is not the document's; a caller that records a position (fact capture does,
     * the position being part of an entry's key) reconstructs document order by taking these
     * positions for the sigils and the remaining ones, in order, for the residual.
     */
    public sealed interface ScanResult permits ScanResult.Ok, ScanResult.Rejected {
        record Ok(Map<String, Binding> sigilBindings, Map<String, Integer> sigilPositions,
                  String residual) implements ScanResult {
            public Ok {
                sigilBindings = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(sigilBindings));
                sigilPositions = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(sigilPositions));
            }
        }
        record Rejected(String message) implements ScanResult {}
    }

    /**
     * Scans a raw argMapping string for entries whose right-hand side is {@code $}-prefixed,
     * before tokenization. A recognized sigil at the admitted site is lifted into the binding
     * map; an unknown sigil rejects naming the allowed set; a known sigil at a non-admitted site
     * rejects naming the admitted one. Entries without a sigil pass through to the residual
     * verbatim (including anything malformed, which keeps its ordinary parse rejection).
     */
    public static ScanResult scan(String raw, Site site) {
        if (raw == null || raw.isBlank() || (raw.indexOf('$') < 0 && raw.indexOf('"') < 0)) {
            return new ScanResult.Ok(Map.of(), Map.of(), raw);
        }
        var sigils = new LinkedHashMap<String, Binding>();
        var positions = new LinkedHashMap<String, Integer>();
        var residual = new StringBuilder();
        int index = -1;
        for (String piece : pieces(raw)) {
            index++;
            int colon = piece.indexOf(':');
            String rhs = colon < 0 ? "" : piece.substring(colon + 1).strip();
            // A text is a value only @construct gives a meaning, and no site this parse serves is
            // that one: the store refuses it at every other, and so does this parse.
            if (colon >= 0 && rhs.startsWith(LITERAL_QUOTE)) {
                try {
                    literalValue(rhs);
                } catch (GraphQLSelectionParseException e) {
                    return new ScanResult.Rejected(e.getMessage());
                }
                return new ScanResult.Rejected(literalSiteUnsupportedMessage(rhs, site));
            }
            // A $tenant entry names the call's tenant and fills no parameter: the store reads it, and
            // judges where it may stand, so nothing here parses it.
            if (colon >= 0 && TENANT_TARGET.equals(piece.substring(0, colon).strip())) {
                continue;
            }
            if (colon >= 0 && rhs.startsWith("$")) {
                Binding binding;
                if (SESSION_LITERAL.equals(rhs)) {
                    if (!site.admitsSessionSigil()) {
                        return new ScanResult.Rejected(notAdmittedMessage(site));
                    }
                    if (!site.admitsSessionHandle()) {
                        return new ScanResult.Rejected(sessionHandleNotAdmittedMessage(site));
                    }
                    binding = new Binding.SessionHandle();
                } else if (rhs.startsWith(SESSION_MEMBER_PREFIX)) {
                    if (!site.admitsSessionSigil()) {
                        return new ScanResult.Rejected(notAdmittedMessage(site));
                    }
                    String member = sessionMember(rhs);
                    if (member == null) {
                        return new ScanResult.Rejected(deepSessionPathMessage(rhs));
                    }
                    binding = new Binding.SessionMember(member);
                } else if (sourceColumn(rhs) != null) {
                    if (!site.admitsSourceSigil()) {
                        return new ScanResult.Rejected(sourceNotAdmittedMessage(site));
                    }
                    binding = new Binding.SourceColumn(sourceColumn(rhs));
                } else if (RESULT_LITERAL.equals(rhs)) {
                    if (!site.admitsResultSigil()) {
                        return new ScanResult.Rejected(outboxSigilNotAdmittedMessage(rhs, site));
                    }
                    binding = new Binding.ResultRoot();
                } else if (rhs.startsWith(RESULT_PREFIX)) {
                    if (!site.admitsResultSigil()) {
                        return new ScanResult.Rejected(outboxSigilNotAdmittedMessage(rhs, site));
                    }
                    List<String> path = resultPath(rhs);
                    if (path == null) {
                        return new ScanResult.Rejected(malformedResultPathMessage(rhs));
                    }
                    binding = new Binding.ResultPath(path);
                } else if (ERROR_LITERAL.equals(rhs)) {
                    if (!site.admitsErrorSigil()) {
                        return new ScanResult.Rejected(outboxSigilNotAdmittedMessage(rhs, site));
                    }
                    binding = new Binding.ErrorRoot();
                } else if (rhs.startsWith(ERROR_PREFIX)) {
                    if (!site.admitsErrorSigil()) {
                        return new ScanResult.Rejected(outboxSigilNotAdmittedMessage(rhs, site));
                    }
                    List<String> path = errorPath(rhs);
                    if (path == null) {
                        return new ScanResult.Rejected(malformedErrorPathMessage(rhs));
                    }
                    binding = new Binding.ErrorPath(path);
                } else if (rhs.startsWith(SCOPE_PREFIX)) {
                    if (!site.admitsScopeSigil()) {
                        return new ScanResult.Rejected(outboxSigilNotAdmittedMessage(rhs, site));
                    }
                    String member = scopeMember(rhs);
                    if (member == null) {
                        return new ScanResult.Rejected(malformedScopeMemberMessage(rhs));
                    }
                    binding = new Binding.ScopeMember(member);
                } else if (PARENT_KEYS_LITERAL.equals(rhs)) {
                    if (!site.admitsParentKeysSigil()) {
                        return new ScanResult.Rejected(parentKeysNotAdmittedMessage(site));
                    }
                    binding = new Binding.ParentKeys();
                } else if (rhs.startsWith(CONTEXT_PREFIX)) {
                    if (contextKey(rhs) == null) {
                        return new ScanResult.Rejected(malformedContextKeyMessage(rhs));
                    }
                    return new ScanResult.Rejected(contextNotSupportedMessage(rhs, site));
                } else {
                    return new ScanResult.Rejected(unknownSigilMessage(rhs));
                }
                String javaName = piece.substring(0, colon).strip();
                if (javaName.isEmpty()) {
                    return new ScanResult.Rejected(
                        "argMapping entry ': " + rhs + "' names no Java parameter to bind");
                }
                if (sigils.containsKey(javaName)) {
                    return new ScanResult.Rejected(
                        "argMapping has duplicate entries for Java parameter '" + javaName
                            + "' — each Java parameter may appear at most once");
                }
                sigils.put(javaName, binding);
                positions.put(javaName, index);
                continue;
            }
            if (!residual.isEmpty()) {
                residual.append(',');
            }
            residual.append(piece);
        }
        return new ScanResult.Ok(sigils, positions, residual.toString());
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

    private static List<String> pieces(String raw) {
        return spans(raw).stream().map(span -> raw.substring(span.start(), span.end())).toList();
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

    /** Canonical message for a text at a site that gives it no meaning, every site but {@code @construct}. */
    public static String literalSiteUnsupportedMessage(String raw, Site site) {
        return "The text " + raw + " is not supported in " + site.description() + "; a text fills only a"
            + " slot of a @construct on a field of an @error type.";
    }

    /**
     * The left-side sigil naming the value whose tenant a call runs on. It fills no parameter: the
     * pair's right side is a path like any other, and what it lands on routes the call.
     */
    public static final String TENANT_TARGET = "$tenant";

    /**
     * Every entry of {@code raw} in the order it was written, judging nothing about the site.
     *
     * <p>The reading an argMapping has wherever it is written, which {@link #scan} is not: that
     * fuses this with which site admits a sigil, a rule about the application rather than about the
     * string. A {@code $}-prefixed right-hand side is lifted verbatim before the rest is tokenized,
     * for the reason {@link #scan} gives, and is an entry like any other. Empty or blank is no
     * entries, which is identity for every parameter.
     *
     * @throws no.sikt.graphitron.model.selection.GraphQLSelectionParseException where the residual
     *         does not parse, or an entry writes nothing before its colon
     */
    public static List<Entry> entries(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        var lifted = new LinkedHashMap<Integer, Entry>();
        var residual = new StringBuilder();
        List<String> pieces = pieces(raw);
        for (int index = 0; index < pieces.size(); index++) {
            String piece = pieces.get(index);
            int colon = piece.indexOf(':');
            String rhs = colon < 0 ? "" : piece.substring(colon + 1).strip();
            // A sigil on either side is not a GraphQL name, and a text is no name at all, so the entry
            // is lifted as written; a text that is not one well-formed literal does not parse.
            String lhs = colon < 0 ? "" : piece.substring(0, colon).strip();
            // Nothing before the colon names nothing to bind, whatever the right side is; a path
            // there already fails the residual's parse, a lifted sigil or text fails here.
            if (colon >= 0 && lhs.isEmpty()) {
                throw new GraphQLSelectionParseException(
                    "the entry '" + piece.strip() + "' names nothing before its colon");
            }
            if (colon >= 0 && rhs.startsWith(LITERAL_QUOTE)) {
                literalValue(rhs);
            }
            if (colon >= 0 && (rhs.startsWith("$") || lhs.startsWith("$") || rhs.startsWith(LITERAL_QUOTE))) {
                lifted.put(index, new Entry(lhs, rhs));
                continue;
            }
            if (!residual.isEmpty()) {
                residual.append(',');
            }
            residual.append(piece);
        }
        var parsed = GraphQLSelectionParser.parseEntries(residual.toString()).iterator();
        var entries = new ArrayList<Entry>();
        for (int index = 0; index < pieces.size(); index++) {
            if (lifted.containsKey(index)) {
                entries.add(lifted.get(index));
            } else if (parsed.hasNext()) {
                ParsedEntry entry = parsed.next();
                entries.add(new Entry(entry.key(), String.join(".", entry.segments())));
            }
        }
        return entries;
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

    /** Canonical message for {@code $context.<key>} at a site whose generated code does not read it yet. */
    public static String contextNotSupportedMessage(String raw, Site site) {
        return "'" + raw + "' is not supported in " + site.description() + " yet; name the key in"
            + " contextArguments where the directive takes them, which binds the parameter of the"
            + " same name.";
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

    /**
     * Canonical message for {@code $result}, {@code $error} or {@code $scope.<member>} at a site that
     * does not admit it.
     */
    public static String outboxSigilNotAdmittedMessage(String raw, Site site) {
        return "'" + raw + "' is not admitted in " + site.description()
            + "; " + RESULT_LITERAL + ", " + ERROR_LITERAL + " and " + SCOPE_PREFIX + "<member> are"
            + " only valid in @outbox argMapping, where they bind a payload key to what the write"
            + " produced, to the error the field failed with, or to the field's scope.";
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

    /** Canonical message for {@code $source.<column>} at an argMapping site that does not admit it. */
    public static String sourceNotAdmittedMessage(Site site) {
        return "'" + SOURCE_PREFIX + "<column>' is not admitted in " + site.description()
            + "; it is only valid in @routine argMapping, where it binds the parameter to a column of"
            + " the row the routine is applied to.";
    }

    /** Canonical message for {@code $parentKeys} at an argMapping site that does not admit it. */
    public static String parentKeysNotAdmittedMessage(Site site) {
        return "'" + PARENT_KEYS_LITERAL + "' is not admitted in " + site.description()
            + "; it is only valid in @condition argMapping, where it binds the parameter to the primary"
            + " keys of the parents in the batch the field's statement is built for.";
    }

    /** Canonical message for {@code $session} at an argMapping site that does not admit it. */
    public static String notAdmittedMessage(Site site) {
        return "'" + SESSION_LITERAL + "' is not admitted in " + site.description()
            + "; it is only valid in @service, @condition and @outbox argMapping: the first two bind the"
            + " Java parameter to the session handle the <sessionState> mount returned, or to one member"
            + " of it as " + SESSION_MEMBER_PREFIX + "<member>, and @outbox binds a payload key to one"
            + " member.";
    }

    /** Canonical message for the whole {@code $session} handle at a site that admits only a member. */
    public static String sessionHandleNotAdmittedMessage(Site site) {
        return "'" + SESSION_LITERAL + "' is not admitted in " + site.description()
            + " as a whole: a payload is JSON, which a session handle is not. Name one member of it as "
            + SESSION_MEMBER_PREFIX + "<member>.";
    }
}
