package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.sink.AnchorStage;
import no.sikt.graphitron.model.sink.Progress;
import no.sikt.graphitron.model.derive.EntryDefectMembers;
import no.sikt.graphitron.model.derive.EntryDefects;
import no.sikt.graphitron.model.derive.MintedKeys;
import no.sikt.graphitron.model.derive.VoucherFields;
import no.sikt.graphitron.model.derive.Vouchers;
import no.sikt.graphitron.model.derive.NodeTables;
import no.sikt.graphitron.model.derive.PublishedTypes;
import no.sikt.graphitron.model.derive.Nodes;
import no.sikt.graphitron.model.derive.TableTypes;
import no.sikt.graphitron.model.run.GraphIdentity;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Stream;

/**
 * Decodes the directive applications the SDL transcription wrote, onto the rows it wrote them as.
 *
 * <p>graphitron's vocabulary is carried by directives, so every fact this writes is a reading of
 * one application: what {@code @table} names, which field a {@code @reference} steps through, what
 * an {@code @error} handler catches. Each row keys into the applied-directive row it decodes, so
 * the decode says nothing the transcription does not already hold a position for, and a decode
 * without its application is not expressible.
 *
 * <p>Runs after {@link GraphQLAstCapture} rather than beside it. The keys it writes into are that
 * gatherer's, so it needs the whole transcription present and swept before it starts, and the
 * anchors it resolves against are settled at the end of that run. What survives there is what this
 * decodes.
 *
 * <p>And after the catalog and the classpath have been read, which the decode does not need and
 * the anchor does: what an application names is a table or a method, and an anchor run before
 * either was read could only copy the name.
 *
 * <h2>The decode is one writer per site</h2>
 *
 * <p>A directive application is decoded where it sits, and the rows it decodes live in a different
 * relation at each site: a type's applications, a field's, an input value's, an enum value's, the
 * schema's. {@link GraphitronAstEntries} is the one call behind those writers.
 *
 * <p>Anchoring is this gatherer's final step, for the reason it is every gatherer's: what a
 * coordinate resolves to cannot be settled by any one document, only by all of them.
 */
public final class GraphitronAstCapture {

    private GraphitronAstCapture() {}

    /**
     * Makes {@code graph}'s {@code graphitron_ast_} rows and graphitron's own anchors be what the
     * documents now say.
     *
     * <p>The instant is the caller's, and the anchors are written under it; the decode carries none,
     * a row being written only where what the documents say of it changed.
     */
    public static void capture(DSLContext dsl, GraphIdentity graph,
                               List<GraphQLSourceCapture.SourceDocument> documents,
                               LocalDateTime readAt) {
        Progress.started(dsl, graph.name(), GATHERER);
        dsl.transaction(tx -> gather(tx.dsl(), graph, documents, readAt));
        Progress.completed(dsl, graph.name(), GATHERER);
    }

    /** This gatherer's row in {@code store_graph_progress} and {@code meta_gatherer}. */
    static final String GATHERER = "graphitron";

    private static void gather(DSLContext dsl, GraphIdentity graph,
                               List<GraphQLSourceCapture.SourceDocument> documents,
                               LocalDateTime readAt) {
        captureEntries(dsl, graph, documents);
        anchor(dsl, graph, readAt);
    }

