package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.lint.LintFindingStage;
import no.sikt.graphitron.model.rules.RuleText;
import no.sikt.graphitron.model.sink.AnchorStage;
import no.sikt.graphitron.model.derive.CallParameterTables;
import no.sikt.graphitron.model.derive.ConfigurationDefects;
import no.sikt.graphitron.model.derive.TenantColumns;
import no.sikt.graphitron.model.derive.OccurrenceTenants;
import no.sikt.graphitron.model.derive.OccurrenceReadAdmissions;
import no.sikt.graphitron.model.derive.OccurrenceRoutes;
import no.sikt.graphitron.model.derive.ArgMappingCandidates;
import no.sikt.graphitron.model.derive.BindingClaims;
import no.sikt.graphitron.model.derive.ArgMappingLandings;
import no.sikt.graphitron.model.derive.EntryDefectTables;
import no.sikt.graphitron.model.derive.Occurrences;
import no.sikt.graphitron.model.derive.EntityKeyAlternatives;
import no.sikt.graphitron.model.derive.EntryDefects;
import no.sikt.graphitron.model.derive.Fetchers;
import no.sikt.graphitron.model.derive.FieldValueSources;
import no.sikt.graphitron.model.derive.NodeKeyColumns;
import no.sikt.graphitron.model.derive.NodeLegacyKeyShapes;
import no.sikt.graphitron.model.derive.NodesServedById;
import no.sikt.graphitron.model.derive.OccurrenceBindings;
import no.sikt.graphitron.model.derive.OccurrenceLookupKeys;
import no.sikt.graphitron.model.derive.OccurrenceOrderings;
import no.sikt.graphitron.model.derive.OccurrenceBuilds;
import no.sikt.graphitron.model.derive.OccurrenceDepthDefects;
import no.sikt.graphitron.model.derive.OccurrenceDepths;
import no.sikt.graphitron.model.derive.OccurrenceLists;
import no.sikt.graphitron.model.derive.OccurrenceOverrides;
import no.sikt.graphitron.model.derive.OccurrenceParticipants;
import no.sikt.graphitron.model.derive.OccurrenceProducers;
import no.sikt.graphitron.model.derive.OccurrenceSourceClaims;
import no.sikt.graphitron.model.derive.OccurrenceValues;
import no.sikt.graphitron.model.derive.Outboxes;
import no.sikt.graphitron.model.derive.PathClaims;
import no.sikt.graphitron.model.derive.PathElements;
import no.sikt.graphitron.model.derive.ProducerClaims;
import no.sikt.graphitron.model.derive.RoutineResults;
import no.sikt.graphitron.model.derive.SpelledTables;
import no.sikt.graphitron.model.derive.TypeBackings;
import no.sikt.graphitron.model.derive.TypeClaims;
import no.sikt.graphitron.model.derive.AssertTypes;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_MANY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET;
import static org.jooq.impl.DSL.noCondition;

/**
 * The stages that resolve: the tail of the graphitron anchor, what graphitron makes of the store
 * once the documents, the catalog and the classpath have been read.
 *
 * <p>Last in the anchor, and the ordering is a dependency rather than a preference. These stages
 * read the {@code graphql_} anchors for coordinates, the {@code graphitron_} entries for what each
 * directive application said, the {@code sql_} families for the tables and columns a spelling
 * resolves against, and {@code code_} for the methods one names.
 *
 * <h2>Why this is not the decode</h2>
 *
 * <p>The decode restates one directive application in graphitron's vocabulary and joins nothing:
 * its rows are the entries, a function of one document, written where the document is read. A
 * resolution needs the store whole and cannot run inside a document's reading at all.
 *
 * <p>Nothing here buffers. Every stage writes as it goes, which is what lets the sequence be read
 * as the order it states rather than as an order plus a flush somebody has to place correctly.
 */
public final class GraphitronAssemblyCapture {

    private GraphitronAssemblyCapture() {}

