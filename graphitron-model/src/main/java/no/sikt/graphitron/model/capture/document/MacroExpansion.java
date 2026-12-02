package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.derive.EntryDefects;
import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.List;
import java.util.ArrayList;
import java.util.Arrays;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CARRIER_DIRECTIVE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONFIGURED_TAG;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_EDGE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_POSITION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONNECTION_CARRIER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONNECTION_FACET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FACET_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_INHERITED_DIRECTIVE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_SCALAR_CLASS;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_ARRIVAL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENUM_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENUM_VALUE_AUTHORED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_ARG;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_ARG_AUTHORED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_ARG_CONFIGURED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_ARG_MINTED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_CONFIGURED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_MINTED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGUMENT_AUTHORED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGUMENT_MINTED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_AUTHORED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_BINDING_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_FIELD_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_MINTED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGUMENT_MINTED_CANDIDATE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_MINTED_CANDIDATE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_MINTED_COINAGE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_MINTED_CONFLICT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_MINTED_CANDIDATE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_AUTHORED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_MINTED;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ARGUMENT_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHQL_FIELD_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_TYPE_ELEMENT;
import static no.sikt.graphitron.model.catalog.SchemaCoordinateSyntax.argumentCoordinate;
import static no.sikt.graphitron.model.catalog.SchemaCoordinateSyntax.fieldCoordinate;
import static no.sikt.graphitron.model.catalog.SchemaCoordinateSyntax.typeCoordinate;
import static org.jooq.impl.DSL.castNull;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.excluded;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.val;
import static org.jooq.impl.DSL.regexpReplaceAll;
import static org.jooq.impl.DSL.when;

/**
 * Macro expansion, as two stages of the {@code graphitron} gatherer's anchor phase: the schema the
 * generator works with, what the author declared with what a macro replaces left out, unioned with
 * what {@code graphitron_connection_carrier} minted; and, once the nodes and the keys federation
 * mints are known, the directives applied across it.
 *
 * <p>The schema comes first, right after the anchor: it reads only the transcription and the
 * macros' own views, and {@code graphitron_type} is the supertype every type-grained relation keys
 * into, a table being a type and a node a table, so it is written before any of them. A type whose
 * kind changed is a stale row, deleted with what hangs off it before it is written again, never
 * rewritten in place under rows that hold its old kind. The federation vocabulary's types join the
 * supertype later, of their own origin, staged and merged by their own stage.
 *
 * <p>A phase rather than a stage beside the expansion, on the shape the other gatherers already
 * have: each transcribes, then anchors what it transcribed, the anchoring living in a class of its
 * own beside the transcription and reached through the gatherer's own {@code anchor}. Half the
 * input here is the authored transcription and that does not make it the transcription's: the
 * emitted population exists because expansion adds coordinates no document declares, and without
 * the mint these relations would be a copy of the {@code graphql_} anchors under another name.
 *
 * <p>The element family is staged from named sets, one per population, so what a set holds and what
 * admits it are readable without reading the others. It also owns its own lifetime, in its own
 * slice of origins: each level is staged, the supertypes derived from the staged levels, the rows
 * the stages lack deleted leaf to root, and the stages merged root to leaf, so an unchanged
 * recapture writes no row of the family; see {@link #derive}'s schema step. The relations around it
 * still carry the reading that wrote them and are swept of any other instant. A relation whose
 * lifetime is a property of whatever pass runs around it cannot move to another pass.
 */
public final class MacroExpansion {

    private MacroExpansion() {}

    private static final String REPLACE = "REPLACE";

