package no.sikt.graphitron.model.capture.document;

import graphql.language.Directive;
import graphql.language.StringValue;
import no.sikt.graphitron.model.grammar.ArgMappingSigil;
import no.sikt.graphitron.model.selection.GraphQLSelectionParseException;
import org.jooq.Rows;

import java.util.ArrayList;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ARGMAPPING_LITERAL_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ARGMAPPING_PAIR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ARGMAPPING_UNPARSED_ENTRY;
import static org.jooq.impl.DSL.val;

/**
 * The writer of {@code graphitron_ast_argmapping_pair_entry}: every entry of every argMapping a
 * document writes, at the string it was written as; of {@code graphitron_ast_argmapping_literal_entry},
 * the text of every entry whose right-hand side is one; and of
 * {@code graphitron_ast_argmapping_unparsed_entry}, every such string that does not parse.
 *
 * <p>Which strings are mappings is the vocabulary's answer, by name: an argument or an input field
 * it calls {@code argMapping}, found by {@link VocabularyWalk} at whatever depth. That reaches the
 * one {@code @routine} declares and the one every {@code ExternalCodeReference} carries, so
 * {@code @routine}, {@code @service}, {@code @externalField} and {@code @condition} are read the same
 * way because they are read by the same code.
 *
 * <p>The string is parsed by {@link ArgMappingSigil#entries}, which judges nothing about the site.
 * Whether a site admits a sigil, or an argMapping at all, is a rule about the application and is
 * not applied here: what was written is what the rows say. A string that does not parse writes no
 * entries, and one row saying what the parse said; the transcription keeps it verbatim.
 */
final class GraphitronArgMappingEntries {

    private GraphitronArgMappingEntries() {}

    /** The vocabulary's name for a mapping, wherever it declares one. */
    private static final String MAPPING_NAME = "argMapping";

    /** One entry of one mapping, at the string it was written in. */
    private record Pair(StringValue mapping, int position, ArgMappingSigil.Entry entry,
                        VocabularyWalk.Trail trail) {}

    /** One mapping that does not parse, and what the parse said. */
    private record Unparsed(StringValue mapping, String message) {}

    /**
     * Stages {@code graph}'s rows for the mappings {@code applications} write.
     */
    static void write(GraphitronEntryStage stage, String graph,
                      List<GraphQLAstEntries.Nested<Directive>> applications) {
        var pairs = new ArrayList<Pair>();
        var unparsed = new ArrayList<Unparsed>();
        for (var nested : applications) {
            VocabularyWalk.walk(nested.node(), (trail, value, declared) -> {
                if (!trail.name().equals(MAPPING_NAME) || !(value instanceof StringValue mapping)) {
                    return;
                }
                List<ArgMappingSigil.Entry> entries;
                try {
                    entries = ArgMappingSigil.entries(mapping.getValue());
                } catch (GraphQLSelectionParseException e) {
                    unparsed.add(new Unparsed(mapping, e.getMessage()));
                    return;
                }
                for (int position = 0; position < entries.size(); position++) {
                    pairs.add(new Pair(mapping, position, entries.get(position), trail));
                }
            });
        }

        var t = GRAPHITRON_AST_ARGMAPPING_PAIR_ENTRY;
        var rows = pairs.stream().collect(Rows.toRowList(
            pair -> val(graph, t.GRAPH_NAME),
            pair -> GraphQLAstEntries.sourceName(pair.mapping()),
            pair -> GraphQLAstEntries.sourceLine(pair.mapping()),
            pair -> GraphQLAstEntries.sourceColumn(pair.mapping()),
            pair -> val(pair.position(), t.POSITION),
            pair -> val(pair.entry().tenant() ? "TENANT" : "NAME", t.TARGET_KIND),
            pair -> val(pair.entry().tenant() ? "tenant" : pair.entry().parameter(), t.TARGET_NAME),
            pair -> val(pair.entry().boundTo(), t.BOUND_TO),
            pair -> val(pair.trail().argument(), t.ARGUMENT_NAME),
            pair -> val(pair.trail().argumentIndex(), t.ARGUMENT_INDEX),
            pair -> val(pair.trail().pathIndex(), t.PATH_INDEX)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.POSITION,
            t.TARGET_KIND, t.TARGET_NAME, t.BOUND_TO, t.ARGUMENT_NAME, t.ARGUMENT_INDEX, t.PATH_INDEX), rows);
        var l = GRAPHITRON_AST_ARGMAPPING_LITERAL_ENTRY;
        var literalRows = pairs.stream().filter(pair -> pair.entry().literal() != null).collect(Rows.toRowList(
            pair -> val(graph, l.GRAPH_NAME),
            pair -> GraphQLAstEntries.sourceName(pair.mapping()),
            pair -> GraphQLAstEntries.sourceLine(pair.mapping()),
            pair -> GraphQLAstEntries.sourceColumn(pair.mapping()),
            pair -> val(pair.position(), l.POSITION),
            pair -> val(pair.entry().literal(), l.TEXT)));
        stage.add(l, List.of(l.GRAPH_NAME, l.SOURCE_NAME, l.SOURCE_LINE, l.SOURCE_COLUMN, l.POSITION, l.TEXT),
            literalRows);
        var u = GRAPHITRON_AST_ARGMAPPING_UNPARSED_ENTRY;
        var unparsedRows = unparsed.stream().collect(Rows.toRowList(
            entry -> val(graph, u.GRAPH_NAME),
            entry -> GraphQLAstEntries.sourceName(entry.mapping()),
            entry -> GraphQLAstEntries.sourceLine(entry.mapping()),
            entry -> GraphQLAstEntries.sourceColumn(entry.mapping()),
            entry -> val(entry.message(), u.MESSAGE)));
        stage.add(u, List.of(u.GRAPH_NAME, u.SOURCE_NAME, u.SOURCE_LINE, u.SOURCE_COLUMN, u.MESSAGE),
            unparsedRows);
    }
}