    /**
     * The stages that resolve {@code graph}'s facts against everything the reading captured, in the
     * order they run, as the anchor's last stages; {@link GraphitronAstCapture#STAGES} runs them.
     *
     * <p>The instant is the caller's, on every gatherer's terms: the relations these stages mark and
     * sweep tell this reading's rows from the last one's by it.
     */
    static final List<AnchorStage> STAGES = List.of(
        // What each @assertType requires and the condition tree beneath it, off the transcription,
        // and the defects of what a requirement names, against the types the federation vocabulary
        // has just completed and the generated scalars the macro expansion classed.
        new AnchorStage("assert-types", AssertTypes.class, AssertTypes::derive),
        // Which catalog tables each parameter of a method a code reference names can be handed, off
        // the references resolved above and the classpath and catalog upstream.
        new AnchorStage("call-parameter-tables", CallParameterTables.class, CallParameterTables::derive),
        // The tables the configured tenant column scopes, off the configuration and the catalog alone.
        new AnchorStage("tenant-columns", TenantColumns.class,
            (dsl, graph, readAt) -> TenantColumns.derive(dsl, graph)),
        // What each argMapping may write at its site, off the sites the anchor just wrote and the
        // transcription; the views the defects below read over it see this reading's rows.
        new AnchorStage("argmapping-candidates", ArgMappingCandidates.class,
            (dsl, graph, readAt) -> ArgMappingCandidates.derive(dsl, graph)),
        // Over the nodes the anchor settled.
        new AnchorStage("node-key-columns", NodeKeyColumns.class,
            (dsl, graph, readAt) -> NodeKeyColumns.derive(dsl, graph)),
        // The legacy key shape each type id answers to, against the current keys just written; then
        // the verdicts it wrote, placed at the @node or @table the author edits.
        new AnchorStage("node-legacy-key-shapes", NodeLegacyKeyShapes.class, (dsl, graph, readAt) -> {
            NodeLegacyKeyShapes.derive(dsl, graph);
            EntryDefects.derive(dsl, graph, EntryDefects.NODE_LEGACY_KEY_SHAPES);
        }),
        // Each field's target type, over the population the generator emits.
        new AnchorStage("field-targets", GraphitronAssemblyCapture.class,
            GraphitronAssemblyCapture::targets),
        // What each field's written directives claim it runs, off the anchor's fields and
        // applications; the fetchers and the entry defects below read it.
        new AnchorStage("producer-claims", ProducerClaims.class,
            ProducerClaims::derive),
        // And what each field, input field and argument's written directives claim it binds to, off
        // the same elements and applications; the bindings and their defects read it.
        new AnchorStage("binding-claims", BindingClaims.class,
            BindingClaims::derive),
        // And what each type's written directives claim it stands for, off the same applications.
        new AnchorStage("type-claims", TypeClaims.class,
            TypeClaims::derive),
        // The resolutions of written references, the base one first: what a written table name
        // resolves to against the catalog census, then the hops a @reference path element could
        // take, which read it.
        new AnchorStage("spelled-tables", SpelledTables.class, (dsl, graph, readAt) -> {
            SpelledTables.derive(dsl, graph);
            // The defects a written table name's resolution judges, and an ambiguous one's candidates.
            EntryDefects.derive(dsl, graph, EntryDefects.SPELLED_TABLES);
            EntryDefectTables.derive(dsl, graph, EntryDefects.SPELLED_TABLES.stage());
        }),
        // What each path element names, its spelling resolved against the catalog and classpath
        // once, keyed by the element; then each discriminated participant's join to its base, which a
        // written key declares, and the defects judging those joins.
        new AnchorStage("path-elements", PathElements.class, (dsl, graph, readAt) -> {
            PathElements.derive(dsl, graph);
            EntryDefects.derive(dsl, graph, EntryDefects.PATH_ELEMENT_PARTS, EntryDefects.PATH_ELEMENTS);
        }),
        // Where a field's path ends on a @routine, off the targets and the elements just resolved.
        new AnchorStage("routine-results", RoutineResults.class,
            (dsl, graph, readAt) -> RoutineResults.derive(dsl, graph)),
        // Every place a field or an argument is reached, off the targets written above and the
        // anchor's table types: a chain grows through a field whose target is an object type with no
        // table.
        new AnchorStage("occurrences", Occurrences.class,
            (dsl, graph, readAt) -> Occurrences.derive(dsl, graph)),
        // Where each written argMapping path lands under each occurrence of its call, a walk over the
        // occurrences just written; then the entries whose path lands nowhere, and their strings'
        // defects, raised from them.
        new AnchorStage("argmapping-landings", ArgMappingLandings.class, (dsl, graph, readAt) -> {
            ArgMappingLandings.derive(dsl, graph, readAt);
            EntryDefects.derive(dsl, graph, EntryDefects.ARGMAPPING_LANDING_PARTS);
        }),
        // Where each path is written, by the declared element and the type it reaches, off the path
        // entries and the targets above; the paths follow these.
        new AnchorStage("path-claims", PathClaims.class,
            PathClaims::derive),
        // Then the payloads and their data fields, and the seeds of which class stands for each type:
        // the table binding just written read through its record class, and what the producers'
        // resolved methods ground. The classpath was read before this gatherer ran.
        new AnchorStage("type-backing-seeds", TypeBackings.class,
            (dsl, graph, readAt) -> TypeBackings.seeds(dsl, graph)),
        // What the schema states each output field's value comes from, off the claims, the paths and
        // the seeds just written: the closure below steps only along a field stating nothing.
        new AnchorStage("field-value-sources", FieldValueSources.class,
            (dsl, graph, readAt) -> FieldValueSources.derive(dsl, graph)),
        // Then the seeds closed over the members each backed class offers.
        new AnchorStage("type-backings", TypeBackings.class,
            (dsl, graph, readAt) -> TypeBackings.derive(dsl, graph)),
        // Each output field's fetcher, off the targets, bindings and backings above.
        new AnchorStage("fetchers", Fetchers.class,
            (dsl, graph, readAt) -> Fetchers.derive(dsl, graph)),
        // The types each polymorphic occurrence's rows may be and how a row is told apart as each, off
        // the occurrences, the table types and the discriminator directives;
        // before the depths, whose table bindings read them.
        new AnchorStage("occurrence-participants", OccurrenceParticipants.class,
            OccurrenceParticipants::derive),
        // Which lists each input field is read once per element of, off the occurrences and the
        // declared elements alone; before the depths, whose readers it serves.
        new AnchorStage("occurrence-lists", OccurrenceLists.class,
            (dsl, graph, readAt) -> OccurrenceLists.derive(dsl, graph)),
        // Which occurrences an override: true @condition at or above them stands in for, off the
        // occurrences and the directive applications alone; before the depths.
        new AnchorStage("occurrence-overrides", OccurrenceOverrides.class,
            (dsl, graph, readAt) -> OccurrenceOverrides.derive(dsl, graph)),
        // Each occurrence's producer, its service call's pin and fills and what it produces, for the
        // whole graph: they read nothing the depths write, and the depths' sources read them.
        new AnchorStage("occurrence-producers", OccurrenceProducers.class,
            OccurrenceProducers::derive),
        // What the source rules that read nothing a depth writes claim, for the whole graph, off the
        // producers and the service calls' fills just written.
        new AnchorStage("occurrence-source-claims", OccurrenceSourceClaims.class,
            (dsl, graph, readAt) -> OccurrenceSourceClaims.derive(dsl, graph)),
        // Each occurrence's source, needs and paths, a depth at a time, off the producers, the
        // landings and the claims above: each depth reading what the depth above it wrote.
        new AnchorStage("occurrence-depths", OccurrenceDepths.class,
            OccurrenceDepths::derive),
        // What each occurrence binds where its path lands, the lifts, node ids, columns, tables and
        // @condition calls, for the whole graph off the depths: nothing in the depths reads them.
        new AnchorStage("occurrence-bindings", OccurrenceBindings.class,
            (dsl, graph, readAt) -> OccurrenceBindings.derive(dsl, graph)),
        // The keys a caller narrows each list by, off the columns and node ids the arguments bind at
        // the list's table just above, and the defects of a @lookupKey they cannot state.
        new AnchorStage("occurrence-lookup-keys", OccurrenceLookupKeys.class,
            OccurrenceLookupKeys::derive),
        // The orders each list can be read in and the keys each sorts by, off the tables the lists'
        // bindings read above, and the defects of an ordering they cannot state.
        new AnchorStage("occurrence-orderings", OccurrenceOrderings.class,
            OccurrenceOrderings::derive),
        // The class each input object is built into and the member each field fills, the shape each
        // node id lands in, and the defects judging them, off the calls and parameters just pinned.
        new AnchorStage("occurrence-builds", OccurrenceBuilds.class,
            OccurrenceBuilds::derive),
        // The call each $tenant or @tenant names the tenant of, and every value a call's tenant is read
        // from, off the landings, the column and node id bindings and the classes just built.
        new AnchorStage("occurrence-tenants", OccurrenceTenants.class, OccurrenceTenants::derive),
        // Which database each root service call of a database-per-tenant graph runs on, off the slots
        // just written, or the defect saying why none can be stated.
        new AnchorStage("occurrence-routes", OccurrenceRoutes.class, OccurrenceRoutes::derive),
        // Which reads of rows the store loads, and why it loads none of the rest, off the connections
        // just stated and the lifts, orderings and conditions above; then the voucher refusal reading it.
        new AnchorStage("occurrence-read-admissions", OccurrenceReadAdmissions.class,
            OccurrenceReadAdmissions::derive),
        // The defects judging a child producer's lift and a field's column, off the two stages above.
        new AnchorStage("occurrence-depth-defects", OccurrenceDepthDefects.class,
            OccurrenceDepthDefects::derive),
        // The member each occurrence with an object source reads, off the accessor paths above.
        new AnchorStage("occurrence-values", OccurrenceValues.class,
            OccurrenceValues::derive),
        // The nodes this subgraph fetches by their id, off the node id bindings stated above, and the
        // refusal of a node whose id reads a column.
        new AnchorStage("nodes-served-by-id", NodesServedById.class, NodesServedById::derive),
        // The federation @key refusals, off how each key field binds at its entity's table, which the
        // two stages above state between them.
        new AnchorStage("entity-key-alternatives", EntityKeyAlternatives.class,
            EntityKeyAlternatives::derive),
        // The outbox targets the configuration resolves to, and each @outbox as the message its
        // field's call writes, judged against the occurrences' producers above; then their defects.
        new AnchorStage("outbox", Outboxes.class, Outboxes::derive),
        // The lint block's and the session's defects, the warning codes the lint block silences and
        // the declarations its excluded types match, off the configuration, the declared
        // vocabularies and the element entries.
        new AnchorStage("configuration", ConfigurationDefects.class, ConfigurationDefects::derive),
        // The findings the store decides, with their messages and fixes, a rule file per lint rule
        // over the entry relations, the deprecations the anchor wrote and the declarations the
        // configuration stage excluded.
        new AnchorStage("lint-findings", LintFindingStage.class, LintFindingStage::derive));