    /**
     * Derives the graph's element anchors; see the class javadoc.
     *
     * <p>{@code touchedAt} is the reading's own instant, stamped on every row and the thing its
     * sweep tells readings apart by. It is the caller's rather than this method's, on every
     * gatherer's terms: two readings sharing one could not tell each other's rows apart, so what
     * the second stopped finding would stay.
     */
    public static void derive(DSLContext dsl, String graphName, LocalDateTime touchedAt) {
        // The carriers first, since every minted arm and the authored fields read them.
        store(dsl, graphName, touchedAt, GRAPHITRON_CONNECTION_CARRIER, "graphitron_connection_carrier_rule",
            GRAPHITRON_CONNECTION_CARRIER.GRAPH_NAME, GRAPHITRON_CONNECTION_CARRIER.TYPE_NAME,
            GRAPHITRON_CONNECTION_CARRIER.FIELD_NAME, GRAPHITRON_CONNECTION_CARRIER.COORDINATE,
            GRAPHITRON_CONNECTION_CARRIER.CONNECTION_NAME, GRAPHITRON_CONNECTION_CARRIER.EDGE_NAME,
            GRAPHITRON_CONNECTION_CARRIER.ELEMENT_TYPE, GRAPHITRON_CONNECTION_CARRIER.ITEM_SDL,
            GRAPHITRON_CONNECTION_CARRIER.ITEM_NON_NULL, GRAPHITRON_CONNECTION_CARRIER.NON_NULL,
            GRAPHITRON_CONNECTION_CARRIER.ORDINAL, GRAPHITRON_CONNECTION_CARRIER.DESCRIPTION,
            GRAPHITRON_CONNECTION_CARRIER.DEFAULT_FIRST_VALUE, GRAPHITRON_CONNECTION_CARRIER.ARGUMENT_COUNT,
            GRAPHITRON_CONNECTION_CARRIER.SOURCE_NAME, GRAPHITRON_CONNECTION_CARRIER.SOURCE_LINE,
            GRAPHITRON_CONNECTION_CARRIER.SOURCE_COLUMN);
        // The facets each carrier surfaces, which the facet mint reads: the applications, then the carriers'.
        store(dsl, graphName, touchedAt, GRAPHITRON_FACET_BINDING, "graphitron_facet_binding_rule",
            GRAPHITRON_FACET_BINDING.GRAPH_NAME, GRAPHITRON_FACET_BINDING.TYPE_NAME,
            GRAPHITRON_FACET_BINDING.FIELD_NAME, GRAPHITRON_FACET_BINDING.ORDINAL,
            GRAPHITRON_FACET_BINDING.COLUMN_NAME, GRAPHITRON_FACET_BINDING.VALUE_TYPE_NAME,
            GRAPHITRON_FACET_BINDING.VALUE_NULLABLE, GRAPHITRON_FACET_BINDING.REFERENCE_BOUND,
            GRAPHITRON_FACET_BINDING.SOURCE_NAME, GRAPHITRON_FACET_BINDING.SOURCE_LINE,
            GRAPHITRON_FACET_BINDING.SOURCE_COLUMN);
        store(dsl, graphName, touchedAt, GRAPHITRON_CONNECTION_FACET, "graphitron_connection_facet_rule",
            GRAPHITRON_CONNECTION_FACET.GRAPH_NAME, GRAPHITRON_CONNECTION_FACET.TYPE_NAME,
            GRAPHITRON_CONNECTION_FACET.FIELD_NAME, GRAPHITRON_CONNECTION_FACET.POSITION,
            GRAPHITRON_CONNECTION_FACET.FILTER_ARGUMENT_NAME, GRAPHITRON_CONNECTION_FACET.FACET_TYPE_NAME,
            GRAPHITRON_CONNECTION_FACET.FACET_FIELD_NAME, GRAPHITRON_CONNECTION_FACET.COLUMN_NAME,
            GRAPHITRON_CONNECTION_FACET.VALUE_TYPE_NAME, GRAPHITRON_CONNECTION_FACET.VALUE_NULLABLE,
            GRAPHITRON_CONNECTION_FACET.SOURCE_NAME, GRAPHITRON_CONNECTION_FACET.SOURCE_LINE,
            GRAPHITRON_CONNECTION_FACET.SOURCE_COLUMN);
        // What each arm of the mint states per carrier, which the conflicts and the sets read.
        store(dsl, graphName, touchedAt, GRAPHITRON_TYPE_MINTED_CANDIDATE,
            "graphitron_type_minted_candidate_rule",
            GRAPHITRON_TYPE_MINTED_CANDIDATE.GRAPH_NAME, GRAPHITRON_TYPE_MINTED_CANDIDATE.TYPE_NAME,
            GRAPHITRON_TYPE_MINTED_CANDIDATE.CARRIER_COORDINATE, GRAPHITRON_TYPE_MINTED_CANDIDATE.ARM,
            GRAPHITRON_TYPE_MINTED_CANDIDATE.DESCRIPTION);
        store(dsl, graphName, touchedAt, GRAPHITRON_FIELD_MINTED_CANDIDATE,
            "graphitron_field_minted_candidate_rule",
            GRAPHITRON_FIELD_MINTED_CANDIDATE.GRAPH_NAME, GRAPHITRON_FIELD_MINTED_CANDIDATE.TYPE_NAME,
            GRAPHITRON_FIELD_MINTED_CANDIDATE.FIELD_NAME,
            GRAPHITRON_FIELD_MINTED_CANDIDATE.CARRIER_COORDINATE, GRAPHITRON_FIELD_MINTED_CANDIDATE.ARM,
            GRAPHITRON_FIELD_MINTED_CANDIDATE.POSITION, GRAPHITRON_FIELD_MINTED_CANDIDATE.ORDINAL,
            GRAPHITRON_FIELD_MINTED_CANDIDATE.TYPE_SDL, GRAPHITRON_FIELD_MINTED_CANDIDATE.NAMED_TYPE,
            GRAPHITRON_FIELD_MINTED_CANDIDATE.NON_NULL, GRAPHITRON_FIELD_MINTED_CANDIDATE.LIST_DEPTH,
            GRAPHITRON_FIELD_MINTED_CANDIDATE.ITEM_NON_NULL, GRAPHITRON_FIELD_MINTED_CANDIDATE.DESCRIPTION);
        store(dsl, graphName, touchedAt, GRAPHITRON_ARGUMENT_MINTED_CANDIDATE,
            "graphitron_argument_minted_candidate_rule",
            GRAPHITRON_ARGUMENT_MINTED_CANDIDATE.GRAPH_NAME, GRAPHITRON_ARGUMENT_MINTED_CANDIDATE.TYPE_NAME,
            GRAPHITRON_ARGUMENT_MINTED_CANDIDATE.FIELD_NAME,
            GRAPHITRON_ARGUMENT_MINTED_CANDIDATE.ARGUMENT_NAME, GRAPHITRON_ARGUMENT_MINTED_CANDIDATE.ORDINAL,
            GRAPHITRON_ARGUMENT_MINTED_CANDIDATE.TYPE_SDL, GRAPHITRON_ARGUMENT_MINTED_CANDIDATE.NAMED_TYPE,
            GRAPHITRON_ARGUMENT_MINTED_CANDIDATE.NON_NULL, GRAPHITRON_ARGUMENT_MINTED_CANDIDATE.LIST_DEPTH,
            GRAPHITRON_ARGUMENT_MINTED_CANDIDATE.ITEM_NON_NULL,
            GRAPHITRON_ARGUMENT_MINTED_CANDIDATE.DEFAULT_VALUE_SDL);
        // Then the conflicts, because every arm below withholds what this finds.
        conflicts(dsl, graphName, touchedAt);
        schema(dsl, graphName);
        // After the schema, so the sets join only the coordinates this reading kept.
        federation(dsl, graphName, touchedAt);
        // The members of each union and interface, the class each scalar arrives as and the
        // classes each input type may be handed to, which reads it, then the connection shape,
        // edges before the connections keyed into them.
        store(dsl, graphName, touchedAt, GRAPHITRON_TYPE_MEMBER, "graphitron_type_member_rule",
            GRAPHITRON_TYPE_MEMBER.GRAPH_NAME, GRAPHITRON_TYPE_MEMBER.CONTAINER_NAME,
            GRAPHITRON_TYPE_MEMBER.CONTAINER_KIND, GRAPHITRON_TYPE_MEMBER.MEMBER_TYPE_NAME,
            GRAPHITRON_TYPE_MEMBER.MEMBER_KIND, GRAPHITRON_TYPE_MEMBER.POSITION);
        store(dsl, graphName, touchedAt, GRAPHITRON_SCALAR_CLASS, "graphitron_scalar_class_rule",
            GRAPHITRON_SCALAR_CLASS.GRAPH_NAME, GRAPHITRON_SCALAR_CLASS.TYPE_NAME,
            GRAPHITRON_SCALAR_CLASS.KIND, GRAPHITRON_SCALAR_CLASS.JAVA_CLASS, GRAPHITRON_SCALAR_CLASS.SOURCE);
        arrivals(dsl, graphName, touchedAt);
        connectionShape(dsl, graphName, touchedAt);
        // Last, the defects judging what was just written.
        EntryDefects.derive(dsl, graphName, touchedAt, EntryDefects.MACRO_EXPANSION);
    }