    /**
     * The decode alone, of every document the reading opened, staged and then made the store's at
     * once.
     *
     * <p>Exhaustive over what the reading found, because every arm is a thing to do rather than
     * three and a skip. A document that states a registry has its rows staged from it. A document
     * that states nothing, having failed to parse or left the corpus, is opened with nothing staged,
     * which is how its rows are said to be gone: the prune takes every row of the opened documents
     * nothing staged. A document that states what the scope already holds is not opened, so its rows
     * are outside the slice and stand.
     *
     * <p>Separate from {@link #anchor} for the incumbent walk, whose pass runs the two with its own
     * work between them.
     */
    public static void captureEntries(DSLContext dsl, GraphIdentity graph,
                                      List<GraphQLSourceCapture.SourceDocument> documents) {
        var stage = new GraphitronEntryStage();
        var opened = new HashSet<String>();
        for (var document : documents) {
            switch (document) {
                case GraphQLSourceCapture.SourceDocument.Changed changed -> {
                    GraphitronAstEntries.write(stage, graph.name(), changed.registry());
                    opened.add(changed.sourceName());
                }
                case GraphQLSourceCapture.SourceDocument.Specification specification -> {
                    GraphitronAstEntries.write(stage, graph.name(), specification.registry());
                    opened.add(specification.sourceName());
                }
                case GraphQLSourceCapture.SourceDocument.Unchanged _,
                     GraphQLSourceCapture.SourceDocument.UnchangedSpecification _ -> { }
                case GraphQLSourceCapture.SourceDocument.Dropped _ -> opened.add(document.sourceName());
            }
        }
        stage.write(dsl, graph.name(), opened);
    }

    /**
     * graphitron's own anchors, resolved out of the entries this reading has just written.
     *
     * <p>After the SDL anchors, which settle which of several declarations the corpus honours;
     * these resolve against what that settled rather than asking the corpus again. They key into
     * {@code graphql_type_element} and {@code graphql_type_declaration}, so they run after whichever
     * producer of those the pass has.
     *
     * <p>The emitted population is the last step and not a pass of its own. What a macro mints is
     * derived from the application that coins it, and an application is a thing written at a
     * position in a document, so the reading that decodes the document is the reading that knows
     * it. Expanding somewhere later meant reading a coordinate the corpus had already resolved,
     * which is a grain with no application in it and nothing to tell two applications apart by.
     */
    public static void anchor(DSLContext dsl, GraphIdentity graph, LocalDateTime readAt) {
        AnchorStage.runAll(dsl, graph.name(), readAt, STAGES);
    }

