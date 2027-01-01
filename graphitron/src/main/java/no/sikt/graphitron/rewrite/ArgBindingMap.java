package no.sikt.graphitron.rewrite;

import graphql.schema.GraphQLInputObjectField;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLInputType;
import graphql.schema.GraphQLList;
import graphql.schema.GraphQLNonNull;
import graphql.schema.GraphQLType;
import no.sikt.graphitron.model.selection.GraphQLSelectionParseException;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import no.sikt.graphitron.model.grammar.ArgMappingSigil;

/**
 * Pre-resolved binding map used by {@link ServiceCatalog#reflectTableMethod} to bind reflected method parameters to their
 * GraphQL counterparts.
 *
 * <p>Keys are Java parameter names; values are {@link PathExpr} expressions that resolve to a
 * GraphQL slot, optionally a path into a nested input field. Identity entries
 * ({@code key.equals(value.headName()) && value.isHead()}) cover the no-override case; override
 * entries name a Java parameter that differs from the GraphQL argument's own name, optionally
 * walking into a nested input field via dot-segments.
 *
 * <p>The post-reflection typo guard inside {@link ServiceCatalog} only fires for explicit
 * override entries (where the Java target differs from the head-segment name); identity entries
 * fall through to the per-parameter mismatch error.
 *
 * <p>{@code authoredTargets} names the Java parameters an {@code argMapping} entry actually claims,
 * which {@code byJavaName} alone cannot answer: identity entries fill it for every unclaimed slot,
 * so a parameter appearing there says nothing about whether the author wrote a pair for it. The
 * distinction decides which carrier a {@code @nodeId} slot is, and the fact store draws the same
 * line on the same side, its named-parameter arm requiring that no {@code argMapping} pair name the
 * parameter.
 */
record ArgBindingMap(Map<String, PathExpr> byJavaName, java.util.Set<String> authoredTargets) {

    /**
     * Result of the {@link #of} factory: the one seam every directive's {@code argMapping}
     * resolution passes through.
     *
     * <p>{@link UnknownArgRef} fires when the head segment of an override doesn't name a slot at
     * the directive's scope. {@link PathRejected} fires when a tail segment fails structural
     * validation against the GraphQL schema. They stay distinct records rather than collapsing
     * into one string because a site may qualify one arm and not the other:
     * {@code BuildContext.resolveConditionRef} resolves against an empty slot map, so its
     * "available arguments are []" rendering only makes sense with the extra
     * "no GraphQL arguments are in scope at a path-step {@code @condition}" clause it adds to
     * the {@link UnknownArgRef} arm alone.
     *
     * <p>{@link Failure} is the shared read for the majority of sites, which lift both arms into
     * the same failure channel with the same site prefix. Matching it instead of the two arms
     * keeps the wording in one place per site; a site that needs the distinction still matches
     * the records.
     */
    sealed interface Result {
        record Ok(ArgBindingMap map) implements Result {}

        /**
         * The two failure arms of {@link #of}, sharing the message accessor so a site that treats
         * them identically writes one arm. Site context (which directive the override sits on) is
         * added by the caller.
         */
        sealed interface Failure extends Result {
            String message();
        }

        record UnknownArgRef(String message) implements Failure {}
        record PathRejected(String message) implements Failure {}
    }

    /**
     * Result of {@link #parseArgMapping}.
     *
     * <p>{@code overrides} keys are Java parameter names; values are dot-segment chains.
     * Single-name overrides arrive as one-element segment lists; dot-path expressions into
     * nested input fields arrive as multi-element lists with the head segment first.
     *
     * <p>{@code sigilBindings} are the sigil entries, Java parameter name to the parsed
     * {@link ArgMappingSigil.Binding};
     * empty where the mapping writes none.
     */
    sealed interface ParsedArgMapping {
        record Ok(Map<String, List<String>> overrides, Map<String, ArgMappingSigil.Binding> sigilBindings)
                implements ParsedArgMapping {
            Ok(Map<String, List<String>> overrides) {
                this(overrides, Map.of());
            }
        }
        record ParseError(String message) implements ParsedArgMapping {}
    }

    private static final ArgBindingMap EMPTY = new ArgBindingMap(Map.of(), java.util.Set.of());

    /** No bindings; used by path-step {@code @condition} resolution where the method takes no args. */
    static ArgBindingMap empty() {
        return EMPTY;
    }

