package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.derive.EntryDefects;
import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.stream.Stream;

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
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_ARRIVAL_RULE;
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
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ELEMENT_AUTHORED;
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
 * supertype later, written and swept by their own stage.
 *
 * <p>A phase rather than a stage beside the expansion, on the shape the other gatherers already
 * have: each transcribes, then anchors what it transcribed, the anchoring living in a class of its
 * own beside the transcription and reached through the gatherer's own {@code anchor}. Half the
 * input here is the authored transcription and that does not make it the transcription's: the
 * emitted population exists because expansion adds coordinates no document declares, and without
 * the mint these relations would be a copy of the {@code graphql_} anchors under another name.
 *
 * <p>The anchor is the union of named sets, one view per population, so what a set holds and what
 * admits it are readable without reading the others. It also owns its own lifetime: every row
 * carries the reading that wrote it, and the phase ends by dropping this graph's coordinates
 * carrying any other instant, children first. A relation whose lifetime is a property of whatever
 * pass runs around it cannot move to another pass.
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
        elements(dsl, graphName, touchedAt);
        changedKinds(dsl, graphName);
        types(dsl, graphName);
        fields(dsl, graphName);
        arguments(dsl, graphName);
        enumValues(dsl, graphName);
        sweep(dsl, graphName, touchedAt);
        // After the sweep, so the sets join only the coordinates this reading kept.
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
        var r = GRAPHITRON_TYPE_ARRIVAL_RULE;
        Condition same = r.GRAPH_NAME.eq(t.GRAPH_NAME).and(r.TYPE_NAME.eq(t.TYPE_NAME))
            .and(r.TYPE_KIND.eq(t.TYPE_KIND)).and(r.ARRIVAL_KIND.eq(t.ARRIVAL_KIND))
            .and(r.ARRIVAL_CLASS.isNotDistinctFrom(t.ARRIVAL_CLASS));
        dsl.update(t)
            .set(t.TOUCHED_AT, touchedAt)
            .where(t.GRAPH_NAME.eq(graphName))
            .and(exists(selectOne().from(r).where(same)))
            .execute();
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graphName))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
        dsl.insertInto(t, t.GRAPH_NAME, t.TYPE_NAME, t.TYPE_KIND, t.ARRIVAL_KIND, t.ARRIVAL_CLASS, t.TOUCHED_AT)
            .select(select(r.GRAPH_NAME, r.TYPE_NAME, r.TYPE_KIND, r.ARRIVAL_KIND, r.ARRIVAL_CLASS,
                    val(touchedAt, t.TOUCHED_AT))
                .from(r)
                .where(r.GRAPH_NAME.eq(graphName))
                .andNotExists(selectOne().from(t).where(same)))
            .execute();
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
     * The directive grain, on {@link #elements}' terms: three sets, what a document states, what the
     * configuration applies and what a macro adds, unioned into the anchor and then their arguments
     * the same way.
     *
     * <p>Marked and swept as the element grains are: every row the reading derives is upserted with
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
     * Drops the anchors this reading did not rewrite, which are the elements the corpus stopped
     * emitting.
     *
     * <p>Children before the supertype, because the four subtypes key into it and a delete in the
     * other order would be refused. They need no stamp of their own: a subtype row exists exactly
     * when its supertype row does, so the supertype's is the whole of the question, and the upserts
     * above rewrite every row they keep.
     *
     * <p>This is the lifecycle the walk's clear used to stand in for: an element this reading
     * stopped deriving goes here, and its directive applications go with it through their cascade.
     */
    private static void sweep(DSLContext dsl, String graphName, LocalDateTime touchedAt) {
        // The federation vocabulary's types are its own stage's to mark and sweep.
        var owned = GRAPHITRON_TYPE.as("owned");
        var stale = dsl.select(GRAPHITRON_ELEMENT.COORDINATE)
            .from(GRAPHITRON_ELEMENT)
            .where(GRAPHITRON_ELEMENT.GRAPH_NAME.eq(graphName))
            .and(GRAPHITRON_ELEMENT.TOUCHED_AT.ne(touchedAt))
            .andNotExists(selectOne().from(owned)
                .where(owned.GRAPH_NAME.eq(GRAPHITRON_ELEMENT.GRAPH_NAME),
                    owned.COORDINATE.eq(GRAPHITRON_ELEMENT.COORDINATE), owned.ORIGIN.eq("FEDERATION")))
            .fetchSet(GRAPHITRON_ELEMENT.COORDINATE);
        if (stale.isEmpty()) {
            return;
        }
        dsl.deleteFrom(GRAPHITRON_ARGUMENT)
            .where(GRAPHITRON_ARGUMENT.GRAPH_NAME.eq(graphName))
            .and(GRAPHITRON_ARGUMENT.COORDINATE.in(stale)).execute();
        dsl.deleteFrom(GRAPHITRON_ENUM_VALUE)
            .where(GRAPHITRON_ENUM_VALUE.GRAPH_NAME.eq(graphName))
            .and(GRAPHITRON_ENUM_VALUE.COORDINATE.in(stale)).execute();
        dsl.deleteFrom(GRAPHITRON_FIELD)
            .where(GRAPHITRON_FIELD.GRAPH_NAME.eq(graphName))
            .and(GRAPHITRON_FIELD.COORDINATE.in(stale)).execute();
        dsl.deleteFrom(GRAPHITRON_TYPE)
            .where(GRAPHITRON_TYPE.GRAPH_NAME.eq(graphName))
            .and(GRAPHITRON_TYPE.COORDINATE.in(stale)).execute();
        dsl.deleteFrom(GRAPHITRON_ELEMENT)
            .where(GRAPHITRON_ELEMENT.GRAPH_NAME.eq(graphName))
            .and(GRAPHITRON_ELEMENT.COORDINATE.in(stale)).execute();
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
     * One stored relation written from its rule: every row the rule answers for the graph upserted
     * with the reading's instant, the columns outside the key brought up to date, and the graph's
     * rows carrying another instant swept. {@code columns} are the target's the rule states, every
     * one but the mark and the columns the database generates, named on both sides: the rule's text
     * runs as a derived table under {@link RuleText#ALIAS}, its columns read through the target
     * aliased to it.
     */
    private static void store(DSLContext dsl, String graphName, LocalDateTime touchedAt,
                              Table<?> target, String rule, Field<?>... columns) {
        Field<String> graph = target.field("GRAPH_NAME", String.class);
        Field<LocalDateTime> touched = target.field("TOUCHED_AT", LocalDateTime.class);
        var key = target.getPrimaryKey().getFields();
        var r = target.as(RuleText.ALIAS);
        var selected = new ArrayList<Field<?>>();
        for (Field<?> column : columns) {
            selected.add(r.field(column));
        }
        selected.add(val(touchedAt, touched));
        var all = new ArrayList<Field<?>>(Arrays.asList(columns));
        all.add(touched);
        var updates = new LinkedHashMap<Field<?>, Field<?>>();
        Stream.concat(Arrays.stream(columns).filter(c -> !key.contains(c)), Stream.of(touched))
            .forEach(c -> updates.put(c, excluded(c)));
        dsl.insertInto(target)
            .columns(all)
            .select(dsl.select(selected)
                .from(RuleText.table(GATHERER, STAGE, rule))
                .where(r.field(graph).eq(graphName)))
            // Matching on the primary key alone: a target with a unique key beside it would
            // otherwise match on either, scanning every graph's rows.
            .onConflict(key)
            .doUpdate()
            .set(updates)
            .execute();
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

    // ---------------------------------------------------------------- the fills

    /**
     * The anchor is the union of its sets, and nothing else.
     *
     * <p>Each set is a view naming what it contains, so what a population holds and what admits it
     * are readable without reading the other three. The minted ones are the type, field and argument
     * sets, read at their coordinates with the kind each stands for; a rewritten carrier is the one
     * minted field the authored set holds instead. This was four arms of one statement with two
     * precedence rules interleaved through them, and the legality of each arm lived in Java
     * predicates rather than anywhere a reader of the schema could find it.
     *
     * <p>{@code UNION ALL} rather than {@code UNION}: the sets are disjoint by construction, every
     * minted set excluding the coordinates the transcription anchors, which is the whole of what
     * the authored set holds, and no two minted sets sharing a coordinate grammar. Deduplicating
     * across them would pay on every capture for a question each view has already settled.
     *
     * <p>What is left here is the instant and the upsert. A coordinate already anchored takes this
     * reading's stamp and provenance, a new one is inserted beside it, and {@link #sweep} removes
     * what this reading did not write.
     *
     * <p>Each arm names its own view's columns rather than looking them up by string. One helper
     * taking a table would have been shorter; it would also return null for a column whose name it
     * got wrong, and produce a union that compiles and is silently missing a set.
     */
    private static void elements(DSLContext dsl, String graphName, LocalDateTime touchedAt) {
        var authored = GRAPHITRON_ELEMENT_AUTHORED;
        var mintedType = GRAPHITRON_TYPE_MINTED;
        var mintedField = GRAPHITRON_FIELD_MINTED;
        var mintedArgument = GRAPHITRON_ARGUMENT_MINTED;
        dsl.insertInto(GRAPHITRON_ELEMENT)
            .columns(GRAPHITRON_ELEMENT.GRAPH_NAME, GRAPHITRON_ELEMENT.COORDINATE,
                GRAPHITRON_ELEMENT.ELEMENT_KIND, GRAPHITRON_ELEMENT.TOUCHED_AT)
            .select(dsl
                .select(authored.GRAPH_NAME, authored.COORDINATE, authored.ELEMENT_KIND,
                    val(touchedAt))
                .from(authored)
                .where(authored.GRAPH_NAME.eq(graphName))
                .unionAll(dsl
                    .select(mintedType.GRAPH_NAME, mintedType.COORDINATE,
                        inline("NAMED_TYPE"), val(touchedAt))
                    .from(mintedType)
                    .where(mintedType.GRAPH_NAME.eq(graphName)))
                // A rewritten carrier is an authored element and a minted field at once: the
                // transcription already anchors its coordinate, so the authored set holds it.
                .unionAll(dsl
                    .select(mintedField.GRAPH_NAME, mintedField.COORDINATE,
                        inline("FIELD"), val(touchedAt))
                    .from(mintedField)
                    .where(mintedField.GRAPH_NAME.eq(graphName))
                    .and(mintedField.REWRITE.isFalse()))
                .unionAll(dsl
                    .select(mintedArgument.GRAPH_NAME, mintedArgument.COORDINATE,
                        inline("FIELD_ARGUMENT"), val(touchedAt))
                    .from(mintedArgument)
                    .where(mintedArgument.GRAPH_NAME.eq(graphName))))
            .onDuplicateKeyUpdate()
            .set(GRAPHITRON_ELEMENT.ELEMENT_KIND, excluded(GRAPHITRON_ELEMENT.ELEMENT_KIND))
            .set(GRAPHITRON_ELEMENT.TOUCHED_AT, excluded(GRAPHITRON_ELEMENT.TOUCHED_AT))
            .execute();
    }

    /**
     * The type grain, on {@link #elements}' terms: two named sets and a union over them.
     *
     * <p>The authored set excludes nothing. That is the minting rule showing up as absence: no arm of
     * the type mint replaces, so an author's declaration always survives, and a view saying so with
     * an exclusion that excludes nothing would read as though something could.
     */
    private static void types(DSLContext dsl, String graphName) {
        var authored = GRAPHITRON_TYPE_AUTHORED;
        var minted = GRAPHITRON_TYPE_MINTED;
        dsl.insertInto(GRAPHITRON_TYPE)
            .columns(GRAPHITRON_TYPE.GRAPH_NAME, GRAPHITRON_TYPE.TYPE_NAME,
                GRAPHITRON_TYPE.KIND, GRAPHITRON_TYPE.ORIGIN, GRAPHITRON_TYPE.DESCRIPTION)
            .select(dsl
                .select(authored.GRAPH_NAME, authored.TYPE_NAME,
                    authored.KIND, inline("AUTHORED"), mintedDescription(authored.DESCRIPTION, authored.NOTE))
                .from(authored)
                .where(authored.GRAPH_NAME.eq(graphName))
                .unionAll(dsl
                    .select(minted.GRAPH_NAME, minted.TYPE_NAME,
                        minted.KIND, inline("MINTED"), minted.DESCRIPTION)
                    .from(minted)
                    .where(minted.GRAPH_NAME.eq(graphName))))
            .onConflict(GRAPHITRON_TYPE.GRAPH_NAME, GRAPHITRON_TYPE.TYPE_NAME)
            .doUpdate()
            .set(GRAPHITRON_TYPE.ORIGIN, excluded(GRAPHITRON_TYPE.ORIGIN))
            .set(GRAPHITRON_TYPE.DESCRIPTION, excluded(GRAPHITRON_TYPE.DESCRIPTION))
            .execute();
    }

    /**
     * Deletes each type this reading writes with another kind than the stored row's, with its fields'
     * arguments, its fields and its enum values, so the types below write it afresh: a kind is part
     * of what a type is, and a table or a node keyed to the old kind goes by the cascade rather than
     * standing under a kind it was never written for.
     */
    private static void changedKinds(DSLContext dsl, String graphName) {
        var authored = GRAPHITRON_TYPE_AUTHORED;
        var minted = GRAPHITRON_TYPE_MINTED;
        var t = GRAPHITRON_TYPE;
        var changed = dsl.select(t.TYPE_NAME)
            .from(t)
            .where(t.GRAPH_NAME.eq(graphName))
            .and(exists(selectOne().from(authored)
                    .where(authored.GRAPH_NAME.eq(t.GRAPH_NAME), authored.TYPE_NAME.eq(t.TYPE_NAME),
                        authored.KIND.ne(t.KIND)))
                .or(exists(selectOne().from(minted)
                    .where(minted.GRAPH_NAME.eq(t.GRAPH_NAME), minted.TYPE_NAME.eq(t.TYPE_NAME),
                        minted.KIND.ne(t.KIND)))))
            .fetchSet(t.TYPE_NAME);
        if (changed.isEmpty()) {
            return;
        }
        dsl.deleteFrom(GRAPHITRON_ARGUMENT)
            .where(GRAPHITRON_ARGUMENT.GRAPH_NAME.eq(graphName))
            .and(GRAPHITRON_ARGUMENT.TYPE_NAME.in(changed)).execute();
        dsl.deleteFrom(GRAPHITRON_FIELD)
            .where(GRAPHITRON_FIELD.GRAPH_NAME.eq(graphName))
            .and(GRAPHITRON_FIELD.TYPE_NAME.in(changed)).execute();
        dsl.deleteFrom(GRAPHITRON_ENUM_VALUE)
            .where(GRAPHITRON_ENUM_VALUE.GRAPH_NAME.eq(graphName))
            .and(GRAPHITRON_ENUM_VALUE.TYPE_NAME.in(changed)).execute();
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graphName))
            .and(t.TYPE_NAME.in(changed)).execute();
    }

    /**
     * The field grain, and the one where the two sets are not simply authored and the rest.
     *
     * <p>A rewritten carrier is in the minted set and out of the authored one, which is what
     * {@code REPLACE} buys and the only grain that spends it. So this is the only place the part
     * sets and the element sets disagree about a coordinate: {@code Query.films} is an authored
     * element and a minted field. The disagreement is why the two families are stated separately
     * rather than one being derived from the other, which would be right five times and silently
     * wrong here.
     */
    private static void fields(DSLContext dsl, String graphName) {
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
        dsl.insertInto(GRAPHITRON_FIELD)
            .columns(GRAPHITRON_FIELD.GRAPH_NAME, GRAPHITRON_FIELD.TYPE_NAME,
                GRAPHITRON_FIELD.FIELD_NAME, GRAPHITRON_FIELD.ORDINAL,
                GRAPHITRON_FIELD.TYPE_SDL, GRAPHITRON_FIELD.NAMED_TYPE, GRAPHITRON_FIELD.NON_NULL,
                GRAPHITRON_FIELD.LIST_DEPTH, GRAPHITRON_FIELD.ITEM_NON_NULL,
                GRAPHITRON_FIELD.DEFAULT_VALUE_SDL, GRAPHITRON_FIELD.DESCRIPTION,
                GRAPHITRON_FIELD.BOUND_NAME)
            .select(dsl
                .select(authored.GRAPH_NAME, authored.TYPE_NAME, authored.FIELD_NAME,
                    authored.ORDINAL, authored.TYPE_SDL, authored.NAMED_TYPE,
                    authored.NON_NULL, authored.LIST_DEPTH, authored.ITEM_NON_NULL,
                    authored.DEFAULT_VALUE_SDL, mintedDescription(authored.DESCRIPTION, authored.NOTE),
                    coalesce(bName, authored.FIELD_NAME))
                .from(authored)
                .leftJoin(b).on(bGraph.eq(authored.GRAPH_NAME),
                    bType.eq(authored.TYPE_NAME), bField.eq(authored.FIELD_NAME))
                .where(authored.GRAPH_NAME.eq(graphName))
                .unionAll(dsl
                    .select(minted.GRAPH_NAME, minted.TYPE_NAME, minted.FIELD_NAME,
                        minted.ORDINAL, minted.TYPE_SDL, minted.NAMED_TYPE,
                        minted.NON_NULL, minted.LIST_DEPTH, minted.ITEM_NON_NULL,
                        minted.DEFAULT_VALUE_SDL, mintedDescription(minted.DESCRIPTION, minted.NOTE),
                        coalesce(bName, minted.FIELD_NAME))
                    .from(minted)
                    .leftJoin(b).on(bGraph.eq(minted.GRAPH_NAME),
                        bType.eq(minted.TYPE_NAME), bField.eq(minted.FIELD_NAME))
                    .where(minted.GRAPH_NAME.eq(graphName))))
            // On the key, not onDuplicateKeyUpdate: with the UNIQUE coordinate beside the key jOOQ
            // renders H2's MERGE ON as key-or-coordinate, which no index serves. The coordinate is
            // generated from the key, so the coordinate arm can never match alone.
            .onConflict(GRAPHITRON_FIELD.GRAPH_NAME, GRAPHITRON_FIELD.TYPE_NAME,
                GRAPHITRON_FIELD.FIELD_NAME)
            .doUpdate()
            .set(GRAPHITRON_FIELD.ORDINAL, excluded(GRAPHITRON_FIELD.ORDINAL))
            .set(GRAPHITRON_FIELD.TYPE_SDL, excluded(GRAPHITRON_FIELD.TYPE_SDL))
            .set(GRAPHITRON_FIELD.NAMED_TYPE, excluded(GRAPHITRON_FIELD.NAMED_TYPE))
            .set(GRAPHITRON_FIELD.NON_NULL, excluded(GRAPHITRON_FIELD.NON_NULL))
            .set(GRAPHITRON_FIELD.LIST_DEPTH, excluded(GRAPHITRON_FIELD.LIST_DEPTH))
            .set(GRAPHITRON_FIELD.ITEM_NON_NULL, excluded(GRAPHITRON_FIELD.ITEM_NON_NULL))
            .set(GRAPHITRON_FIELD.DEFAULT_VALUE_SDL, excluded(GRAPHITRON_FIELD.DEFAULT_VALUE_SDL))
            .set(GRAPHITRON_FIELD.DESCRIPTION, excluded(GRAPHITRON_FIELD.DESCRIPTION))
            .set(GRAPHITRON_FIELD.BOUND_NAME, excluded(GRAPHITRON_FIELD.BOUND_NAME))
            .execute();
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
    private static void enumValues(DSLContext dsl, String graphName) {
        var authored = GRAPHITRON_ENUM_VALUE_AUTHORED;
        var t = GRAPHITRON_ENUM_VALUE;
        dsl.insertInto(t)
            .columns(t.GRAPH_NAME, t.TYPE_NAME, t.VALUE_NAME, t.ORDINAL, t.DESCRIPTION, t.RUNTIME_NAME)
            .select(dsl
                .select(authored.GRAPH_NAME, authored.TYPE_NAME, authored.VALUE_NAME,
                    authored.ORDINAL, mintedDescription(authored.DESCRIPTION, authored.NOTE),
                    authored.RUNTIME_NAME)
                .from(authored)
                .where(authored.GRAPH_NAME.eq(graphName)))
            .onConflict(t.GRAPH_NAME, t.TYPE_NAME, t.VALUE_NAME)
            .doUpdate()
            .set(t.ORDINAL, excluded(t.ORDINAL))
            .set(t.DESCRIPTION, excluded(t.DESCRIPTION))
            .set(t.RUNTIME_NAME, excluded(t.RUNTIME_NAME))
            .execute();
    }

    /** The argument grain, on the two above's terms and with the type grain's empty exclusion. */
    private static void arguments(DSLContext dsl, String graphName) {
        var authored = GRAPHITRON_ARGUMENT_AUTHORED;
        var minted = GRAPHITRON_ARGUMENT_MINTED;
        dsl.insertInto(GRAPHITRON_ARGUMENT)
            .columns(GRAPHITRON_ARGUMENT.GRAPH_NAME, GRAPHITRON_ARGUMENT.TYPE_NAME,
                GRAPHITRON_ARGUMENT.FIELD_NAME, GRAPHITRON_ARGUMENT.ARGUMENT_NAME,
                GRAPHITRON_ARGUMENT.ORDINAL,
                GRAPHITRON_ARGUMENT.TYPE_SDL, GRAPHITRON_ARGUMENT.NAMED_TYPE,
                GRAPHITRON_ARGUMENT.NON_NULL, GRAPHITRON_ARGUMENT.LIST_DEPTH,
                GRAPHITRON_ARGUMENT.ITEM_NON_NULL, GRAPHITRON_ARGUMENT.DEFAULT_VALUE_SDL,
                GRAPHITRON_ARGUMENT.DESCRIPTION)
            .select(dsl
                .select(authored.GRAPH_NAME, authored.TYPE_NAME, authored.FIELD_NAME,
                    authored.ARGUMENT_NAME, authored.ORDINAL,
                    authored.TYPE_SDL, authored.NAMED_TYPE, authored.NON_NULL, authored.LIST_DEPTH,
                    authored.ITEM_NON_NULL, authored.DEFAULT_VALUE_SDL,
                    mintedDescription(authored.DESCRIPTION, authored.NOTE))
                .from(authored)
                .where(authored.GRAPH_NAME.eq(graphName))
                .unionAll(dsl
                    .select(minted.GRAPH_NAME, minted.TYPE_NAME, minted.FIELD_NAME,
                        minted.ARGUMENT_NAME, minted.ORDINAL,
                        minted.TYPE_SDL, minted.NAMED_TYPE, minted.NON_NULL, minted.LIST_DEPTH,
                        minted.ITEM_NON_NULL, minted.DEFAULT_VALUE_SDL, minted.DESCRIPTION)
                    .from(minted)
                    .where(minted.GRAPH_NAME.eq(graphName))))
            // On the key, for the field grain's reason above.
            .onConflict(GRAPHITRON_ARGUMENT.GRAPH_NAME, GRAPHITRON_ARGUMENT.TYPE_NAME,
                GRAPHITRON_ARGUMENT.FIELD_NAME, GRAPHITRON_ARGUMENT.ARGUMENT_NAME)
            .doUpdate()
            .set(GRAPHITRON_ARGUMENT.ORDINAL, excluded(GRAPHITRON_ARGUMENT.ORDINAL))
            .set(GRAPHITRON_ARGUMENT.TYPE_SDL, excluded(GRAPHITRON_ARGUMENT.TYPE_SDL))
            .set(GRAPHITRON_ARGUMENT.NAMED_TYPE, excluded(GRAPHITRON_ARGUMENT.NAMED_TYPE))
            .set(GRAPHITRON_ARGUMENT.NON_NULL, excluded(GRAPHITRON_ARGUMENT.NON_NULL))
            .set(GRAPHITRON_ARGUMENT.LIST_DEPTH, excluded(GRAPHITRON_ARGUMENT.LIST_DEPTH))
            .set(GRAPHITRON_ARGUMENT.ITEM_NON_NULL, excluded(GRAPHITRON_ARGUMENT.ITEM_NON_NULL))
            .set(GRAPHITRON_ARGUMENT.DEFAULT_VALUE_SDL,
                excluded(GRAPHITRON_ARGUMENT.DEFAULT_VALUE_SDL))
            .set(GRAPHITRON_ARGUMENT.DESCRIPTION, excluded(GRAPHITRON_ARGUMENT.DESCRIPTION))
            .execute();
    }
}