    /**
     * The anchor phase's stages, in the order they run, which is {@code meta_stage}'s order for this
     * gatherer: the anchors, then what they mint, then {@link GraphitronAssemblyCapture#STAGES}, the
     * stages that resolve against everything above and the catalog and classpath.
     */
    public static final List<AnchorStage> STAGES = Stream.concat(Stream.of(
        // The anchors, the session handle the classpath resolves and the @routine heading each root
        // field's chain, then the defects the documents and the gatherers ahead of this one decide
        // alone.
        new AnchorStage("anchor", GraphitronAnchor.class, (dsl, graph, readAt) -> {
            GraphitronAnchor.write(dsl, graph);
            GraphitronSessionHandles.write(dsl, graph);
            GraphitronRootRoutineHeads.write(dsl, graph);
            EntryDefects.derive(dsl, graph, EntryDefects.ANCHOR, EntryDefects.ROOT_FIELDS, EntryDefects.MUTATIONS, EntryDefects.DISCRIMINATORS,
                EntryDefects.SCALARS, EntryDefects.ERROR_TYPES);
        }),
        // The voucher field each voucher marker mints, from the transcription alone, ahead of the
        // expansion that unions it into the minted field set.
        new AnchorStage("voucher-fields", VoucherFields.class,
            (dsl, graph, readAt) -> VoucherFields.derive(dsl, graph)),
        // The schema the generator works with, macros expanded: it reads only the transcription and
        // the macros' own views, and every type-grained relation below keys into its types.
        new AnchorStage("macro-expansion", MacroExpansion.class, MacroExpansion::derive),
        // What each written code reference names on the classpath, which this anchor can ask now it
        // runs after the classpath has been read.
        new AnchorStage("code-references", GraphitronCodeReferences.class,
            GraphitronCodeReferences::write),
        // Where each written argMapping sits, which its readers join into views of their own.
        new AnchorStage("argmapping-sites", GraphitronArgMappingSites.class,
            GraphitronArgMappingSites::write),
        // And each pair of each, named by its mapping and the target it binds; then the entries a
        // sigil refuses, one the site does not read or one naming what the graph does not offer, and
        // the strings' defects raised from them.
        new AnchorStage("argmapping-pairs", GraphitronArgMappingPairs.class, (dsl, graph, readAt) -> {
            GraphitronArgMappingPairs.write(dsl, graph, readAt);
            EntryDefects.derive(dsl, graph, EntryDefects.ARGMAPPING_PAIR_PARTS, EntryDefects.ARGMAPPING_PAIRS);
        }),
        // The context key filling each parameter of each call, which finds a pair's call through
        // the sites just written; then a pair giving a parameter a key twice, and the defects of a
        // parameter given one twice, a string's raised from its pairs.
        new AnchorStage("call-context-keys", GraphitronCallContextKeys.class, (dsl, graph, readAt) -> {
            GraphitronCallContextKeys.write(dsl, graph, readAt);
            EntryDefects.derive(dsl, graph, EntryDefects.CALL_CONTEXT_KEY_PARTS, EntryDefects.CALL_CONTEXT_KEYS);
        }),
        // Which types are bound to a table and which of those are nodes. Both read the anchors just
        // written and corpora captured before this one, and the mint below reads the second. Each
        // then raises the defects its rows judge, the bindings' from the members they name, which
        // are written first.
        new AnchorStage("table-types", TableTypes.class, (dsl, graph, readAt) -> {
            TableTypes.derive(dsl, graph);
            EntryDefectMembers.derive(dsl, graph, EntryDefectMembers.GRAPHITRON,
                EntryDefects.TABLE_TYPES.stage());
            EntryDefects.derive(dsl, graph, EntryDefects.TABLE_TYPE_PARTS, EntryDefects.TABLE_TYPES,
                EntryDefects.PIVOT_PROJECTIONS);
        }),
        new AnchorStage("nodes", Nodes.class, (dsl, graph, readAt) -> {
            Nodes.derive(dsl, graph);
            NodeTables.write(dsl, graph);
            EntryDefects.derive(dsl, graph, EntryDefects.NODES);
        }),
        // The directives the documents define and the applications of them across the expanded
        // schema, graphitron's @nodeType on the nodes just written among them, so every stage
        // below reads them resolved.
        new AnchorStage("directive-applications", DirectiveApplications.class, DirectiveApplications::authored),
        // Whether the graph opts in to federation, which the key mint below reads.
        new AnchorStage("federation-link", FederationLinks.class,
            (dsl, graph, readAt) -> FederationLinks.link(dsl, graph)),
        // The keys federation's rules mint, from the nodes and the link just written, ahead of the
        // emitted population whose minted applications render them.
        new AnchorStage("minted-keys", MintedKeys.class, MintedKeys::derive),
        // Each vouched-for field and the guard, read over the expanded schema, with the markers'
        // refusals; after the minted keys, whose fields a representation carries.
        new AnchorStage("vouchers", Vouchers.class, Vouchers::derive),
        // What the link imports, which is what the author wrote plus what graphitron applies
        // itself, read from the minted sources above.
        new AnchorStage("federation-imports", FederationLinks.class,
            (dsl, graph, readAt) -> FederationLinks.imports(dsl, graph)),
        // And the vocabulary the composed schema has, which those imports name.
        new AnchorStage("federation-vocabulary", FederationVocabulary.class,
            FederationVocabulary::derive),
        // Then the applications of what the link brings in, authored, configured and minted, under
        // the names the vocabulary gives them.
        new AnchorStage("federation-applications", DirectiveApplications.class,
            DirectiveApplications::federation),
        // Which types the emitted schema publishes, over the population the vocabulary just completed:
        // every type but the bundled vocabulary's support types, which publish where a published type
        // references one.
        new AnchorStage("published-types", PublishedTypes.class,
            (dsl, graph, readAt) -> PublishedTypes.derive(dsl, graph))),
        GraphitronAssemblyCapture.STAGES.stream()).toList();
}