    /**
     * Builds a binding map from {@code slotTypes} (the GraphQL slots in scope at the directive
     * site, mapped to their input types) and {@code overrides} (parsed segment chains, keyed by
     * Java target): {@link Result.Ok} carries the resolved {@link PathExpr} chain for every
     * override plus identity {@link PathExpr.Head} entries for every unclaimed slot; the failure
     * arms are described on {@link Result}. Site context (which directive the override sits on)
     * is added by the caller.
     *
     * <p>For each {@code Step} in a resolved {@link PathExpr}, {@code liftsList} is set to
     * {@code true} when the GraphQL field's type at that depth is list-shaped (after stripping
     * non-null wrappers). Walks through nested non-null/list wrappers transparently so that
     * walking from a {@code [B]!} field's element-type B into B's child fields succeeds.
     *
     * <p>{@code overrides} is trusted to have unique keys (the parser enforces it).
     *
     * <h4>Segments below an input object</h4>
     *
     * <p>A path may descend past something that is not an input object, which is how a key column of
     * a {@code @nodeId}'s node type gets named. The remaining segments are carried as ordinary
     * {@link PathExpr.Step}s and that is the whole of this method's contribution: they are
     * <em>carried, never interpreted</em>.
     *
     * <p>No judgment about them lives here, and the reason is not convenience. Whether the thing
     * being opened carries a {@code @nodeId}, whether it names a type, whether the trailing segment
     * is one of that type's key columns, whether there is exactly one of them, and whether the
     * column's Java type fits the parameter are all resolutions over captured facts, answered by
     * {@code graphitron_argmapping_match} and the relations that reduce it. This method cannot
     * consult any of them: the schema is built before capture runs, so the store is empty while this
     * executes. A rule spelled here would therefore be a second, earlier, unfalsifiable copy of an
     * answer the store already gives, and the copy would win by rejecting first.
     *
     * <p>What keeps a carried segment safe is the pipeline order. Capture and validation both run
     * before planning and rendering, so a path the store cannot resolve fails the build before any
     * emitter sees it. The safety of carrying is exactly the completeness of those detections, which
     * is where a reader should go to audit it.
     */
    static Result of(Map<String, GraphQLInputType> slotTypes, Map<String, List<String>> overrides) {
        var resolvedOverrides = new LinkedHashMap<String, PathExpr>();
        var claimedSlots = new LinkedHashSet<String>();
        for (var entry : overrides.entrySet()) {
            String javaTarget = entry.getKey();
            List<String> segments = entry.getValue();
            if (segments.isEmpty()) {
                continue; // parser guarantees non-empty; defensive only
            }
            String head = segments.get(0);
            if (!slotTypes.containsKey(head)) {
                return new Result.UnknownArgRef(
                    "argMapping entry '" + javaTarget + ": " + String.join(".", segments)
                    + "' references GraphQL argument '" + head
                    + "', but available arguments are " + formatNameSet(slotTypes.keySet()));
            }
            claimedSlots.add(head);
            PathExpr expr = PathExpr.head(head);
            GraphQLInputType currentFieldType = slotTypes.get(head);
            for (int i = 1; i < segments.size(); i++) {
                String segName = segments.get(i);
                String dottedPath = String.join(".", segments);
                GraphQLType walkType = unwrapForTraversal(currentFieldType);
                if (!(walkType instanceof GraphQLInputObjectType inputObj)) {
                    // Below an input object there is no SDL surface left to resolve against, so the
                    // rest of the path is carried verbatim and judged by the store. Every remaining
                    // segment, not one: the store decides whether the whole written path names a
                    // candidate at its coordinate, and truncating here would hand it a shorter path
                    // than the author wrote.
                    for (int j = i; j < segments.size(); j++) {
                        expr = PathExpr.step(expr, segments.get(j), false);
                    }
                    break;
                }
                GraphQLInputObjectField nextField = inputObj.getField(segName);
                if (nextField == null) {
                    var candidates = inputObj.getFields().stream()
                        .map(GraphQLInputObjectField::getName)
                        .toList();
                    return new Result.PathRejected(
                        "argMapping entry '" + javaTarget + ": " + dottedPath
                        + "': segment '" + segName + "' does not exist on input type '"
                        + inputObj.getName() + "'"
                        + BuildContext.candidateHint(segName, candidates));
                }
                GraphQLInputType fieldType = nextField.getType();
                boolean liftsList = isListShaped(fieldType);
                expr = PathExpr.step(expr, segName, liftsList);
                currentFieldType = fieldType;
            }
            resolvedOverrides.put(javaTarget, expr);
        }
        // Identity for every GraphQL arg whose slot is not claimed by an override; then overrides
        // on top. Skipping claimed slots removes the would-be identity entry whose key would
        // otherwise be a stale Java target (e.g. argMapping "inputs: input" against slot "input"
        // means the Java param is "inputs", not "input"). Two overrides binding to the same slot
        // is legal: argMapping "a: x, b: x" against slot {x} yields {a: x, b: x}.
        var byJavaName = new LinkedHashMap<String, PathExpr>();
        for (String slot : slotTypes.keySet()) {
            if (!claimedSlots.contains(slot)) {
                byJavaName.put(slot, PathExpr.head(slot));
            }
        }
        byJavaName.putAll(resolvedOverrides);
        return new Result.Ok(new ArgBindingMap(Collections.unmodifiableMap(byJavaName),
            java.util.Set.copyOf(overrides.keySet())));
    }