    /**
     * The connection shape: the edges, the connections keyed into them, and then the positions their
     * fields fill, which read both. Its own entry point for a harness that seeds the types and fields
     * these rules read by hand and wants the shape this stage writes from them.
     */
    public static void connectionShape(DSLContext dsl, String graphName, LocalDateTime touchedAt) {
        store(dsl, graphName, touchedAt, GRAPHITRON_EDGE, "graphitron_edge_rule",
            GRAPHITRON_EDGE.GRAPH_NAME, GRAPHITRON_EDGE.TYPE_NAME, GRAPHITRON_EDGE.KIND,
            GRAPHITRON_EDGE.ITEM_TYPE_NAME);
        store(dsl, graphName, touchedAt, GRAPHITRON_CONNECTION, "graphitron_connection_rule",
            GRAPHITRON_CONNECTION.GRAPH_NAME, GRAPHITRON_CONNECTION.TYPE_NAME, GRAPHITRON_CONNECTION.KIND,
            GRAPHITRON_CONNECTION.EDGE_TYPE_NAME);
        store(dsl, graphName, touchedAt, GRAPHITRON_FIELD_POSITION, "graphitron_field_position_rule",
            GRAPHITRON_FIELD_POSITION.GRAPH_NAME, GRAPHITRON_FIELD_POSITION.TYPE_NAME,
            GRAPHITRON_FIELD_POSITION.FIELD_NAME, GRAPHITRON_FIELD_POSITION.POSITION);
    }

    /**
     * The classes each input type's value may be handed to, marked, swept and added by matching every
     * column the rule states rather than by the key: the key holds a generated copy of the class, which
     * no writer sets and an upsert cannot match on. Swept before the additions, so a type whose kind
     * changed leaves no row in the way of its new one.
     */
    private static void arrivals(DSLContext dsl, String graphName, LocalDateTime touchedAt) {
        var t = GRAPHITRON_TYPE_ARRIVAL;
        // Not upserted: the key holds the class through a generated column, which a merge cannot
        // name. So the rows the rule no longer states go first, then the rows it states that are not
        // there; a row the rule still states is left as it is.
        List<Field<?>> stated = List.of(t.GRAPH_NAME, t.TYPE_NAME, t.TYPE_KIND, t.ARRIVAL_KIND, t.ARRIVAL_CLASS);
        List<Field<?>> written = new ArrayList<>(stated);
        written.add(t.TOUCHED_AT);
        RuleText.sweep(dsl, t, stated, noCondition(), "graphitron", "macro-expansion", "graphitron_type_arrival_rule",
            graphName, touchedAt);
        RuleText.add(dsl, t, stated, written, "graphitron", "macro-expansion", "graphitron_type_arrival_rule",
            graphName, touchedAt);
    }

    /**
     * The directives applied across the schema {@link #derive} wrote, a stage of its own after the
     * nodes and the keys federation mints, which the minted applications render.
     */
    public static void directives(DSLContext dsl, String graphName, LocalDateTime touchedAt) {
        applications(dsl, graphName, touchedAt);
        EntryDefects.derive(dsl, graphName, touchedAt, EntryDefects.DIRECTIVE_APPLICATIONS);
    }