    /**
     * Each field's target type, over the population the generator emits rather than over the
     * document, which is {@code graphitron_field} and the reason the anchor above it is derived
     * first: the connection's item, with the connection as its wrapper, where the field's named
     * type is a connection, and the named type itself otherwise, staged from the stage's rule;
     * stored because a reader joins on the target's name and wants an index on that column.
     *
     * <p>The rule unwraps a connection through {@code graphitron_connection} and its edge, which
     * macro expansion wrote beside the types.
     */
    public static void targets(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        // Staged parent before child, so a coordinate this reading no longer names takes its
        // field_many row with it by the cascade; a field the author removed goes the same way.
        var target = GRAPHITRON_FIELD_TARGET;
        RuleText.stage(dsl, target, target.getPrimaryKey().getFields(),
            List.of(target.GRAPH_NAME, target.TYPE_NAME, target.FIELD_NAME, target.TARGET_TYPE_NAME,
                target.WRAPPER_TYPE_NAME, target.SINGLE_VALUED),
            noCondition(), "graphitron", "field-targets", "graphitron_field_target_rule", graph);
        // Which of them return many, off the targets just written and the fields' own wrappers.
        var many = GRAPHITRON_FIELD_MANY;
        RuleText.stage(dsl, many, List.of(many.GRAPH_NAME, many.TYPE_NAME, many.FIELD_NAME),
            List.of(many.GRAPH_NAME, many.TYPE_NAME, many.FIELD_NAME),
            noCondition(), "graphitron", "field-targets", "graphitron_field_many_rule", graph);
        // What the written orderings and lookup keys say wrong, judged by the targets just written.
        EntryDefects.derive(dsl, graph, EntryDefects.FIELD_TARGETS);
    }
}