    /**
     * Strips non-null and list wrappers in any order to expose the innermost named type for path
     * traversal. {@code [B]!} → {@code B}, {@code [[B]!]!} → {@code B}, etc.
     */
    private static GraphQLType unwrapForTraversal(GraphQLType t) {
        var current = t;
        while (current instanceof GraphQLNonNull nn) {
            current = nn.getWrappedType();
        }
        while (current instanceof GraphQLList list) {
            current = list.getWrappedType();
            while (current instanceof GraphQLNonNull nn) {
                current = nn.getWrappedType();
            }
        }
        return current;
    }

    /**
     * True when {@code t} (after stripping non-null wrappers) is a list: a step's
     * {@code liftsList} flag.
     */
    private static boolean isListShaped(GraphQLInputType t) {
        GraphQLType current = t;
        while (current instanceof GraphQLNonNull nn) {
            current = nn.getWrappedType();
        }
        return current instanceof GraphQLList;
    }

    /**
     * Parses a whole {@code argMapping} off {@link ArgMappingSigil#entries}, the reading the store has of
     * the same string, so the two cannot disagree on what its entries are. An entry binding a path is an
     * override, its segments in order; one binding a sigil lands in
     * {@link ParsedArgMapping.Ok#sigilBindings}, whether or not the directive gives it a meaning, which the
     * store judges. A {@code $tenant} entry names the call's tenant and fills no parameter, and what a
     * {@code $context} pair fills the store states, so both are passed over. Empty, null or blank input is an
     * {@link ParsedArgMapping.Ok} with empty maps, identity for every parameter.
     *
     * <p>Returns {@link ParsedArgMapping.ParseError} where the string does not parse, an entry binds a text,
     * or two entries name one Java parameter.
     */
    static ParsedArgMapping parseArgMapping(String raw) {
        var overrides = new LinkedHashMap<String, List<String>>();
        var sigils = new LinkedHashMap<String, ArgMappingSigil.Binding>();
        try {
            for (var entry : ArgMappingSigil.entries(raw)) {
                String parameter = entry.parameter();
                String boundTo = entry.boundTo();
                if (entry.tenant() || ArgMappingSigil.contextKey(boundTo) != null) {
                    continue;
                }
                if (entry.literal() != null) {
                    return new ParsedArgMapping.ParseError(ArgMappingSigil.textMessage(boundTo));
                }
                if (overrides.containsKey(parameter) || sigils.containsKey(parameter)) {
                    return new ParsedArgMapping.ParseError(
                        "argMapping has duplicate entries for Java parameter '" + parameter
                        + "' — each Java parameter may appear at most once");
                }
                if (boundTo.startsWith("$")) {
                    sigils.put(parameter, ArgMappingSigil.binding(boundTo));
                } else {
                    overrides.put(parameter, List.of(boundTo.split("\\.")));
                }
            }
        } catch (GraphQLSelectionParseException e) {
            return new ParsedArgMapping.ParseError(
                "argMapping syntax error — " + e.getMessage()
                + " (expected comma-separated 'javaParam: graphqlArg' or 'javaParam: input.field' pairs)");
        }
        return new ParsedArgMapping.Ok(Collections.unmodifiableMap(overrides), Collections.unmodifiableMap(sigils));
    }

    /**
     * Renders a name set the way every {@code argMapping} diagnostic renders one, so the routine
     * resolver's own "available arguments are …" clause reads identically to {@link #of}'s.
     */
    static String formatNameSet(Set<String> names) {
        if (names.isEmpty()) return "[]";
        return names.stream().sorted().collect(java.util.stream.Collectors.joining("', '", "['", "']"));
    }
}