    /**
     * The directive grain: three sets, what a document states, what the configuration applies and
     * what a macro adds, unioned into the anchor and then their arguments the same way.
     *
     * <p>Marked and swept: every row the reading derives is upserted with
     * its instant, then the arguments and the applications carrying another instant go. An
     * application the reading still derives keeps its row, and one removed from a coordinate that
     * still stands leaves.
     */
    private static void applications(DSLContext dsl, String graphName, LocalDateTime touchedAt) {
        var t = GRAPHITRON_DIRECTIVE_APPLICATION;
        var authored = GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED;
        var configured = GRAPHITRON_DIRECTIVE_APPLICATION_CONFIGURED;
        var minted = GRAPHITRON_DIRECTIVE_APPLICATION_MINTED;
        dsl.insertInto(t)
            .columns(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.ORIGIN,
                t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.TOUCHED_AT)
            .select(dsl
                .select(authored.GRAPH_NAME, authored.COORDINATE, authored.DIRECTIVE_NAME,
                    authored.ORDINAL, authored.ORIGIN, authored.SOURCE_NAME, authored.SOURCE_LINE,
                    authored.SOURCE_COLUMN, val(touchedAt))
                .from(authored)
                .where(authored.GRAPH_NAME.eq(graphName))
                .unionAll(dsl
                    .select(configured.GRAPH_NAME, configured.COORDINATE, configured.DIRECTIVE_NAME,
                        configured.ORDINAL, configured.ORIGIN, configured.SOURCE_NAME,
                        configured.SOURCE_LINE, configured.SOURCE_COLUMN, val(touchedAt))
                    .from(configured)
                    .where(configured.GRAPH_NAME.eq(graphName)))
                .unionAll(dsl
                    .select(minted.GRAPH_NAME, minted.COORDINATE, minted.DIRECTIVE_NAME,
                        minted.ORDINAL, minted.ORIGIN, minted.SOURCE_NAME, minted.SOURCE_LINE,
                        minted.SOURCE_COLUMN, val(touchedAt))
                    .from(minted)
                    .where(minted.GRAPH_NAME.eq(graphName))))
            .onDuplicateKeyUpdate()
            .set(t.ORIGIN, excluded(t.ORIGIN))
            .set(t.SOURCE_NAME, excluded(t.SOURCE_NAME))
            .set(t.SOURCE_LINE, excluded(t.SOURCE_LINE))
            .set(t.SOURCE_COLUMN, excluded(t.SOURCE_COLUMN))
            .set(t.TOUCHED_AT, excluded(t.TOUCHED_AT))
            .execute();
        var a = GRAPHITRON_DIRECTIVE_APPLICATION_ARG;
        var authoredArg = GRAPHITRON_DIRECTIVE_APPLICATION_ARG_AUTHORED;
        var configuredArg = GRAPHITRON_DIRECTIVE_APPLICATION_ARG_CONFIGURED;
        var mintedArg = GRAPHITRON_DIRECTIVE_APPLICATION_ARG_MINTED;
        dsl.insertInto(a)
            .columns(a.GRAPH_NAME, a.COORDINATE, a.DIRECTIVE_NAME, a.ORDINAL,
                a.DIRECTIVE_ARGUMENT_NAME, a.VALUE_SDL, a.TOUCHED_AT)
            .select(dsl
                .select(authoredArg.GRAPH_NAME, authoredArg.COORDINATE, authoredArg.DIRECTIVE_NAME,
                    authoredArg.ORDINAL, authoredArg.DIRECTIVE_ARGUMENT_NAME, authoredArg.VALUE_SDL,
                    val(touchedAt))
                .from(authoredArg)
                .where(authoredArg.GRAPH_NAME.eq(graphName))
                .unionAll(dsl
                    .select(configuredArg.GRAPH_NAME, configuredArg.COORDINATE,
                        configuredArg.DIRECTIVE_NAME, configuredArg.ORDINAL,
                        configuredArg.DIRECTIVE_ARGUMENT_NAME, configuredArg.VALUE_SDL,
                        val(touchedAt))
                    .from(configuredArg)
                    .where(configuredArg.GRAPH_NAME.eq(graphName)))
                .unionAll(dsl
                    .select(mintedArg.GRAPH_NAME, mintedArg.COORDINATE, mintedArg.DIRECTIVE_NAME,
                        mintedArg.ORDINAL, mintedArg.DIRECTIVE_ARGUMENT_NAME, mintedArg.VALUE_SDL,
                        val(touchedAt))
                    .from(mintedArg)
                    .where(mintedArg.GRAPH_NAME.eq(graphName))))
            .onDuplicateKeyUpdate()
            .set(a.VALUE_SDL, excluded(a.VALUE_SDL))
            .set(a.TOUCHED_AT, excluded(a.TOUCHED_AT))
            .execute();
        // Arguments first: an application swept takes its arguments by cascade, but an argument
        // removed from an application that stands has only its own stamp to go by.
        dsl.deleteFrom(a)
            .where(a.GRAPH_NAME.eq(graphName))
            .and(a.TOUCHED_AT.ne(touchedAt))
            .execute();
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graphName))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
    }

    /**
     * What the federation directives of the minted types are read from, stored rather than left as
     * views: the tags the configuration applies, which application coined each minted type, and the
     * tags and {@code @shareable} each such carrier carries. H2 evaluates a view again for every row
     * joined to it, and the directive grain below joins these to each other, so on a consumer schema
     * configuring thousands of tags left as views they cost the reading its directive anchor.
     *
     * <p>Each is written from its rule, marked with the reading's instant and swept of the graph's
     * rows carrying another, in the order the rules read each other: the carriers read the other two.
     */
    private static void federation(DSLContext dsl, String graphName, LocalDateTime touchedAt) {
        store(dsl, graphName, touchedAt, GRAPHITRON_CONFIGURED_TAG, "graphitron_configured_tag_rule",
            GRAPHITRON_CONFIGURED_TAG.GRAPH_NAME, GRAPHITRON_CONFIGURED_TAG.COORDINATE,
            GRAPHITRON_CONFIGURED_TAG.ORDINAL, GRAPHITRON_CONFIGURED_TAG.VALUE_SDL);
        store(dsl, graphName, touchedAt, GRAPHITRON_MINTED_COINAGE, "graphitron_minted_coinage_rule",
            GRAPHITRON_MINTED_COINAGE.GRAPH_NAME, GRAPHITRON_MINTED_COINAGE.TYPE_NAME,
            GRAPHITRON_MINTED_COINAGE.COORDINATE);
        store(dsl, graphName, touchedAt, GRAPHITRON_CARRIER_DIRECTIVE, "graphitron_carrier_directive_rule",
            GRAPHITRON_CARRIER_DIRECTIVE.GRAPH_NAME, GRAPHITRON_CARRIER_DIRECTIVE.TYPE_NAME,
            GRAPHITRON_CARRIER_DIRECTIVE.COORDINATE, GRAPHITRON_CARRIER_DIRECTIVE.DIRECTIVE_NAME,
            GRAPHITRON_CARRIER_DIRECTIVE.ORDINAL, GRAPHITRON_CARRIER_DIRECTIVE.VALUE_SDL);
        // What each minted type inherits from the carriers just stored.
        store(dsl, graphName, touchedAt, GRAPHITRON_INHERITED_DIRECTIVE,
            "graphitron_inherited_directive_rule",
            GRAPHITRON_INHERITED_DIRECTIVE.GRAPH_NAME, GRAPHITRON_INHERITED_DIRECTIVE.TYPE_NAME,
            GRAPHITRON_INHERITED_DIRECTIVE.DIRECTIVE_NAME, GRAPHITRON_INHERITED_DIRECTIVE.ORDINAL,
            GRAPHITRON_INHERITED_DIRECTIVE.VALUE_SDL);
    }

    /** The gatherer and stage whose folder this stage's rules are read from. */
    private static final String GATHERER = "graphitron";
    private static final String STAGE = "macro-expansion";

    /**
     * One stored relation written from its rule: every row the rule answers for the graph merged on
     * the target's primary key with the reading's instant, and the graph's rows carrying another
     * instant swept. {@code columns} are the target's the rule states, every one but the mark and the
     * columns the database generates, in the order the rule's select list names them.
     */
    private static void store(DSLContext dsl, String graphName, LocalDateTime touchedAt,
                              Table<?> target, String rule, Field<?>... columns) {
        Field<String> graph = target.field("GRAPH_NAME", String.class);
        Field<LocalDateTime> touched = target.field("TOUCHED_AT", LocalDateTime.class);
        var all = new ArrayList<Field<?>>(Arrays.asList(columns));
        all.add(touched);
        RuleText.write(dsl, target, target.getPrimaryKey().getFields(), all, GATHERER, STAGE, rule,
            graphName, touchedAt);
        dsl.deleteFrom(target)
            .where(graph.eq(graphName))
            .and(touched.ne(touchedAt))
            .execute();
    }

    /**
     * A coordinate several applications would mint and disagree about, which neither of them gets.
     *
     * <p>Two applications minting one coordinate the same way are the ordinary case: shared
     * machinery is stated whole by every carrier and the readings collapse. Two that disagree are
     * the author's to write, {@code connectionName} naming one connection from two carriers over
     * different element types, so this is not a capture bug and must not be refused as one: capture
     * runs before assembly and for readers that never run it, so throwing would leave an author
     * mid-edit with no store rather than with a store and a diagnostic.
     *
     * <p>Nor may one of them be picked. That would put a shape in the emitted population no
     * application asked for and nothing records. So the coordinate is withheld from every arm below,
     * a row here says why, and the stage's defect rule raises {@code MINTED_NAME_CONTESTED} at each
     * application coining it, so the withholding is never silent. What each application would have
     * written is not copied: the candidate relations keep it, keyed by the carrier that coined each.
     *
     * <p>Stored from its rule, marked and swept like the relations beside it, so a conflict an edit
     * resolved stops being a row.
     */
    private static void conflicts(DSLContext dsl, String graphName, LocalDateTime touchedAt) {
        store(dsl, graphName, touchedAt, GRAPHITRON_MINTED_CONFLICT, "graphitron_minted_conflict_rule",
            GRAPHITRON_MINTED_CONFLICT.GRAPH_NAME, GRAPHITRON_MINTED_CONFLICT.COORDINATE,
            GRAPHITRON_MINTED_CONFLICT.ELEMENT_KIND, GRAPHITRON_MINTED_CONFLICT.VARIANTS);
    }

    // ---------------------------------------------------------------- the element family

    private static final String AUTHORED = "AUTHORED";
    private static final String MINTED = "MINTED";

    private static final List<Field<?>> ELEMENT_KEY =
        List.of(GRAPHITRON_ELEMENT.GRAPH_NAME, GRAPHITRON_ELEMENT.COORDINATE);

    /** The element stage's columns, federation-vocabulary's the same: the two share the stage table. */
    private static final List<Field<?>> ELEMENT_COLUMNS = List.of(GRAPHITRON_ELEMENT.GRAPH_NAME,
        GRAPHITRON_ELEMENT.COORDINATE, GRAPHITRON_ELEMENT.ELEMENT_KIND, GRAPHITRON_ELEMENT.ORIGIN);

    private static final List<Field<?>> TYPE_KEY = List.of(GRAPHITRON_TYPE.GRAPH_NAME, GRAPHITRON_TYPE.TYPE_NAME);

    /**
     * What a type is beyond its name: a type whose kind or origin changed is deleted, with what hangs
     * off it, and written afresh, never rewritten in place under rows that hold its old kind. A table
     * or a node keyed to the old kind goes by the cascade, and a subtype keyed to the old origin with
     * it.
     */
    private static final List<Field<?>> TYPE_IDENTITY = List.of(GRAPHITRON_TYPE.GRAPH_NAME,
        GRAPHITRON_TYPE.TYPE_NAME, GRAPHITRON_TYPE.KIND, GRAPHITRON_TYPE.ORIGIN);

    /** The type stage's columns, federation-vocabulary's the same: the two share the stage table. */
    private static final List<Field<?>> TYPE_COLUMNS = List.of(GRAPHITRON_TYPE.GRAPH_NAME,
        GRAPHITRON_TYPE.TYPE_NAME, GRAPHITRON_TYPE.ORIGIN, GRAPHITRON_TYPE.KIND, GRAPHITRON_TYPE.DESCRIPTION);

    /** The note an authored row's file configures, which the type stage folds into its description. */
    private static final Field<String> NOTE = field(name("NOTE"), GRAPHITRON_TYPE.DESCRIPTION.getDataType());

    private static final List<Field<?>> TYPE_AUTHORED_STAGE = List.of(GRAPHITRON_TYPE.GRAPH_NAME,
        GRAPHITRON_TYPE.TYPE_NAME, GRAPHITRON_TYPE.ORIGIN, GRAPHITRON_TYPE.KIND, GRAPHITRON_TYPE.DESCRIPTION,
        NOTE);

    private static final List<Field<?>> TYPE_AUTHORED_KEY =
        List.of(GRAPHITRON_TYPE_AUTHORED.GRAPH_NAME, GRAPHITRON_TYPE_AUTHORED.TYPE_NAME);

    private static final List<Field<?>> TYPE_AUTHORED_COLUMNS = List.of(GRAPHITRON_TYPE_AUTHORED.GRAPH_NAME,
        GRAPHITRON_TYPE_AUTHORED.TYPE_NAME, GRAPHITRON_TYPE_AUTHORED.ORIGIN);

    private static final List<Field<?>> TYPE_MINTED_KEY =
        List.of(GRAPHITRON_TYPE_MINTED.GRAPH_NAME, GRAPHITRON_TYPE_MINTED.TYPE_NAME);

    private static final List<Field<?>> TYPE_MINTED_COLUMNS = List.of(GRAPHITRON_TYPE_MINTED.GRAPH_NAME,
        GRAPHITRON_TYPE_MINTED.TYPE_NAME, GRAPHITRON_TYPE_MINTED.ORIGIN);

    private static final List<Field<?>> FIELD_KEY =
        List.of(GRAPHITRON_FIELD.GRAPH_NAME, GRAPHITRON_FIELD.TYPE_NAME, GRAPHITRON_FIELD.FIELD_NAME);

    private static final List<Field<?>> FIELD_COLUMNS = List.of(GRAPHITRON_FIELD.GRAPH_NAME,
        GRAPHITRON_FIELD.TYPE_NAME, GRAPHITRON_FIELD.FIELD_NAME, GRAPHITRON_FIELD.ORDINAL,
        GRAPHITRON_FIELD.TYPE_SDL, GRAPHITRON_FIELD.NAMED_TYPE, GRAPHITRON_FIELD.NON_NULL,
        GRAPHITRON_FIELD.LIST_DEPTH, GRAPHITRON_FIELD.ITEM_NON_NULL, GRAPHITRON_FIELD.DEFAULT_VALUE_SDL,
        GRAPHITRON_FIELD.DESCRIPTION, GRAPHITRON_FIELD.BOUND_NAME);

    /** The field stage's columns: the field's, with the origin its element takes after the key. */
    private static final List<Field<?>> FIELD_STAGE = List.of(GRAPHITRON_FIELD.GRAPH_NAME,
        GRAPHITRON_FIELD.TYPE_NAME, GRAPHITRON_FIELD.FIELD_NAME, GRAPHITRON_ELEMENT.ORIGIN,
        GRAPHITRON_FIELD.ORDINAL, GRAPHITRON_FIELD.TYPE_SDL, GRAPHITRON_FIELD.NAMED_TYPE,
        GRAPHITRON_FIELD.NON_NULL, GRAPHITRON_FIELD.LIST_DEPTH, GRAPHITRON_FIELD.ITEM_NON_NULL,
        GRAPHITRON_FIELD.DEFAULT_VALUE_SDL, GRAPHITRON_FIELD.DESCRIPTION, GRAPHITRON_FIELD.BOUND_NAME);

    private static final List<Field<?>> ARGUMENT_KEY = List.of(GRAPHITRON_ARGUMENT.GRAPH_NAME,
        GRAPHITRON_ARGUMENT.TYPE_NAME, GRAPHITRON_ARGUMENT.FIELD_NAME, GRAPHITRON_ARGUMENT.ARGUMENT_NAME);

    private static final List<Field<?>> ARGUMENT_COLUMNS = List.of(GRAPHITRON_ARGUMENT.GRAPH_NAME,
        GRAPHITRON_ARGUMENT.TYPE_NAME, GRAPHITRON_ARGUMENT.FIELD_NAME, GRAPHITRON_ARGUMENT.ARGUMENT_NAME,
        GRAPHITRON_ARGUMENT.ORDINAL, GRAPHITRON_ARGUMENT.TYPE_SDL, GRAPHITRON_ARGUMENT.NAMED_TYPE,
        GRAPHITRON_ARGUMENT.NON_NULL, GRAPHITRON_ARGUMENT.LIST_DEPTH, GRAPHITRON_ARGUMENT.ITEM_NON_NULL,
        GRAPHITRON_ARGUMENT.DEFAULT_VALUE_SDL, GRAPHITRON_ARGUMENT.DESCRIPTION);

    /** The argument stage's columns: the argument's, with the origin its element takes after the key. */
    private static final List<Field<?>> ARGUMENT_STAGE = List.of(GRAPHITRON_ARGUMENT.GRAPH_NAME,
        GRAPHITRON_ARGUMENT.TYPE_NAME, GRAPHITRON_ARGUMENT.FIELD_NAME, GRAPHITRON_ARGUMENT.ARGUMENT_NAME,
        GRAPHITRON_ELEMENT.ORIGIN, GRAPHITRON_ARGUMENT.ORDINAL, GRAPHITRON_ARGUMENT.TYPE_SDL,
        GRAPHITRON_ARGUMENT.NAMED_TYPE, GRAPHITRON_ARGUMENT.NON_NULL, GRAPHITRON_ARGUMENT.LIST_DEPTH,
        GRAPHITRON_ARGUMENT.ITEM_NON_NULL, GRAPHITRON_ARGUMENT.DEFAULT_VALUE_SDL,
        GRAPHITRON_ARGUMENT.DESCRIPTION);

    private static final List<Field<?>> ENUM_VALUE_KEY = List.of(GRAPHITRON_ENUM_VALUE.GRAPH_NAME,
        GRAPHITRON_ENUM_VALUE.TYPE_NAME, GRAPHITRON_ENUM_VALUE.VALUE_NAME);

    private static final List<Field<?>> ENUM_VALUE_COLUMNS = List.of(GRAPHITRON_ENUM_VALUE.GRAPH_NAME,
        GRAPHITRON_ENUM_VALUE.TYPE_NAME, GRAPHITRON_ENUM_VALUE.VALUE_NAME, GRAPHITRON_ENUM_VALUE.ORDINAL,
        GRAPHITRON_ENUM_VALUE.DESCRIPTION, GRAPHITRON_ENUM_VALUE.RUNTIME_NAME);

    /** The enum value stage's columns: the value's, with the origin its element takes after the key. */
    private static final List<Field<?>> ENUM_VALUE_STAGE = List.of(GRAPHITRON_ENUM_VALUE.GRAPH_NAME,
        GRAPHITRON_ENUM_VALUE.TYPE_NAME, GRAPHITRON_ENUM_VALUE.VALUE_NAME, GRAPHITRON_ELEMENT.ORIGIN,
        GRAPHITRON_ENUM_VALUE.ORDINAL, GRAPHITRON_ENUM_VALUE.DESCRIPTION, GRAPHITRON_ENUM_VALUE.RUNTIME_NAME);

    /**
     * The schema the generator works with, the authored and minted slices of the element family,
     * staged and merged so that a row the reading states again unchanged is not written (Alf,
     * 2026-12-01): "The staging table must carry everything we need to populate all levels of the
     * hierarchy. The supertypes carry what's common between the subtypes."
     *
     * <p>Subtypes first. Each level the sets state is staged: the type level into one stage per
     * origin, {@code graphitron_type_authored} and {@code graphitron_type_minted}, each from its rule,
     * and the fields, arguments and enum values from their sets. The supertypes are derived from the
     * staged rows rather than stated again: {@code graphitron_type} from its two subtypes, and
     * {@code graphitron_element} from every level, a coordinate taking the origin its level states, so
     * a rewritten carrier, an authored element and a minted field, is MINTED.
     *
     * <p>Then the stale rows go, leaf to root, each level only in this stage's own slice: the
     * arguments, the enum values and the fields the stages lack, and those of a type that goes; the
     * types of origin {@code AUTHORED} or {@code MINTED} the stage lacks by name, kind and origin, so
     * a changed kind or origin is a delete and an insert; the elements of those two origins it lacks
     * by coordinate. The type subtypes go with their type by the cascade. A name this stage now
     * states that the federation vocabulary held, an author declaring it, is the one row of another
     * origin it deletes: the vocabulary's own stage stands down on that name in the same reading.
     *
     * <p>Then the stages are merged root to leaf, the element, the type, its subtypes, the field, the
     * argument and the enum value, each row inserted where it is new and updated only where a column
     * the stage states differs. An element's kind and origin update in place, nothing keying into it
     * by either but its type, which a changed origin has already deleted.
     */
    private static void schema(DSLContext dsl, String graphName) {
        RuleText.fill(dsl, GRAPHITRON_TYPE_AUTHORED, TYPE_KEY, TYPE_AUTHORED_STAGE, GATHERER, STAGE,
            "graphitron_type_authored_rule", graphName);
        RuleText.fill(dsl, GRAPHITRON_TYPE_MINTED, TYPE_KEY, TYPE_COLUMNS, GATHERER, STAGE,
            "graphitron_type_minted_rule", graphName);
        stageTypes(dsl);
        stageFields(dsl, graphName);
        stageArguments(dsl, graphName);
        stageEnumValues(dsl, graphName);
        stageElements(dsl);

        var t = GRAPHITRON_TYPE;
        var stated = selectOne().from(RuleText.staged(t).as("k"))
            .where(at("k", t.GRAPH_NAME).eq(t.GRAPH_NAME), at("k", t.TYPE_NAME).eq(t.TYPE_NAME));
        var owned = t.ORIGIN.in(AUTHORED, MINTED).or(exists(stated));
        var gone = dsl.select(t.TYPE_NAME).from(t)
            .where(t.GRAPH_NAME.eq(graphName), owned)
            .andNotExists(selectOne().from(RuleText.staged(t).as("s"))
                .where(RuleText.sameRow(TYPE_IDENTITY, t, "s")))
            .fetchSet(t.TYPE_NAME);
        if (!gone.isEmpty()) {
            dsl.deleteFrom(GRAPHITRON_ARGUMENT)
                .where(GRAPHITRON_ARGUMENT.GRAPH_NAME.eq(graphName), GRAPHITRON_ARGUMENT.TYPE_NAME.in(gone))
                .execute();
        }
        RuleText.prune(dsl, GRAPHITRON_ARGUMENT, ARGUMENT_KEY, noCondition(), graphName);
        if (!gone.isEmpty()) {
            dsl.deleteFrom(GRAPHITRON_ENUM_VALUE)
                .where(GRAPHITRON_ENUM_VALUE.GRAPH_NAME.eq(graphName), GRAPHITRON_ENUM_VALUE.TYPE_NAME.in(gone))
                .execute();
        }
        RuleText.prune(dsl, GRAPHITRON_ENUM_VALUE, ENUM_VALUE_KEY, noCondition(), graphName);
        if (!gone.isEmpty()) {
            dsl.deleteFrom(GRAPHITRON_FIELD)
                .where(GRAPHITRON_FIELD.GRAPH_NAME.eq(graphName), GRAPHITRON_FIELD.TYPE_NAME.in(gone))
                .execute();
        }
        RuleText.prune(dsl, GRAPHITRON_FIELD, FIELD_KEY, noCondition(), graphName);
        RuleText.prune(dsl, t, TYPE_IDENTITY, owned, graphName);
        RuleText.prune(dsl, GRAPHITRON_ELEMENT, ELEMENT_KEY, GRAPHITRON_ELEMENT.ORIGIN.in(AUTHORED, MINTED),
            graphName);

        RuleText.merge(dsl, GRAPHITRON_ELEMENT, ELEMENT_KEY, ELEMENT_KEY, ELEMENT_COLUMNS, graphName);
        RuleText.merge(dsl, t, TYPE_KEY, TYPE_IDENTITY, TYPE_COLUMNS, graphName);
        RuleText.merge(dsl, GRAPHITRON_TYPE_AUTHORED, TYPE_AUTHORED_KEY, TYPE_AUTHORED_COLUMNS,
            TYPE_AUTHORED_COLUMNS, graphName);
        RuleText.merge(dsl, GRAPHITRON_TYPE_MINTED, TYPE_MINTED_KEY, TYPE_MINTED_COLUMNS, TYPE_MINTED_COLUMNS,
            graphName);
        RuleText.merge(dsl, GRAPHITRON_FIELD, FIELD_KEY, FIELD_KEY, FIELD_COLUMNS, graphName);
        RuleText.merge(dsl, GRAPHITRON_ARGUMENT, ARGUMENT_KEY, ARGUMENT_KEY, ARGUMENT_COLUMNS, graphName);
        RuleText.merge(dsl, GRAPHITRON_ENUM_VALUE, ENUM_VALUE_KEY, ENUM_VALUE_KEY, ENUM_VALUE_COLUMNS, graphName);
    }

    /** {@code column} of the stage table read under {@code alias}, by name. */
    private static <T> Field<T> at(String alias, Field<T> column) {
        return field(name(alias, column.getName()), column.getDataType());
    }

    /**
     * The type grain, derived from its two staged subtypes: the authored set excludes nothing, which
     * is the minting rule showing up as absence, no arm of the type mint replacing, so an author's
     * declaration always survives. The authored description takes its file's note here.
     */
    private static void stageTypes(DSLContext dsl) {
        var t = GRAPHITRON_TYPE;
        var a = RuleText.staged(GRAPHITRON_TYPE_AUTHORED).as("a");
        var m = RuleText.staged(GRAPHITRON_TYPE_MINTED).as("m");
        RuleText.fill(dsl, t, TYPE_KEY, TYPE_COLUMNS, dsl
            .select(at("a", t.GRAPH_NAME), at("a", t.TYPE_NAME), at("a", t.ORIGIN), at("a", t.KIND),
                mintedDescription(at("a", t.DESCRIPTION), at("a", NOTE)))
            .from(a)
            .unionAll(dsl
                .select(at("m", t.GRAPH_NAME), at("m", t.TYPE_NAME), at("m", t.ORIGIN), at("m", t.KIND),
                    at("m", t.DESCRIPTION))
                .from(m)));
    }

    /**
     * The element grain, derived from every staged level: a coordinate is an element because a type,
     * a field, an argument or an enum value stands at it, of the origin its level states. A field is
     * an input field where its type is an input object.
     *
     * <p>{@code UNION ALL} rather than {@code UNION}: the levels' coordinate grammars are disjoint, so
     * deduplicating across them would pay on every capture for a question the spelling settles.
     */
    private static void stageElements(DSLContext dsl) {
        var e = GRAPHITRON_ELEMENT;
        var t = GRAPHITRON_TYPE;
        var f = GRAPHITRON_FIELD;
        var arg = GRAPHITRON_ARGUMENT;
        var v = GRAPHITRON_ENUM_VALUE;
        RuleText.fill(dsl, e, ELEMENT_KEY, ELEMENT_COLUMNS, dsl
            .select(at("t", t.GRAPH_NAME), at("t", t.TYPE_NAME), inline("NAMED_TYPE"), at("t", t.ORIGIN))
            .from(RuleText.staged(t).as("t"))
            .unionAll(dsl
                .select(at("f", f.GRAPH_NAME),
                    at("f", f.TYPE_NAME).concat(inline(".")).concat(at("f", f.FIELD_NAME)),
                    when(at("d", t.KIND).eq(inline("INPUT_OBJECT")), inline("INPUT_FIELD"))
                        .otherwise(inline("FIELD")),
                    at("f", e.ORIGIN))
                .from(RuleText.staged(f).as("f"))
                .leftJoin(RuleText.staged(t).as("d"))
                .on(at("d", t.GRAPH_NAME).eq(at("f", f.GRAPH_NAME)), at("d", t.TYPE_NAME).eq(at("f", f.TYPE_NAME))))
            .unionAll(dsl
                .select(at("a", arg.GRAPH_NAME),
                    at("a", arg.TYPE_NAME).concat(inline(".")).concat(at("a", arg.FIELD_NAME))
                        .concat(inline("(")).concat(at("a", arg.ARGUMENT_NAME)).concat(inline(":)")),
                    inline("FIELD_ARGUMENT"), at("a", e.ORIGIN))
                .from(RuleText.staged(arg).as("a")))
            .unionAll(dsl
                .select(at("v", v.GRAPH_NAME),
                    at("v", v.TYPE_NAME).concat(inline(".")).concat(at("v", v.VALUE_NAME)),
                    inline("ENUM_VALUE"), at("v", e.ORIGIN))
                .from(RuleText.staged(v).as("v"))));
    }

    /**
     * The field grain, and the one where the two sets are not simply authored and the rest.
     *
     * <p>A rewritten carrier is in the minted set and out of the authored one, which is what
     * {@code REPLACE} buys and the only grain that spends it. So this is the only place the
     * transcription and the expansion disagree about a coordinate: {@code Query.films} is an authored
     * element and a minted field. The field level decides, its element staged from this stage as
     * {@code MINTED}.
     */
    private static void stageFields(DSLContext dsl, String graphName) {
        var authored = GRAPHITRON_FIELD_AUTHORED;
        var minted = GRAPHITRON_FIELD_MINTED;
        // The name a field reads by: what its first @field application wrote, else its own name.
        // Joined in each arm, on the field's key, rather than read per row.
        var fa = GRAPHQL_DIRECTIVE_APPLICATION;
        var fe = GRAPHQL_FIELD_ELEMENT;
        var be = GRAPHITRON_AST_BINDING_ENTRY;
        var b = dsl.select(fe.GRAPH_NAME, fe.TYPE_NAME, fe.FIELD_NAME, be.NAME_REF)
            .from(fa)
            .join(fe).on(fe.GRAPH_NAME.eq(fa.GRAPH_NAME), fe.COORDINATE.eq(fa.COORDINATE))
            .join(be).on(be.GRAPH_NAME.eq(fa.GRAPH_NAME), be.SOURCE_NAME.eq(fa.SOURCE_NAME),
                be.SOURCE_LINE.eq(fa.SOURCE_LINE), be.SOURCE_COLUMN.eq(fa.SOURCE_COLUMN))
            .where(fa.GRAPH_NAME.eq(graphName), fa.DIRECTIVE_NAME.eq("field"), fa.ORDINAL.eq(0))
            .asTable("binding");
        var bGraph = b.field(fe.GRAPH_NAME);
        var bType = b.field(fe.TYPE_NAME);
        var bField = b.field(fe.FIELD_NAME);
        var bName = b.field(be.NAME_REF);
        RuleText.fill(dsl, GRAPHITRON_FIELD, FIELD_KEY, FIELD_STAGE, dsl
            .select(authored.GRAPH_NAME, authored.TYPE_NAME, authored.FIELD_NAME, inline(AUTHORED),
                authored.ORDINAL, authored.TYPE_SDL, authored.NAMED_TYPE,
                authored.NON_NULL, authored.LIST_DEPTH, authored.ITEM_NON_NULL,
                authored.DEFAULT_VALUE_SDL, mintedDescription(authored.DESCRIPTION, authored.NOTE),
                coalesce(bName, authored.FIELD_NAME))
            .from(authored)
            .leftJoin(b).on(bGraph.eq(authored.GRAPH_NAME),
                bType.eq(authored.TYPE_NAME), bField.eq(authored.FIELD_NAME))
            .where(authored.GRAPH_NAME.eq(graphName))
            .unionAll(dsl
                .select(minted.GRAPH_NAME, minted.TYPE_NAME, minted.FIELD_NAME, inline(MINTED),
                    minted.ORDINAL, minted.TYPE_SDL, minted.NAMED_TYPE,
                    minted.NON_NULL, minted.LIST_DEPTH, minted.ITEM_NON_NULL,
                    minted.DEFAULT_VALUE_SDL, mintedDescription(minted.DESCRIPTION, minted.NOTE),
                    coalesce(bName, minted.FIELD_NAME))
                .from(minted)
                .leftJoin(b).on(bGraph.eq(minted.GRAPH_NAME),
                    bType.eq(minted.TYPE_NAME), bField.eq(minted.FIELD_NAME))
                .where(minted.GRAPH_NAME.eq(graphName))));
    }

    /**
     * The description the generator emits for an authored element: the author's, with the note its
     * file configures appended after a blank line, or the note alone where the author wrote none,
     * both with the whitespace around them stripped. Composed here rather than in the sets, which
     * would have to build the blank line in a view, and H2 folds that into a literal no definition
     * walk parses.
     */
    private static Field<String> mintedDescription(Field<String> description, Field<String> note) {
        return when(note.isNull(), description)
            .when(description.isNull().or(description.eq("")), stripped(note))
            .otherwise(stripped(description).concat(val("\n\n")).concat(stripped(note)));
    }

    private static Field<String> stripped(Field<String> text) {
        return regexpReplaceAll(text, "^\\s+|\\s+$", "");
    }

    /** The enum value grain, one authored set and nothing minted, on the type grain's terms. */
    private static void stageEnumValues(DSLContext dsl, String graphName) {
        var authored = GRAPHITRON_ENUM_VALUE_AUTHORED;
        RuleText.fill(dsl, GRAPHITRON_ENUM_VALUE, ENUM_VALUE_KEY, ENUM_VALUE_STAGE, dsl
            .select(authored.GRAPH_NAME, authored.TYPE_NAME, authored.VALUE_NAME, inline(AUTHORED),
                authored.ORDINAL, mintedDescription(authored.DESCRIPTION, authored.NOTE),
                authored.RUNTIME_NAME)
            .from(authored)
            .where(authored.GRAPH_NAME.eq(graphName)));
    }

    /** The argument grain, on the two above's terms and with the type grain's empty exclusion. */
    private static void stageArguments(DSLContext dsl, String graphName) {
        var authored = GRAPHITRON_ARGUMENT_AUTHORED;
        var minted = GRAPHITRON_ARGUMENT_MINTED;
        RuleText.fill(dsl, GRAPHITRON_ARGUMENT, ARGUMENT_KEY, ARGUMENT_STAGE, dsl
            .select(authored.GRAPH_NAME, authored.TYPE_NAME, authored.FIELD_NAME,
                authored.ARGUMENT_NAME, inline(AUTHORED), authored.ORDINAL,
                authored.TYPE_SDL, authored.NAMED_TYPE, authored.NON_NULL, authored.LIST_DEPTH,
                authored.ITEM_NON_NULL, authored.DEFAULT_VALUE_SDL,
                mintedDescription(authored.DESCRIPTION, authored.NOTE))
            .from(authored)
            .where(authored.GRAPH_NAME.eq(graphName))
            .unionAll(dsl
                .select(minted.GRAPH_NAME, minted.TYPE_NAME, minted.FIELD_NAME,
                    minted.ARGUMENT_NAME, inline(MINTED), minted.ORDINAL,
                    minted.TYPE_SDL, minted.NAMED_TYPE, minted.NON_NULL, minted.LIST_DEPTH,
                    minted.ITEM_NON_NULL, minted.DEFAULT_VALUE_SDL, minted.DESCRIPTION)
                .from(minted)
                .where(minted.GRAPH_NAME.eq(graphName))));
    }
}
