package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.sink.BindBatch;
import no.sikt.graphitron.model.sink.Progress;
import graphql.schema.idl.TypeDefinitionRegistry;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.vocabulary.EntryKind;
import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Rows;
import org.jooq.Select;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.jooq.impl.SQLDataType;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Stream;

import static no.sikt.graphitron.model.Tables.GRAPHQL_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ARGUMENT_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_APPLIED_ARGUMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_DIRECTIVE_LOCATION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ENUM_VALUE_DEFINITION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ELEMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_FIELD_ARGUMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_FIELD_DEFINITION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_IMPLEMENTS_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_INPUT_FIELD_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_OPERATION_TYPE_DEFINITION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_SCHEMA_DEFINITION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_TYPE_DECLARATION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_UNION_MEMBER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_LOCATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_ARGUMENT_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION_ARG;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ENUM_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ENUM_VALUE_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHQL_FIELD_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_IMPLEMENTS_INTERFACE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ROOT_OPERATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_TYPE_DECLARATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_TYPE_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_UNION_MEMBER;
import static no.sikt.graphitron.model.Tables.STORE_SOURCE;
import static org.jooq.impl.DSL.castNull;
import static org.jooq.impl.DSL.choose;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.partitionBy;
import static org.jooq.impl.DSL.rowNumber;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.upper;
import static org.jooq.impl.DSL.val;
import static org.jooq.impl.DSL.when;

/**
 * Transcribes what each schema document says, node by node, and anchors what the corpus says once
 * every document has been read.
 *
 * <p>Handed the documents rather than the configuration: the corpus is read by
 * {@link GraphQLSourceCapture} and read once, so this gatherer's subject is a parse somebody else
 * already paid for. Its rows are keyed by written position, which is why they are per document and
 * not per merged registry. Two documents declaring one name are two rows; a merged registry could
 * only carry one.
 *
 * <p>It records what the author wrote. A tag or note that configuration stamps onto every element
 * of a source is a fact about the build, recorded as one in {@code store_graph_source_input}, and a
 * consumer wanting the decorated schema joins the two.
 *
 * <h2>Transcription, then the anchors</h2>
 *
 * <p>Anchoring is this gatherer's final step, after the transcription, because an anchor is what
 * the corpus says rather than what a file says. A coordinate one document stopped declaring is
 * gone only if no other document declares it, and no per-document pass can see that.
 *
 * <p>The anchors are one statement each, a select over the entry rows staged for its relation, so
 * the derivation is the statement rather than a walk that reads rows into Java and writes them
 * back. Nothing is read into memory there and nothing is decided there.
 *
 * <p>They do not wait for the corpus to build. They come from the entries, so a corpus graphql-java
 * refused still has its anchors, which is the ordinary state of a schema while somebody is editing
 * it. Whether it built is {@code graphql_schema_problem}'s to say.
 *
 * <p>The anchors are re-derived over a scope rather than per file, which is what makes them
 * anchors: a coordinate survives while any document still declares it. Each relation's stage holds
 * its rows in the scope this reading touched, the rows of the scope the stage lacks are deleted,
 * leaf to root, taking the graphitron rows hanging off a coordinate it drops, those references
 * cascading, and the stages are merged root to leaf, a row written only where it is new or
 * differs. That is what lets this gatherer run ahead of the decode rather than behind an emptying
 * pass.
 *
 * <h2>A union is a set or a bag, and which one says whether a choice is being made</h2>
 *
 * <p>Several anchors are filled from more than one population, and each such statement makes the
 * same decision in one of two ways. Reading the keyword tells a reader which, so it is worth
 * knowing what each means here.
 *
 * <p>{@code UNION} is a set, and it is the right one where the arms cannot disagree. Two documents
 * declaring one type contribute the same coordinate under the same kind, so the duplicate carries
 * no information and discarding it settles the anchor. Nothing chooses, because there is nothing to
 * choose between.
 *
 * <p>{@code UNION ALL} is a bag, and it is the right one where the arms can disagree and one of
 * them has to win. A coordinate declared as both an object and an enum is two candidates, and which
 * survives is the oldest, so each candidate has to arrive carrying the source that decides it.
 * Deduplicating first would discard the column the choice is made on. So the bag feeds a
 * {@code row_number}, the rank picks one candidate per key, and the anchor gets a set at the end
 * rather than at the start.
 *
 * <p>The distinction is worth reading for, because a statement that unions with {@code ALL} and then
 * does not rank is a statement that has not decided anything, and the key will decide for it by
 * refusing a row.
 */
public final class GraphQLAstCapture {

    private GraphQLAstCapture() {}

    /**
     * Makes {@code graph}'s {@code graphql_ast_} rows and its {@code graphql_} anchors be what the
     * documents now say.
     *
     * <p>The graph's own anchor row is the caller's too. Every row written here holds a foreign key
     * into it, and a registry row several gatherers need is not one gatherer's to mint.
     */
    public static void capture(DSLContext dsl, GraphIdentity graph,
                               List<GraphQLSourceCapture.SourceDocument> documents) {
        Progress.started(dsl, graph.name(), GATHERER);
        dsl.transaction(tx -> gather(tx.dsl(), graph, documents));
        Progress.completed(dsl, graph.name(), GATHERER);
    }

    /** This gatherer's row in {@code store_graph_progress}. */
    private static final String GATHERER = "graphql-ast";

    private static void gather(DSLContext dsl, GraphIdentity graph,
                               List<GraphQLSourceCapture.SourceDocument> documents) {
        anchor(dsl, graph.name(), captureEntries(dsl, graph, documents));
    }

    /**
     * The per-document transcription alone: the documents this reading opened, written together.
     *
     * <p>Exhaustive over what the reading found, because every arm is a thing to do rather than
     * three and a skip. A document that states a registry has its scope rewritten from it. A
     * document that states nothing, having failed to parse or left the corpus, has its scope
     * emptied, and an empty registry is how it is said: the writer stages nothing for it, and the
     * prune it already makes takes the rows the document used to justify. A document that states
     * what the scope already holds is left alone, so its rows are neither read nor written.
     *
     * <p>Separate from {@link #anchor} because the incumbent walk needs one and writes the other
     * itself. What this half writes meets nothing that pass produces, the entry relations being keyed
     * by written position and the walk writing no row of it.
     *
     * @return the coordinates the documents it rewrote named before and after the rewrite, and those
     *         an unchanged document that moved names: what the anchors re-derive, and nothing where
     *         the reading rewrote nothing. The coordinates are this reading's alone and are handed
     *         straight to {@link #anchor}, never stored.
     */
    public static Set<String> captureEntries(DSLContext dsl, GraphIdentity graph,
                                             List<GraphQLSourceCapture.SourceDocument> documents) {
        var touched = new TreeSet<String>();
        var rewritten = new LinkedHashMap<String, TypeDefinitionRegistry>();
        for (var document : documents) {
            switch (document) {
                case GraphQLSourceCapture.SourceDocument.Changed changed ->
                    rewritten.put(changed.sourceName(), changed.registry());
                case GraphQLSourceCapture.SourceDocument.Specification specification ->
                    rewritten.put(specification.sourceName(), specification.registry());
                // Its bytes stand, so its entries do too, but its place in the merge order moved,
                // which can change which declaration of a name it shares wins.
                case GraphQLSourceCapture.SourceDocument.Unchanged unchanged when unchanged.moved() ->
                    touched.addAll(GraphQLAstEntries.touch(dsl, graph.name(), unchanged.sourceName()));
                case GraphQLSourceCapture.SourceDocument.Unchanged _,
                     GraphQLSourceCapture.SourceDocument.UnchangedSpecification _ -> { }
                case GraphQLSourceCapture.SourceDocument.Dropped _ ->
                    rewritten.put(document.sourceName(), new TypeDefinitionRegistry());
            }
        }
        touched.addAll(GraphQLAstEntries.write(dsl, graph.name(), rewritten));
        return touched;
    }

    /**
     * What the corpus says, derived once every document has been transcribed: the elements a
     * coordinate names, and the index of every written position that names one.
     *
     * <p>Public apart from {@link #capture} for the incumbent walk, which writes the
     * {@code graphql_} anchors itself and would meet these on their keys. That pass still needs the
     * index, so the index is reachable on its own below.
     *
     * <p>The scope is settled first, into a table of its own, and every relation's stage, prune and
     * merge reads that rather than the relations the pass rewrites: a type or a directive this
     * reading removed is in scope through the element row it had before the reading, which the
     * prune below deletes, and a scope read after that would no longer reach the rows hanging off
     * it.
     */
    public static void anchor(DSLContext dsl, String graph, Collection<String> touched) {
        if (touched.isEmpty()) {
            return;
        }
        // The touched coordinates first, then what they put in scope, which reads them: the two
        // fills one table, the second fetched before it is written so it never reads its own rows.
        RuleText.fill(dsl, SCOPE, SCOPE_COLUMNS, SCOPE_COLUMNS,
            touched.stream().map(coordinate -> new Object[] {COORDINATE_SCOPE, coordinate}).toList());
        var scoped = scope(graph);
        var reached = dsl.fetch(scoped).map(r -> new Object[] {r.get(0), r.get(1)});
        var rows = reached.stream().collect(Rows.toRowList(
            r -> val((String) r[0], SCOPE_KIND), r -> val((String) r[1], SCOPE_NAME)));
        BindBatch.execute(dsl, rows, markers ->
            dsl.insertInto(RuleText.staged(SCOPE)).columns(SCOPE_COLUMNS).values(markers));
        for (Anchor anchor : ANCHORS) {
            RuleText.fill(dsl, anchor.target(), anchor.key(), anchor.columns(), anchor.rows().apply(graph));
        }
        for (Anchor anchor : ANCHORS.reversed()) {
            RuleText.prune(dsl, anchor.target(), anchor.key(),
                scopeOf(anchor.target(), graph).or(emptied(anchor.target())), graph);
        }
        for (Anchor anchor : ANCHORS) {
            RuleText.merge(dsl, anchor.target(), anchor.key(), anchor.key(), anchor.columns(), graph);
        }
    }

    /**
     * One anchor relation: its key, the columns its stage holds in its rule's order, which are its
     * own less the generated ones, and the rule staging its rows in this reading's scope.
     */
    private record Anchor(Table<?> target, List<Field<?>> key, List<Field<?>> columns,
                          Function<String, Select<?>> rows) {}

    /**
     * This reading's scope, the session's own table: the types, directives and interfaces whose
     * anchors it re-derives, by kind and name. Neither the store's nor a stage of a relation, a
     * table of the anchoring's alone.
     */
    private static final Table<org.jooq.Record> SCOPE = DSL.table(name("GRAPHQL_ANCHOR_SCOPE"));
    private static final Field<String> SCOPE_KIND = field(name("SCOPE_KIND"), SQLDataType.VARCHAR);
    private static final Field<String> SCOPE_NAME = field(name("SCOPE_NAME"), SQLDataType.VARCHAR);
    private static final List<Field<?>> SCOPE_COLUMNS = List.of(SCOPE_KIND, SCOPE_NAME);
    private static final String COORDINATE_SCOPE = "COORDINATE";
    private static final String TYPE_SCOPE = "TYPE";
    private static final String DIRECTIVE_SCOPE = "DIRECTIVE";
    private static final String INTERFACE_SCOPE = "INTERFACE";

    /**
     * The scope, read before anything is rewritten. A type is in it where a touched coordinate names
     * it, as the anchors held it before the reading or as the entries declare it now: a field's
     * ordinal, an enum value's, an argument's and a union member's are numbered across every
     * declaration of the type, so a touched coordinate re-derives everything its type holds. A
     * document declaring {@code Film.title} declares {@code Film} too, base or extension, so the
     * touched type coordinates are enough. A directive likewise, its arguments only ever declared
     * beside it. An interface is in it where a type in scope implements it, as the entries say now
     * or as the anchors said before: an implementor's position is numbered across the interface, so
     * an interface any touched type names re-derives every implementor it has.
     */
    private static Select<?> scope(String graph) {
        var te = GRAPHQL_TYPE_ELEMENT;
        var td = GRAPHQL_AST_TYPE_DECLARATION_ENTRY;
        var de = GRAPHQL_DIRECTIVE_ELEMENT;
        var dd = GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY;
        var ef = GRAPHQL_AST_ELEMENT_ENTRY;
        var types = DSL.select(te.TYPE_NAME).from(te)
            .where(te.GRAPH_NAME.eq(graph)).and(touched(te.COORDINATE))
            .union(DSL.select(td.NAME).from(td)
                .join(ef).on(ef.GRAPH_NAME.eq(td.GRAPH_NAME), ef.SOURCE_NAME.eq(td.SOURCE_NAME),
                    ef.SOURCE_LINE.eq(td.SOURCE_LINE), ef.SOURCE_COLUMN.eq(td.SOURCE_COLUMN))
                .where(td.GRAPH_NAME.eq(graph)).and(touched(ef.COORDINATE)));
        var ie = GRAPHQL_AST_IMPLEMENTS_ENTRY;
        var ia = GRAPHQL_IMPLEMENTS_INTERFACE;
        return DSL.select(inline(TYPE_SCOPE), te.TYPE_NAME).from(te)
            .where(te.GRAPH_NAME.eq(graph)).and(touched(te.COORDINATE))
            .union(DSL.select(inline(TYPE_SCOPE), td.NAME).from(td)
                .join(ef).on(ef.GRAPH_NAME.eq(td.GRAPH_NAME), ef.SOURCE_NAME.eq(td.SOURCE_NAME),
                    ef.SOURCE_LINE.eq(td.SOURCE_LINE), ef.SOURCE_COLUMN.eq(td.SOURCE_COLUMN))
                .where(td.GRAPH_NAME.eq(graph)).and(touched(ef.COORDINATE)))
            .union(DSL.select(inline(DIRECTIVE_SCOPE), de.DIRECTIVE_NAME).from(de)
                .where(de.GRAPH_NAME.eq(graph)).and(touched(de.COORDINATE)))
            .union(DSL.select(inline(DIRECTIVE_SCOPE), dd.NAME).from(dd)
                .join(ef).on(ef.GRAPH_NAME.eq(dd.GRAPH_NAME), ef.SOURCE_NAME.eq(dd.SOURCE_NAME),
                    ef.SOURCE_LINE.eq(dd.SOURCE_LINE), ef.SOURCE_COLUMN.eq(dd.SOURCE_COLUMN))
                .where(dd.GRAPH_NAME.eq(graph)).and(touched(ef.COORDINATE)))
            .union(DSL.select(inline(INTERFACE_SCOPE), ie.INTERFACE_NAME).from(ie)
                .where(ie.GRAPH_NAME.eq(graph)).and(ie.TYPE_NAME.in(types)))
            .union(DSL.select(inline(INTERFACE_SCOPE), ia.INTERFACE_NAME).from(ia)
                .where(ia.GRAPH_NAME.eq(graph)).and(ia.TYPE_NAME.in(types)));
    }

    /**
     * Every coordinate the corpus declares, and what kind of element sits at it.
     *
     * <p>One arm per element kind, and after the entry family split by parent site each kind is
     * exactly one relation: a field and an input field are spelled alike and told apart by which
     * relation holds them, so neither arm needs a discriminator. The schema block is a kind here
     * like the rest, its coordinate being a constant the entries write rather than a name composed
     * from anything, which is what lets a relation keyed at a coordinate reach it.
     *
     * <p>A bag and then a rank, on the terms the class comment sets out. Two arms can offer one
     * coordinate under two kinds, which is a corpus declaring {@code Film} as both an object and an
     * enum, and the oldest declaration wins it: that is the rule every collision in this store
     * takes, so each candidate carries the source the rank orders by.
     *
     * <p>An anchor holds no duplicates and refuses nothing. A corpus like that does not build and
     * says so in {@code graphql_schema_problem}, and its anchors still stand, which is what an
     * author halfway through a rename needs from them.
     */
    private static Select<?> elements(String graph) {
        var d = GRAPHQL_AST_ELEMENT_ENTRY;
        var n = GRAPHQL_AST_ENTRY;
        var s = STORE_SOURCE;
        var t = GRAPHQL_ELEMENT;
        // One relation rather than the five this used to union. Which element kind a declaration
        // names follows from which kind of entry wrote it, so the case below reads the discriminator
        // the supertype already carries instead of inlining a literal per arm.
        //
        // Every kind the element supertype holds, each named. No default arm: two of the seven are
        // a directive definition and an argument of one, and a default would have filed both under
        // whichever kind the last arm happened to be, which is how @asConnection became a field
        // argument. The specification's coordinate grammar spells both, and graphitron_deprecated
        // keys on exactly them, so they belong in the anchor rather than being filtered out of it.
        var candidates = DSL
            .select(d.COORDINATE.as(COORDINATE),
                when(n.ENTRY_KIND.eq(EntryKind.TYPE_DECLARATION), inline("NAMED_TYPE"))
                    .when(n.ENTRY_KIND.eq(EntryKind.FIELD_DEFINITION), inline("FIELD"))
                    .when(n.ENTRY_KIND.eq(EntryKind.INPUT_FIELD), inline("INPUT_FIELD"))
                    .when(n.ENTRY_KIND.eq(EntryKind.ENUM_VALUE_DEFINITION), inline("ENUM_VALUE"))
                    .when(n.ENTRY_KIND.eq(EntryKind.FIELD_ARGUMENT), inline("FIELD_ARGUMENT"))
                    .when(n.ENTRY_KIND.eq(EntryKind.DIRECTIVE_DEFINITION), inline("DIRECTIVE"))
                    .when(n.ENTRY_KIND.eq(EntryKind.DIRECTIVE_ARGUMENT),
                        inline("DIRECTIVE_ARGUMENT"))
                    .when(n.ENTRY_KIND.eq(EntryKind.SCHEMA_DEFINITION), inline("SCHEMA"))
                    .as(ELEMENT_KIND),
                d.SOURCE_NAME.as(SITE_NAME), d.SOURCE_LINE.as(SITE_LINE),
                d.SOURCE_COLUMN.as(SITE_COLUMN))
            .from(d)
            .join(n).on(n.GRAPH_NAME.eq(d.GRAPH_NAME), n.SOURCE_NAME.eq(d.SOURCE_NAME),
                n.SOURCE_LINE.eq(d.SOURCE_LINE), n.SOURCE_COLUMN.eq(d.SOURCE_COLUMN))
            // Before the rank, which is per coordinate, so a touched coordinate keeps every
            // candidate it has.
            .where(d.GRAPH_NAME.eq(graph)).and(touched(d.COORDINATE))
            .asTable("candidates");
        var ranked = DSL
            .select(candidates.field(COORDINATE), candidates.field(ELEMENT_KIND),
                rowNumber().over(partitionBy(candidates.field(COORDINATE)).orderBy(
                    s.MTIME.asc(),
                    candidates.field(SITE_NAME).asc(), candidates.field(SITE_LINE).asc(),
                    candidates.field(SITE_COLUMN).asc())).as(RANK))
            .from(candidates)
            .join(s).on(s.SOURCE_NAME.eq(candidates.field(SITE_NAME)))
            .asTable("ranked");
        return DSL.select(val(graph, t.GRAPH_NAME), ranked.field(COORDINATE), ranked.field(ELEMENT_KIND))
            .from(ranked).where(ranked.field(RANK).eq(1));
    }

    /**
     * A coordinate under the key its own population spells it from, which is what a reader with a
     * type and a field name joins through to reach anything keyed by coordinate.
     *
     * <p>Both kinds of field land here, an object's and an input object's. They are one relation
     * because they are one key shape and one spelling, which is the same reason
     * {@code graphql_element} tells them apart by kind and this does not: a reader arriving with a
     * type and a field name already knows which it meant.
     *
     * <p>A set, because the two arms cannot disagree: a key determines its coordinate, so an arm
     * offering a key offers the only coordinate that key has. There is nothing to rank.
     */
    private static Select<?> fieldElements(String graph) {
        var f = GRAPHQL_AST_FIELD_DEFINITION_ENTRY;
        var i = GRAPHQL_AST_INPUT_FIELD_ENTRY;
        var ef = GRAPHQL_AST_ELEMENT_ENTRY;
        var t = GRAPHQL_FIELD_ELEMENT;
        return DSL.select(val(graph, t.GRAPH_NAME), f.TYPE_NAME, f.NAME)
            .from(f).join(ef).on(ef.GRAPH_NAME.eq(f.GRAPH_NAME),
                ef.SOURCE_NAME.eq(f.SOURCE_NAME), ef.SOURCE_LINE.eq(f.SOURCE_LINE),
                ef.SOURCE_COLUMN.eq(f.SOURCE_COLUMN))
            .where(f.GRAPH_NAME.eq(graph)).and(touched(ef.COORDINATE))
            .union(DSL.select(val(graph, t.GRAPH_NAME), i.TYPE_NAME, i.NAME)
                .from(i).join(ef).on(ef.GRAPH_NAME.eq(i.GRAPH_NAME),
                    ef.SOURCE_NAME.eq(i.SOURCE_NAME), ef.SOURCE_LINE.eq(i.SOURCE_LINE),
                    ef.SOURCE_COLUMN.eq(i.SOURCE_COLUMN))
                .where(i.GRAPH_NAME.eq(graph)).and(touched(ef.COORDINATE)));
    }

    /** A named type under its own name, which is the coordinate spelled as the key already is. */
    private static Select<?> typeElements(String graph) {
        var d = GRAPHQL_AST_TYPE_DECLARATION_ENTRY;
        var ef = GRAPHQL_AST_ELEMENT_ENTRY;
        var t = GRAPHQL_TYPE_ELEMENT;
        return DSL.selectDistinct(val(graph, t.GRAPH_NAME), d.NAME)
            .from(d).join(ef).on(ef.GRAPH_NAME.eq(d.GRAPH_NAME),
                ef.SOURCE_NAME.eq(d.SOURCE_NAME), ef.SOURCE_LINE.eq(d.SOURCE_LINE),
                ef.SOURCE_COLUMN.eq(d.SOURCE_COLUMN))
            .where(d.GRAPH_NAME.eq(graph)).and(touched(ef.COORDINATE));
    }

    /** An enum value under its type and its own name. */
    private static Select<?> enumValueElements(String graph) {
        var e = GRAPHQL_AST_ENUM_VALUE_DEFINITION_ENTRY;
        var ef = GRAPHQL_AST_ELEMENT_ENTRY;
        var t = GRAPHQL_ENUM_VALUE_ELEMENT;
        return DSL.selectDistinct(val(graph, t.GRAPH_NAME), e.TYPE_NAME, e.NAME)
            .from(e).join(ef).on(ef.GRAPH_NAME.eq(e.GRAPH_NAME),
                ef.SOURCE_NAME.eq(e.SOURCE_NAME), ef.SOURCE_LINE.eq(e.SOURCE_LINE),
                ef.SOURCE_COLUMN.eq(e.SOURCE_COLUMN))
            .where(e.GRAPH_NAME.eq(graph)).and(touched(ef.COORDINATE));
    }

    /**
     * The directive coordinates, decomposed into the name a reader holding a directive arrives
     * with. The specification's coordinate grammar spells a directive, so graphql_element holds
     * one, and this is the relation that says which directive it is.
     */
    private static Select<?> directiveElements(String graph) {
        var d = GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY;
        var ef = GRAPHQL_AST_ELEMENT_ENTRY;
        var t = GRAPHQL_DIRECTIVE_ELEMENT;
        return DSL.selectDistinct(val(graph, t.GRAPH_NAME), d.NAME)
            .from(d).join(ef).on(ef.GRAPH_NAME.eq(d.GRAPH_NAME),
                ef.SOURCE_NAME.eq(d.SOURCE_NAME), ef.SOURCE_LINE.eq(d.SOURCE_LINE),
                ef.SOURCE_COLUMN.eq(d.SOURCE_COLUMN))
            .where(d.GRAPH_NAME.eq(graph)).and(touched(ef.COORDINATE));
    }

    /**
     * The same for a directive's formal arguments, whose own name is on the entry and whose
     * directive is the parent hop away. Merged after the directives above, which its rows key into.
     */
    private static Select<?> directiveArgumentElements(String graph) {
        var a = GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY;
        var d = GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY;
        var ef = GRAPHQL_AST_ELEMENT_ENTRY;
        var t = GRAPHQL_DIRECTIVE_ARGUMENT_ELEMENT;
        return DSL.selectDistinct(val(graph, t.GRAPH_NAME), d.NAME, a.NAME)
            .from(a)
            .join(d).on(d.GRAPH_NAME.eq(a.GRAPH_NAME), d.SOURCE_NAME.eq(a.SOURCE_NAME),
                d.SOURCE_LINE.eq(a.PARENT_LINE), d.SOURCE_COLUMN.eq(a.PARENT_COLUMN))
            .join(ef).on(ef.GRAPH_NAME.eq(a.GRAPH_NAME),
                ef.SOURCE_NAME.eq(a.SOURCE_NAME), ef.SOURCE_LINE.eq(a.SOURCE_LINE),
                ef.SOURCE_COLUMN.eq(a.SOURCE_COLUMN))
            .where(a.GRAPH_NAME.eq(graph)).and(touched(ef.COORDINATE));
    }

    /** A field argument under the three names that reach it. */
    private static Select<?> argumentElements(String graph) {
        var a = GRAPHQL_AST_FIELD_ARGUMENT_ENTRY;
        var ef = GRAPHQL_AST_ELEMENT_ENTRY;
        var t = GRAPHQL_ARGUMENT_ELEMENT;
        return DSL.selectDistinct(val(graph, t.GRAPH_NAME), a.TYPE_NAME, a.FIELD_NAME, a.NAME)
            .from(a).join(ef).on(ef.GRAPH_NAME.eq(a.GRAPH_NAME),
                ef.SOURCE_NAME.eq(a.SOURCE_NAME), ef.SOURCE_LINE.eq(a.SOURCE_LINE),
                ef.SOURCE_COLUMN.eq(a.SOURCE_COLUMN))
            .where(a.GRAPH_NAME.eq(graph)).and(touched(ef.COORDINATE));
    }

    /**
     * The two columns a window function writes and the select above it reads back. Named once,
     * because filtering on a window result needs a derived table and these two names are the only
     * thing about these statements the compiler cannot check for us.
     */
    private static final Field<Integer> RANK = field(name("rank"), Integer.class);
    private static final Field<Integer> ORDINAL = field(name("ordinal"), Integer.class);

    /** The columns a candidate row carries up into a ranking that sits above a union. */
    private static final Field<String> TYPE_NAME = field(name("type_name"), String.class);
    private static final Field<String> FIELD_NAME = field(name("field_name"), String.class);
    private static final Field<String> TYPE_SDL = field(name("type_sdl"), String.class);
    private static final Field<String> NAMED_TYPE = field(name("named_type"), String.class);
    private static final Field<Boolean> ITEM_NON_NULL = field(name("item_non_null"), Boolean.class);
    private static final Field<Integer> LIST_DEPTH = field(name("list_depth"), Integer.class);
    private static final Field<String> DEFAULT_VALUE_SDL = field(name("default_value_sdl"), String.class);
    private static final Field<String> DESCRIPTION = field(name("description"), String.class);
    private static final Field<Integer> MERGE_ORDINAL = field(name("merge_ordinal"), Integer.class);

    /** Which arm a root-operation candidate came from, spelled sorting before assumed. */
    private static final Field<Integer> PRECEDENCE = field(name("precedence"), Integer.class);
    /**
     * The operation, upper-cased into the vocabulary the anchor admits. The entry spells it as the
     * author wrote it and the grammar writes it lower case, deliberately unchecked, so folding it
     * is the anchor's job and not the transcription's.
     */
    private static final Field<String> OPERATION = field(name("operation"), String.class);
    private static final Field<LocalDateTime> MTIME = field(name("mtime"), LocalDateTime.class);

    /** The coordinate and kind a candidate row carries into the ranking above the union. */
    private static final Field<String> COORDINATE = field(name("coordinate"), String.class);
    private static final Field<String> ELEMENT_KIND = field(name("element_kind"), String.class);

    /** An argument's own name, where the relation it is read beside also has a {@code name}. */
    private static final Field<String> ARGUMENT_NAME = field(name("argument_name"), String.class);
    private static final Field<String> DIRECTIVE_NAME = field(name("directive_name"), String.class);

    /** The site columns a candidate carries up into a ranking that sits above a union. */
    private static final Field<Integer> DECLARATION_LINE = field(name("declaration_line"), Integer.class);
    private static final Field<Integer> DECLARATION_COLUMN = field(name("declaration_column"), Integer.class);
    private static final Field<String> SITE_NAME = field(name("site_name"), String.class);
    private static final Field<Integer> SITE_LINE = field(name("site_line"), Integer.class);
    private static final Field<Integer> SITE_COLUMN = field(name("site_column"), Integer.class);

    /**
     * Every declaration of a named type, ranked in the order the corpus merges them.
     *
     * <p>The merge order is stated once, here, and nothing downstream recomputes it: a type's kind
     * and a field's ordinal both order by the {@code merge_ordinal} this states. That is why this
     * relation is staged before the four that read it, and they read its stage, which holds every
     * type in scope, rather than the relation, which still holds the last reading's rows; it is the
     * only place {@code store_source.mtime} is joined at all.
     *
     * <p>The order is the reader's own rather than one invented for the store: a base declaration
     * before an extension, then oldest file first with the file's name to break a tie, which is
     * {@code SchemaLoader.oldestFirst} spelled as an {@code ORDER BY}. Position within one file
     * closes it, two declarations being unable to share one.
     */
    private static Select<?> typeDeclarations(String graph) {
        var d = GRAPHQL_AST_TYPE_DECLARATION_ENTRY;
        var s = STORE_SOURCE;
        var t = GRAPHQL_TYPE_DECLARATION;
        return DSL.select(val(graph, t.GRAPH_NAME), d.NAME, d.SOURCE_NAME, d.SOURCE_LINE,
                d.SOURCE_COLUMN,
                rowNumber().over(partitionBy(d.NAME).orderBy(
                    d.IS_EXTENSION.asc(),
                    s.MTIME.asc(),
                    d.SOURCE_NAME.asc(), d.SOURCE_LINE.asc(), d.SOURCE_COLUMN.asc()))
                    .minus(inline(1)),
                d.IS_EXTENSION, d.KIND)
            .from(d).join(s).on(s.SOURCE_NAME.eq(d.SOURCE_NAME))
            .where(d.GRAPH_NAME.eq(graph)).and(typeInScope(d.NAME));
    }

    /**
     * The type declarations staged above, under the alias {@code m}: every declaration of every
     * type in scope, with the merge ordinal this reading gives it.
     */
    private static Table<?> stagedDeclarations() {
        return RuleText.staged(GRAPHQL_TYPE_DECLARATION).as("m");
    }

    /** {@code column} of a stage table read under {@code alias}, typed as the target's. */
    private static <T> Field<T> at(String alias, Field<T> column) {
        return field(name(alias, column.getName()), column.getDataType());
    }

    /**
     * A named type as the corpus sees it, which is its first declaration in merge order.
     *
     * <p>The first and not a merge of the rest, because neither column admits one. A kind is the
     * base definition's, an extension being unable to change it, and a description is the base
     * definition's because the grammar gives an extension nowhere to write one. Both are what this
     * relation's own comments already say; taking rank one is how a statement says it.
     */
    private static Select<?> types(String graph) {
        var d = GRAPHQL_AST_TYPE_DECLARATION_ENTRY;
        var m = GRAPHQL_TYPE_DECLARATION;
        var t = GRAPHQL_TYPE;
        return DSL.select(val(graph, t.GRAPH_NAME), d.NAME, d.KIND, d.DESCRIPTION)
            .from(d)
            .join(stagedDeclarations()).on(at("m", m.TYPE_NAME).eq(d.NAME))
                .and(at("m", m.SOURCE_NAME).eq(d.SOURCE_NAME))
                .and(at("m", m.SOURCE_LINE).eq(d.SOURCE_LINE))
                .and(at("m", m.SOURCE_COLUMN).eq(d.SOURCE_COLUMN))
            .where(d.GRAPH_NAME.eq(graph))
            // Zero, because merge order is 0-based: the base declaration leads the chain and
            // a base-less chain's first extension holds 0, which the column's own comment and
            // the density gate both state.
            .and(at("m", m.MERGE_ORDINAL).eq(0));
    }

    /**
     * Every field of every type, at the ordinal the effective type gives it.
     *
     * <p>Both populations in one statement: an object's fields and an input object's. They are one
     * relation because they are one key shape, and they are one statement because a corpus that
     * declares {@code Film} as both an object and an input object would otherwise have them
     * numbered from one twice and the second write would quietly win. Ranking across both arms
     * makes the oldest declaration win instead, which is the rule the rest of the store takes.
     *
     * <p>The ordinal is a fact about the corpus rather than about the file, which is why the entries
     * refuse to carry one: the same field in the same file takes a different ordinal the day another
     * file extends its type. Base declaration first and then extensions, which is the declaration's
     * {@code merge_ordinal}, then the field's own position inside it.
     *
     * <p>Only the input arm can carry a default, so the object arm supplies a typed null rather than
     * the two arms differing in shape.
     */
    private static Select<?> fields(String graph) {
        var f = GRAPHQL_AST_FIELD_DEFINITION_ENTRY;
        var i = GRAPHQL_AST_INPUT_FIELD_ENTRY;
        var m = GRAPHQL_TYPE_DECLARATION;
        var t = GRAPHQL_FIELD;
        var candidates = DSL
            .select(f.TYPE_NAME.as(TYPE_NAME), f.NAME.as(FIELD_NAME),
                f.PARENT_LINE.as(DECLARATION_LINE), f.PARENT_COLUMN.as(DECLARATION_COLUMN),
                f.TYPE_SDL.as(TYPE_SDL), f.NAMED_TYPE.as(NAMED_TYPE),
                f.ITEM_NON_NULL.as(ITEM_NON_NULL), f.LIST_DEPTH.as(LIST_DEPTH),
                castNull(t.DEFAULT_VALUE_SDL).as(DEFAULT_VALUE_SDL), f.DESCRIPTION.as(DESCRIPTION),
                f.SOURCE_NAME.as(SITE_NAME), f.SOURCE_LINE.as(SITE_LINE),
                f.SOURCE_COLUMN.as(SITE_COLUMN), at("m", m.MERGE_ORDINAL).as(MERGE_ORDINAL))
            .from(f)
            .join(stagedDeclarations()).on(at("m", m.TYPE_NAME).eq(f.TYPE_NAME))
                .and(at("m", m.SOURCE_NAME).eq(f.SOURCE_NAME))
                .and(at("m", m.SOURCE_LINE).eq(f.PARENT_LINE))
                .and(at("m", m.SOURCE_COLUMN).eq(f.PARENT_COLUMN))
            .where(f.GRAPH_NAME.eq(graph))
            .unionAll(DSL
                .select(i.TYPE_NAME, i.NAME, i.PARENT_LINE, i.PARENT_COLUMN, i.TYPE_SDL,
                    i.NAMED_TYPE, i.ITEM_NON_NULL, i.LIST_DEPTH, i.DEFAULT_VALUE_SDL,
                    i.DESCRIPTION, i.SOURCE_NAME, i.SOURCE_LINE, i.SOURCE_COLUMN,
                    at("m", m.MERGE_ORDINAL))
                .from(i)
                .join(stagedDeclarations()).on(at("m", m.TYPE_NAME).eq(i.TYPE_NAME))
                    .and(at("m", m.SOURCE_NAME).eq(i.SOURCE_NAME))
                    .and(at("m", m.SOURCE_LINE).eq(i.PARENT_LINE))
                    .and(at("m", m.SOURCE_COLUMN).eq(i.PARENT_COLUMN))
                .where(i.GRAPH_NAME.eq(graph)))
            .asTable("candidates");
        var ranked = DSL
            .select(candidates.asterisk(),
                rowNumber().over(partitionBy(candidates.field(TYPE_NAME),
                    candidates.field(FIELD_NAME)).orderBy(
                    candidates.field(MERGE_ORDINAL).asc(), candidates.field(SITE_LINE).asc(),
                    candidates.field(SITE_COLUMN).asc())).as(RANK),
                rowNumber().over(partitionBy(candidates.field(TYPE_NAME)).orderBy(
                    candidates.field(MERGE_ORDINAL).asc(), candidates.field(SITE_LINE).asc(),
                    candidates.field(SITE_COLUMN).asc())).minus(inline(1)).as(ORDINAL))
            .from(candidates)
            .asTable("ranked");
        return DSL.select(val(graph, t.GRAPH_NAME), ranked.field(TYPE_NAME), ranked.field(FIELD_NAME),
                ranked.field(ORDINAL), ranked.field(DECLARATION_LINE),
                ranked.field(DECLARATION_COLUMN), ranked.field(TYPE_SDL),
                ranked.field(NAMED_TYPE),
                ranked.field(ITEM_NON_NULL), ranked.field(LIST_DEPTH), ranked.field(DEFAULT_VALUE_SDL),
                ranked.field(DESCRIPTION), ranked.field(SITE_NAME), ranked.field(SITE_LINE),
                ranked.field(SITE_COLUMN),
                val(graph, t.SITE_GRAPH_REF), ranked.field(SITE_NAME),
                ranked.field(SITE_LINE), ranked.field(SITE_COLUMN),
                val(graph, t.DECLARATION_GRAPH_REF), ranked.field(TYPE_NAME), ranked.field(SITE_NAME),
                ranked.field(DECLARATION_LINE), ranked.field(DECLARATION_COLUMN))
            .from(ranked).where(ranked.field(RANK).eq(1));
    }

    /** An enum's values, ordered as its fields would be: base declaration first, then extensions. */
    private static Select<?> enumValues(String graph) {
        var e = GRAPHQL_AST_ENUM_VALUE_DEFINITION_ENTRY;
        var m = GRAPHQL_TYPE_DECLARATION;
        var t = GRAPHQL_ENUM_VALUE;
        var ranked = DSL
            .select(e.TYPE_NAME, e.NAME, e.PARENT_LINE, e.PARENT_COLUMN, e.DESCRIPTION,
                e.SOURCE_NAME, e.SOURCE_LINE, e.SOURCE_COLUMN,
                rowNumber().over(partitionBy(e.TYPE_NAME, e.NAME).orderBy(
                    at("m", m.MERGE_ORDINAL).asc(), e.SOURCE_LINE.asc(), e.SOURCE_COLUMN.asc())).as(RANK),
                rowNumber().over(partitionBy(e.TYPE_NAME).orderBy(
                    at("m", m.MERGE_ORDINAL).asc(), e.SOURCE_LINE.asc(), e.SOURCE_COLUMN.asc()))
                    .minus(inline(1)).as(ORDINAL))
            .from(e)
            .join(stagedDeclarations()).on(at("m", m.TYPE_NAME).eq(e.TYPE_NAME))
                .and(at("m", m.SOURCE_NAME).eq(e.SOURCE_NAME))
                .and(at("m", m.SOURCE_LINE).eq(e.PARENT_LINE))
                .and(at("m", m.SOURCE_COLUMN).eq(e.PARENT_COLUMN))
            .where(e.GRAPH_NAME.eq(graph))
            .asTable("ranked");
        return DSL.select(val(graph, t.GRAPH_NAME), ranked.field(e.TYPE_NAME), ranked.field(e.NAME),
                ranked.field(ORDINAL), ranked.field(e.PARENT_LINE),
                ranked.field(e.PARENT_COLUMN), ranked.field(e.DESCRIPTION),
                ranked.field(e.SOURCE_NAME), ranked.field(e.SOURCE_LINE),
                ranked.field(e.SOURCE_COLUMN),
                val(graph, t.SITE_GRAPH_REF), ranked.field(e.SOURCE_NAME),
                ranked.field(e.SOURCE_LINE), ranked.field(e.SOURCE_COLUMN),
                val(graph, t.DECLARATION_GRAPH_REF), ranked.field(e.TYPE_NAME), ranked.field(e.SOURCE_NAME),
                ranked.field(e.PARENT_LINE), ranked.field(e.PARENT_COLUMN))
            .from(ranked).where(ranked.field(RANK).eq(1));
    }

    /**
     * A field's arguments, in the order they were written inside it.
     *
     * <p>Two hops rather than one: an argument's parent is a field definition, and the merge order
     * that decides which of two declarations of one field wins belongs to the declaration that field
     * sits in. So the join climbs to the grandparent, which is the only place in this class that
     * does.
     */
    private static Select<?> fieldArguments(String graph) {
        var a = GRAPHQL_AST_FIELD_ARGUMENT_ENTRY;
        var f = GRAPHQL_AST_FIELD_DEFINITION_ENTRY;
        var m = GRAPHQL_TYPE_DECLARATION;
        var t = GRAPHQL_ARGUMENT;
        var ranked = DSL
            .select(a.TYPE_NAME, a.FIELD_NAME, a.NAME, a.TYPE_SDL, a.NAMED_TYPE,
                a.ITEM_NON_NULL, a.LIST_DEPTH, a.DEFAULT_VALUE_SDL, a.DESCRIPTION, a.SOURCE_NAME,
                a.SOURCE_LINE, a.SOURCE_COLUMN,
                rowNumber().over(partitionBy(a.TYPE_NAME, a.FIELD_NAME, a.NAME).orderBy(
                    at("m", m.MERGE_ORDINAL).asc(), a.SOURCE_LINE.asc(), a.SOURCE_COLUMN.asc())).as(RANK),
                rowNumber().over(partitionBy(a.TYPE_NAME, a.FIELD_NAME).orderBy(
                    at("m", m.MERGE_ORDINAL).asc(), a.SOURCE_LINE.asc(), a.SOURCE_COLUMN.asc()))
                    .minus(inline(1)).as(ORDINAL))
            .from(a)
            .join(f).on(f.GRAPH_NAME.eq(a.GRAPH_NAME))
                .and(f.SOURCE_NAME.eq(a.SOURCE_NAME))
                .and(f.SOURCE_LINE.eq(a.PARENT_LINE))
                .and(f.SOURCE_COLUMN.eq(a.PARENT_COLUMN))
            .join(stagedDeclarations()).on(at("m", m.TYPE_NAME).eq(f.TYPE_NAME))
                .and(at("m", m.SOURCE_NAME).eq(f.SOURCE_NAME))
                .and(at("m", m.SOURCE_LINE).eq(f.PARENT_LINE))
                .and(at("m", m.SOURCE_COLUMN).eq(f.PARENT_COLUMN))
            .where(a.GRAPH_NAME.eq(graph))
            .asTable("ranked");
        return DSL.select(val(graph, t.GRAPH_NAME), ranked.field(a.TYPE_NAME),
                ranked.field(a.FIELD_NAME), ranked.field(a.NAME), ranked.field(ORDINAL),
                ranked.field(a.TYPE_SDL), ranked.field(a.NAMED_TYPE),
                ranked.field(a.ITEM_NON_NULL),
                ranked.field(a.LIST_DEPTH),
                ranked.field(a.DEFAULT_VALUE_SDL), ranked.field(a.DESCRIPTION),
                ranked.field(a.SOURCE_NAME), ranked.field(a.SOURCE_LINE),
                ranked.field(a.SOURCE_COLUMN),
                val(graph, t.SITE_GRAPH_REF), ranked.field(a.SOURCE_NAME),
                ranked.field(a.SOURCE_LINE), ranked.field(a.SOURCE_COLUMN))
            .from(ranked).where(ranked.field(RANK).eq(1));
    }

    /**
     * The members a union admits, in the order the union wrote them.
     *
     * <p>Its own relation rather than an arm of a shared one, because the declaring end is the
     * union: the key hangs off it, both foreign keys hang off it, and the position is the union's
     * authored order. Nothing here needs to say which kind it is.
     *
     * <p>Numbered from zero, where {@link #implementsInterfaces} numbers from one. The two bases
     * differ and consumers rely on each: a mapping-constant fingerprint digests a list in this
     * order, so the numbering is part of what these relations promise.
     */
    private static Select<?> unionMembers(String graph) {
        var u = GRAPHQL_AST_UNION_MEMBER_ENTRY;
        var m = GRAPHQL_TYPE_DECLARATION;
        var t = GRAPHQL_UNION_MEMBER;
        var ranked = DSL
            .select(u.TYPE_NAME, u.MEMBER_NAME, u.PARENT_LINE, u.PARENT_COLUMN, u.SOURCE_NAME,
                u.SOURCE_LINE, u.SOURCE_COLUMN,
                rowNumber().over(partitionBy(u.TYPE_NAME, u.MEMBER_NAME).orderBy(
                    at("m", m.MERGE_ORDINAL).asc(), u.SOURCE_LINE.asc(), u.SOURCE_COLUMN.asc())).as(RANK),
                rowNumber().over(partitionBy(u.TYPE_NAME).orderBy(
                    at("m", m.MERGE_ORDINAL).asc(), u.SOURCE_LINE.asc(), u.SOURCE_COLUMN.asc()))
                    .minus(inline(1)).as(ORDINAL))
            .from(u)
            .join(stagedDeclarations()).on(at("m", m.TYPE_NAME).eq(u.TYPE_NAME))
                .and(at("m", m.SOURCE_NAME).eq(u.SOURCE_NAME))
                .and(at("m", m.SOURCE_LINE).eq(u.PARENT_LINE))
                .and(at("m", m.SOURCE_COLUMN).eq(u.PARENT_COLUMN))
            .where(u.GRAPH_NAME.eq(graph))
            .asTable("ranked");
        return DSL.select(val(graph, t.GRAPH_NAME), ranked.field(u.TYPE_NAME),
                ranked.field(u.MEMBER_NAME), ranked.field(ORDINAL), ranked.field(u.PARENT_LINE),
                ranked.field(u.PARENT_COLUMN), ranked.field(u.SOURCE_NAME),
                ranked.field(u.SOURCE_LINE), ranked.field(u.SOURCE_COLUMN),
                val(graph, t.SITE_GRAPH_REF), ranked.field(u.SOURCE_NAME),
                ranked.field(u.SOURCE_LINE), ranked.field(u.SOURCE_COLUMN),
                val(graph, t.DECLARATION_GRAPH_REF), ranked.field(u.TYPE_NAME), ranked.field(u.SOURCE_NAME),
                ranked.field(u.PARENT_LINE), ranked.field(u.PARENT_COLUMN))
            .from(ranked).where(ranked.field(RANK).eq(1));
    }

    /**
     * The interfaces a type declares it implements, in the order of its implements clause.
     *
     * <p>The declaring end is the type, so this keys on the type where {@link #unionMembers} keys on
     * the union. That asymmetry is why the two are separate relations: each keys on the end that
     * declares it, each references that end, and neither needs a discriminator to say which it is.
     * {@code graphql_poly_member} unions them for the readers that take either.
     *
     * <p>The position orders an interface's implementors, so it partitions by the interface rather
     * than by the type: a reader asking who implements {@code Node} wants them in the order the
     * corpus declares them. A mapping-constant fingerprint digests a list in this order, so the
     * numbering is a fact consumers depend on rather than a presentation choice.
     *
     * <p>The one anchor whose scope reaches past the types in scope: an implementor no touched
     * coordinate names keeps the declarations the relation already holds, so its merge order is read
     * there, and a type in scope's from the stage.
     */
    private static Select<?> implementsInterfaces(String graph) {
        var i = GRAPHQL_AST_IMPLEMENTS_ENTRY;
        var m = GRAPHQL_TYPE_DECLARATION;
        var t = GRAPHQL_IMPLEMENTS_INTERFACE;
        var declarations = DSL.select(at("sm", m.TYPE_NAME), at("sm", m.SOURCE_NAME),
                at("sm", m.SOURCE_LINE), at("sm", m.SOURCE_COLUMN), at("sm", m.MERGE_ORDINAL))
            .from(RuleText.staged(m).as("sm"))
            .unionAll(DSL.select(m.TYPE_NAME, m.SOURCE_NAME, m.SOURCE_LINE, m.SOURCE_COLUMN, m.MERGE_ORDINAL)
                .from(m)
                .where(m.GRAPH_NAME.eq(graph)).andNot(typeInScope(m.TYPE_NAME)))
            .asTable("m");
        var ranked = DSL
            .select(i.TYPE_NAME, i.INTERFACE_NAME, i.PARENT_LINE, i.PARENT_COLUMN, i.SOURCE_NAME,
                i.SOURCE_LINE, i.SOURCE_COLUMN,
                rowNumber().over(partitionBy(i.TYPE_NAME, i.INTERFACE_NAME).orderBy(
                    declarations.field(m.MERGE_ORDINAL).asc(), i.SOURCE_LINE.asc(),
                    i.SOURCE_COLUMN.asc())).as(RANK),
                rowNumber().over(partitionBy(i.INTERFACE_NAME).orderBy(
                    declarations.field(m.MERGE_ORDINAL).asc(), i.SOURCE_LINE.asc(),
                    i.SOURCE_COLUMN.asc())).as(ORDINAL))
            .from(i)
            .join(declarations).on(declarations.field(m.TYPE_NAME).eq(i.TYPE_NAME))
                .and(declarations.field(m.SOURCE_NAME).eq(i.SOURCE_NAME))
                .and(declarations.field(m.SOURCE_LINE).eq(i.PARENT_LINE))
                .and(declarations.field(m.SOURCE_COLUMN).eq(i.PARENT_COLUMN))
            .where(i.GRAPH_NAME.eq(graph)).and(interfaceInScope(i.INTERFACE_NAME))
            .asTable("ranked");
        return DSL.select(val(graph, t.GRAPH_NAME), ranked.field(i.TYPE_NAME),
                ranked.field(i.INTERFACE_NAME), ranked.field(ORDINAL),
                ranked.field(i.PARENT_LINE), ranked.field(i.PARENT_COLUMN),
                ranked.field(i.SOURCE_NAME), ranked.field(i.SOURCE_LINE),
                ranked.field(i.SOURCE_COLUMN),
                val(graph, t.SITE_GRAPH_REF), ranked.field(i.SOURCE_NAME),
                ranked.field(i.SOURCE_LINE), ranked.field(i.SOURCE_COLUMN),
                val(graph, t.DECLARATION_GRAPH_REF), ranked.field(i.TYPE_NAME), ranked.field(i.SOURCE_NAME),
                ranked.field(i.PARENT_LINE), ranked.field(i.PARENT_COLUMN))
            .from(ranked).where(ranked.field(RANK).eq(1));
    }

    /**
     * The directive vocabulary the corpus declares, one row per name.
     *
     * <p>The second and last place {@code store_source.mtime} is joined. A directive has no
     * extension form, so there is no {@code merge_ordinal} to inherit and no declaration relation to
     * inherit it from: two documents declaring one directive are simply two declarations, and which
     * of them the corpus honours is the reading order, the same rule the named types take.
     */
    private static Select<?> directives(String graph) {
        var d = GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY;
        var s = STORE_SOURCE;
        var t = GRAPHQL_DIRECTIVE;
        var ranked = DSL
            .select(d.NAME, d.REPEATABLE, d.DESCRIPTION, d.SOURCE_NAME, d.SOURCE_LINE,
                d.SOURCE_COLUMN,
                rowNumber().over(partitionBy(d.NAME).orderBy(
                    s.MTIME.asc(),
                    d.SOURCE_NAME.asc(), d.SOURCE_LINE.asc(), d.SOURCE_COLUMN.asc())).as(RANK))
            .from(d).join(s).on(s.SOURCE_NAME.eq(d.SOURCE_NAME))
            .where(d.GRAPH_NAME.eq(graph)).and(directiveInScope(d.NAME))
            .asTable("ranked");
        return DSL.select(val(graph, t.GRAPH_NAME), ranked.field(d.NAME), ranked.field(d.REPEATABLE),
                ranked.field(d.DESCRIPTION), ranked.field(d.SOURCE_NAME),
                ranked.field(d.SOURCE_LINE), ranked.field(d.SOURCE_COLUMN),
                val(graph, t.SITE_GRAPH_REF), ranked.field(d.SOURCE_NAME),
                ranked.field(d.SOURCE_LINE), ranked.field(d.SOURCE_COLUMN))
            .from(ranked).where(ranked.field(RANK).eq(1));
    }

    /**
     * The directives staged above, under the alias {@code w}: the declaration of each directive in
     * scope that the corpus honours.
     */
    private static Table<?> stagedDirectives() {
        return RuleText.staged(GRAPHQL_DIRECTIVE).as("w");
    }

    /**
     * Where each directive may be written, which the key is and the payload is not.
     *
     * <p>Read from the declaration that won rather than from every declaration of the name. Two
     * documents declaring one directive at different locations are one vocabulary entry, and taking
     * the union of both would give it locations no single declaration granted. Joining through
     * {@code graphql_directive}'s own position, as staged, is what says "the one the corpus
     * honours", and it is why this needs no ordering of its own, nor a scope: the stage holds the
     * directives in scope and no other.
     */
    private static Select<?> directiveLocations(String graph) {
        var l = GRAPHQL_AST_DIRECTIVE_LOCATION_ENTRY;
        var w = GRAPHQL_DIRECTIVE;
        var t = GRAPHQL_DIRECTIVE_LOCATION;
        return DSL.selectDistinct(val(graph, t.GRAPH_NAME), at("w", w.DIRECTIVE_NAME), l.LOCATION)
            .from(l)
            .join(stagedDirectives()).on(at("w", w.SOURCE_NAME).eq(l.SOURCE_NAME))
                .and(at("w", w.SOURCE_LINE).eq(l.PARENT_LINE))
                .and(at("w", w.SOURCE_COLUMN).eq(l.PARENT_COLUMN))
            .where(l.GRAPH_NAME.eq(graph));
    }

    /**
     * A directive's arguments, in the order they were written inside the declaration that won.
     *
     * <p>Ordered by position alone, which is all one declaration needs: reaching them through
     * {@code graphql_directive}'s stage has already settled which declaration that is, so nothing
     * here reads a modification time.
     */
    private static Select<?> directiveArguments(String graph) {
        var a = GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY;
        var w = GRAPHQL_DIRECTIVE;
        var t = GRAPHQL_DIRECTIVE_ARGUMENT;
        var ranked = DSL
            .select(at("w", w.DIRECTIVE_NAME).as(DIRECTIVE_NAME), a.NAME.as(ARGUMENT_NAME), a.TYPE_SDL,
                a.NAMED_TYPE, a.ITEM_NON_NULL, a.LIST_DEPTH, a.DEFAULT_VALUE_SDL,
                a.DESCRIPTION, a.SOURCE_NAME, a.SOURCE_LINE, a.SOURCE_COLUMN,
                rowNumber().over(partitionBy(at("w", w.DIRECTIVE_NAME), a.NAME).orderBy(
                    a.SOURCE_LINE.asc(), a.SOURCE_COLUMN.asc())).as(RANK),
                rowNumber().over(partitionBy(at("w", w.DIRECTIVE_NAME)).orderBy(
                    a.SOURCE_LINE.asc(), a.SOURCE_COLUMN.asc())).minus(inline(1)).as(ORDINAL))
            .from(a)
            .join(stagedDirectives()).on(at("w", w.SOURCE_NAME).eq(a.SOURCE_NAME))
                .and(at("w", w.SOURCE_LINE).eq(a.PARENT_LINE))
                .and(at("w", w.SOURCE_COLUMN).eq(a.PARENT_COLUMN))
            .where(a.GRAPH_NAME.eq(graph))
            .asTable("ranked");
        return DSL.select(val(graph, t.GRAPH_NAME), ranked.field(DIRECTIVE_NAME),
                ranked.field(ARGUMENT_NAME), ranked.field(ORDINAL),
                ranked.field(a.TYPE_SDL), ranked.field(a.NAMED_TYPE),
                ranked.field(a.ITEM_NON_NULL),
                ranked.field(a.LIST_DEPTH), ranked.field(a.DEFAULT_VALUE_SDL), ranked.field(a.DESCRIPTION),
                ranked.field(a.SOURCE_NAME), ranked.field(a.SOURCE_LINE),
                ranked.field(a.SOURCE_COLUMN),
                val(graph, t.SITE_GRAPH_REF), ranked.field(a.SOURCE_NAME),
                ranked.field(a.SOURCE_LINE), ranked.field(a.SOURCE_COLUMN))
            .from(ranked).where(ranked.field(RANK).eq(1));
    }

    /**
     * Which type answers each operation, written or assumed.
     *
     * <p>One statement over both arms, ranked, rather than two with the second checking what the
     * first left. A {@code schema} block binds an operation outright and that binding wins. Only where
     * the documents write no schema definition does an object type named for the operation become
     * that operation's root, by the specification's own convention: a written definition states the
     * schema's roots, so an operation it leaves out has none, whatever a type is called. A schema
     * extension is no definition, so beside one alone the convention still answers what the extension
     * does not bind. Making the spelled arm sort first says exactly that, and says
     * it without either statement reading what the other wrote: a guard that queries the table it is
     * inserting into is correct only while the statements run in one order, and nothing in the
     * relation records that they did.
     *
     * <p>The convention row carries no position, and its three provenance columns are null for the
     * reason the relation's comment gives: no SDL line spells the binding, so there is nowhere to
     * point. That is also how a reader tells the two apart without a discriminator.
     *
     * <p>An operation the author spelled that is none of the three is dropped rather than written.
     * The entry transcribes whatever was written and this vocabulary is the specification's, so a
     * corpus naming a fourth operation is a corpus with a problem recorded elsewhere, not a reason
     * for every anchor in the graph to fail.
     */
    private static Select<?> rootOperations(String graph) {
        var o = GRAPHQL_AST_OPERATION_TYPE_DEFINITION_ENTRY;
        var d = GRAPHQL_AST_TYPE_DECLARATION_ENTRY;
        var s = STORE_SOURCE;
        var t = GRAPHQL_ROOT_OPERATION;

        var spelled = DSL
            .select(upper(o.OPERATION).as(OPERATION), o.TYPE_NAME.as(TYPE_NAME),
                o.SOURCE_NAME.as(SITE_NAME), o.SOURCE_LINE.as(SITE_LINE),
                o.SOURCE_COLUMN.as(SITE_COLUMN), inline(0).as(PRECEDENCE),
                s.MTIME.as(MTIME))
            .from(o).join(s).on(s.SOURCE_NAME.eq(o.SOURCE_NAME))
            .where(o.GRAPH_NAME.eq(graph))
            .and(upper(o.OPERATION).in(CONVENTION_ROOTS.keySet()));

        // The convention's own arm: a declared object type whose name is the operation's, carrying
        // no position because no line spells the binding, and sorting after anything spelled. It
        // answers only in a graph whose documents write no schema definition.
        var sd = GRAPHQL_AST_SCHEMA_DEFINITION_ENTRY;
        var byConvention = DSL
            .select(operationOf(d.NAME).as(OPERATION), d.NAME, castNull(t.SOURCE_NAME),
                castNull(t.SOURCE_LINE), castNull(t.SOURCE_COLUMN), inline(1).as(PRECEDENCE),
                s.MTIME.as(MTIME))
            .from(d).join(s).on(s.SOURCE_NAME.eq(d.SOURCE_NAME))
            .where(d.GRAPH_NAME.eq(graph))
            .and(d.KIND.eq(inline("OBJECT")))
            .and(d.NAME.in(CONVENTION_ROOTS.values()))
            .andNotExists(selectOne().from(sd)
                .where(sd.GRAPH_NAME.eq(graph))
                .and(sd.IS_EXTENSION.isFalse()));

        var candidates = spelled.unionAll(byConvention).asTable("candidates");
        var ranked = DSL
            .select(candidates.asterisk(),
                rowNumber().over(partitionBy(candidates.field(OPERATION)).orderBy(
                    candidates.field(PRECEDENCE).asc(), candidates.field(MTIME).asc(),
                    candidates.field(SITE_NAME).asc(), candidates.field(SITE_LINE).asc(),
                    candidates.field(SITE_COLUMN).asc())).as(RANK))
            .from(candidates)
            .asTable("ranked");

        return DSL.select(val(graph, t.GRAPH_NAME), ranked.field(OPERATION), ranked.field(TYPE_NAME),
                ranked.field(SITE_NAME), ranked.field(SITE_LINE), ranked.field(SITE_COLUMN),
                val(graph, t.SITE_GRAPH_REF), ranked.field(SITE_NAME),
                ranked.field(SITE_LINE), ranked.field(SITE_COLUMN))
            .from(ranked).where(ranked.field(RANK).eq(1));
    }


    /**
     * Every directive an author applied, at the coordinate they applied it to.
     *
     * <p>One relation, where this was five. The five stated one fact and keyed it five ways because
     * each carried its site's decomposed key, three columns at the schema block and seven at a
     * field argument; none of them carried the coordinate, which is the one thing every site has.
     * The entry relations had already collapsed both halves of the join this needs:
     * {@code graphql_ast_directive_application_entry} is the supertype over the five application
     * kinds, and {@code graphql_ast_element_entry} says what coordinate a written position
     * declares. So the site is one join and not five, and the application is what the author wrote
     * rather than where they happened to write it.
     *
     * <p>The ordinal is the repeat, numbered from zero within one coordinate and one directive
     * name. A directive is not repeatable unless its definition says so, so on almost every
     * application it is zero and the column exists for the ones that are.
     *
     * <p>What orders a repeat is the only thing the five sites did not share, and it is why the
     * element entry states the declaration it was written inside. A repeat is numbered in the order the
     * declarations carrying it merge, which is a property of the type declaration the application
     * sits inside, one to three parent hops up depending on the site. The schema block sits inside
     * no type declaration and is ordered by its file's age instead, which is {@link
     * #rootOperations}'s rule; here that is the same ORDER BY rather than a second arm, the merge
     * ordinal being null for exactly those rows and the coordinate {@code $schema} never sharing a
     * partition with one that has it. The declarations are read from their stage: a touched
     * coordinate's type is touched too, a document naming the one naming the other.
     *
     * <p>No rank filter, where the declaration anchors take rank one. Two documents applying one
     * directive to one type are two applications and the corpus has both; which of two declarations
     * of a name survives is a different question, and it is settled before this reads.
     */
    private static Select<?> directiveApplications(String graph) {
        var a = GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY;
        var n = GRAPHQL_AST_ENTRY;
        var e = GRAPHQL_AST_ELEMENT_ENTRY;
        var m = GRAPHQL_TYPE_DECLARATION;
        var s = STORE_SOURCE;
        var t = GRAPHQL_DIRECTIVE_APPLICATION;
        var candidates = DSL
            .select(e.COORDINATE.as(COORDINATE), a.NAME.as(DIRECTIVE_NAME),
                a.SOURCE_NAME.as(SITE_NAME), a.SOURCE_LINE.as(SITE_LINE),
                a.SOURCE_COLUMN.as(SITE_COLUMN),
                at("m", m.MERGE_ORDINAL).as(MERGE_ORDINAL),
                s.MTIME.as(MTIME))
            .from(a)
            // The application's own entry row, for the parent hop that names the site it was
            // written on. The application relation carries the name and nothing else, the parent
            // being a fact about every entry and held once in the supertype.
            .join(n).on(n.GRAPH_NAME.eq(a.GRAPH_NAME), n.SOURCE_NAME.eq(a.SOURCE_NAME),
                n.SOURCE_LINE.eq(a.SOURCE_LINE), n.SOURCE_COLUMN.eq(a.SOURCE_COLUMN))
            .join(e).on(e.GRAPH_NAME.eq(a.GRAPH_NAME), e.SOURCE_NAME.eq(a.SOURCE_NAME),
                e.SOURCE_LINE.eq(n.PARENT_LINE), e.SOURCE_COLUMN.eq(n.PARENT_COLUMN))
            // Outer, because the schema block reaches a declaration that is not a type and has no
            // merge ordinal to read. Its rows sort by the file's age below, and a null here is
            // what says so rather than a branch.
            .leftJoin(stagedDeclarations()).on(at("m", m.SOURCE_NAME).eq(e.SOURCE_NAME),
                at("m", m.SOURCE_LINE).eq(e.DECLARATION_LINE),
                at("m", m.SOURCE_COLUMN).eq(e.DECLARATION_COLUMN))
            .join(s).on(s.SOURCE_NAME.eq(a.SOURCE_NAME))
            .where(a.GRAPH_NAME.eq(graph)).and(touched(e.COORDINATE))
            .asTable("candidates");
        var ranked = DSL
            .select(candidates.asterisk(),
                rowNumber().over(partitionBy(candidates.field(COORDINATE),
                        candidates.field(DIRECTIVE_NAME)).orderBy(
                        candidates.field(MERGE_ORDINAL).asc(), candidates.field(MTIME).asc(),
                        candidates.field(SITE_NAME).asc(), candidates.field(SITE_LINE).asc(),
                        candidates.field(SITE_COLUMN).asc()))
                    .minus(inline(1)).as(ORDINAL))
            .from(candidates)
            .asTable("ranked");
        return DSL.select(val(graph, t.GRAPH_NAME), ranked.field(COORDINATE),
                ranked.field(DIRECTIVE_NAME), ranked.field(ORDINAL), ranked.field(SITE_NAME),
                ranked.field(SITE_LINE), ranked.field(SITE_COLUMN),
                val(graph, t.SITE_GRAPH_REF), ranked.field(SITE_NAME),
                ranked.field(SITE_LINE), ranked.field(SITE_COLUMN))
            .from(ranked);
    }

    /**
     * The arguments an author passed to an application, joined to the application by the position
     * of the at sign they were written inside, which is the key that anchor already carries, so the
     * ordinal a repeat took is read rather than counted a second time.
     *
     * <p>One relation for the same reason the applications are one: the five this replaces
     * differed only in the site key they copied down from their parent.
     *
     * <p>Read off the applications' stage, which holds this reading's applications and no other: a
     * directive replaced in place leaves the application it displaced in the relation until the
     * prune, and an argument that matched it there would outlive its own directive.
     *
     * <p>An argument is named once inside one application, so the key is the application's plus the
     * name; a document naming one twice is a schema problem, and the later of the two is kept rather
     * than the row refused.
     */
    private static Select<?> directiveApplicationArguments(String graph) {
        var g = GRAPHQL_AST_APPLIED_ARGUMENT_ENTRY;
        var n = GRAPHQL_AST_ENTRY;
        var d = GRAPHQL_DIRECTIVE_APPLICATION;
        var t = GRAPHQL_DIRECTIVE_APPLICATION_ARG;
        var ranked = DSL
            .select(at("d", d.COORDINATE), at("d", d.DIRECTIVE_NAME), at("d", d.ORDINAL), g.NAME,
                g.VALUE_SDL,
                rowNumber().over(partitionBy(at("d", d.COORDINATE), at("d", d.DIRECTIVE_NAME),
                    at("d", d.ORDINAL), g.NAME).orderBy(g.SOURCE_LINE.desc(), g.SOURCE_COLUMN.desc()))
                    .as(RANK))
            .from(RuleText.staged(d).as("d"))
            // Through the supertype, whose parent position its foreign key indexes: an applied
            // argument's own relation carries the at sign's position in no key, so reached by it
            // directly every staged application would scan every argument the graph holds.
            .join(n).on(n.GRAPH_NAME.eq(graph))
                .and(n.SOURCE_NAME.eq(at("d", d.SOURCE_NAME)))
                .and(n.PARENT_LINE.eq(at("d", d.SOURCE_LINE)))
                .and(n.PARENT_COLUMN.eq(at("d", d.SOURCE_COLUMN)))
            .join(g).on(g.GRAPH_NAME.eq(n.GRAPH_NAME), g.SOURCE_NAME.eq(n.SOURCE_NAME),
                g.SOURCE_LINE.eq(n.SOURCE_LINE), g.SOURCE_COLUMN.eq(n.SOURCE_COLUMN))
            .asTable("ranked");
        return DSL.select(val(graph, t.GRAPH_NAME), ranked.field(d.COORDINATE),
                ranked.field(d.DIRECTIVE_NAME), ranked.field(d.ORDINAL), ranked.field(g.NAME),
                ranked.field(g.VALUE_SDL))
            .from(ranked).where(ranked.field(RANK).eq(1));
    }

    /** The operation a conventionally-named type answers, as a case over the three names. */
    private static Field<String> operationOf(Field<String> typeName) {
        var name = CONVENTION_ROOTS.entrySet().iterator();
        var first = name.next();
        var second = name.next();
        var third = name.next();
        return choose(typeName)
            .when(inline(first.getValue()), inline(first.getKey()))
            .when(inline(second.getValue()), inline(second.getKey()))
            .otherwise(inline(third.getKey()));
    }

    /**
     * The type name each operation takes when no {@code schema} block binds it, which the
     * specification fixes rather than the author.
     */
    private static final Map<String, String> CONVENTION_ROOTS = Map.of(
        "QUERY", "Query", "MUTATION", "Mutation", "SUBSCRIPTION", "Subscription");

    /**
     * Every anchor relation, in the order its stage is filled and merged: a relation after every one
     * its keys name, and after every one whose stage its rule reads. Pruned in the reverse order,
     * leaf to root. Listed rather than found by prefix: an anchor staged here and missing from the
     * list would keep rows the corpus stopped declaring.
     */
    private static final List<Anchor> ANCHORS = List.of(
        new Anchor(GRAPHQL_ELEMENT, List.of(GRAPHQL_ELEMENT.GRAPH_NAME, GRAPHQL_ELEMENT.COORDINATE),
            List.of(GRAPHQL_ELEMENT.GRAPH_NAME, GRAPHQL_ELEMENT.COORDINATE, GRAPHQL_ELEMENT.ELEMENT_KIND),
            GraphQLAstCapture::elements),
        new Anchor(GRAPHQL_TYPE_ELEMENT, List.of(GRAPHQL_TYPE_ELEMENT.GRAPH_NAME, GRAPHQL_TYPE_ELEMENT.TYPE_NAME),
            List.of(GRAPHQL_TYPE_ELEMENT.GRAPH_NAME, GRAPHQL_TYPE_ELEMENT.TYPE_NAME),
            GraphQLAstCapture::typeElements),
        new Anchor(GRAPHQL_FIELD_ELEMENT, List.of(GRAPHQL_FIELD_ELEMENT.GRAPH_NAME,
                GRAPHQL_FIELD_ELEMENT.TYPE_NAME, GRAPHQL_FIELD_ELEMENT.FIELD_NAME),
            List.of(GRAPHQL_FIELD_ELEMENT.GRAPH_NAME, GRAPHQL_FIELD_ELEMENT.TYPE_NAME,
                GRAPHQL_FIELD_ELEMENT.FIELD_NAME),
            GraphQLAstCapture::fieldElements),
        new Anchor(GRAPHQL_ENUM_VALUE_ELEMENT, List.of(GRAPHQL_ENUM_VALUE_ELEMENT.GRAPH_NAME,
                GRAPHQL_ENUM_VALUE_ELEMENT.TYPE_NAME, GRAPHQL_ENUM_VALUE_ELEMENT.VALUE_NAME),
            List.of(GRAPHQL_ENUM_VALUE_ELEMENT.GRAPH_NAME, GRAPHQL_ENUM_VALUE_ELEMENT.TYPE_NAME,
                GRAPHQL_ENUM_VALUE_ELEMENT.VALUE_NAME),
            GraphQLAstCapture::enumValueElements),
        new Anchor(GRAPHQL_ARGUMENT_ELEMENT, List.of(GRAPHQL_ARGUMENT_ELEMENT.GRAPH_NAME,
                GRAPHQL_ARGUMENT_ELEMENT.TYPE_NAME, GRAPHQL_ARGUMENT_ELEMENT.FIELD_NAME,
                GRAPHQL_ARGUMENT_ELEMENT.ARGUMENT_NAME),
            List.of(GRAPHQL_ARGUMENT_ELEMENT.GRAPH_NAME, GRAPHQL_ARGUMENT_ELEMENT.TYPE_NAME,
                GRAPHQL_ARGUMENT_ELEMENT.FIELD_NAME, GRAPHQL_ARGUMENT_ELEMENT.ARGUMENT_NAME),
            GraphQLAstCapture::argumentElements),
        new Anchor(GRAPHQL_DIRECTIVE_ELEMENT, List.of(GRAPHQL_DIRECTIVE_ELEMENT.GRAPH_NAME,
                GRAPHQL_DIRECTIVE_ELEMENT.DIRECTIVE_NAME),
            List.of(GRAPHQL_DIRECTIVE_ELEMENT.GRAPH_NAME, GRAPHQL_DIRECTIVE_ELEMENT.DIRECTIVE_NAME),
            GraphQLAstCapture::directiveElements),
        new Anchor(GRAPHQL_DIRECTIVE_ARGUMENT_ELEMENT, List.of(GRAPHQL_DIRECTIVE_ARGUMENT_ELEMENT.GRAPH_NAME,
                GRAPHQL_DIRECTIVE_ARGUMENT_ELEMENT.DIRECTIVE_NAME, GRAPHQL_DIRECTIVE_ARGUMENT_ELEMENT.ARGUMENT_NAME),
            List.of(GRAPHQL_DIRECTIVE_ARGUMENT_ELEMENT.GRAPH_NAME, GRAPHQL_DIRECTIVE_ARGUMENT_ELEMENT.DIRECTIVE_NAME,
                GRAPHQL_DIRECTIVE_ARGUMENT_ELEMENT.ARGUMENT_NAME),
            GraphQLAstCapture::directiveArgumentElements),
        new Anchor(GRAPHQL_TYPE_DECLARATION, List.of(GRAPHQL_TYPE_DECLARATION.GRAPH_NAME,
                GRAPHQL_TYPE_DECLARATION.TYPE_NAME, GRAPHQL_TYPE_DECLARATION.SOURCE_NAME,
                GRAPHQL_TYPE_DECLARATION.SOURCE_LINE, GRAPHQL_TYPE_DECLARATION.SOURCE_COLUMN),
            List.of(GRAPHQL_TYPE_DECLARATION.GRAPH_NAME, GRAPHQL_TYPE_DECLARATION.TYPE_NAME,
                GRAPHQL_TYPE_DECLARATION.SOURCE_NAME, GRAPHQL_TYPE_DECLARATION.SOURCE_LINE,
                GRAPHQL_TYPE_DECLARATION.SOURCE_COLUMN, GRAPHQL_TYPE_DECLARATION.MERGE_ORDINAL,
                GRAPHQL_TYPE_DECLARATION.IS_EXTENSION, GRAPHQL_TYPE_DECLARATION.KIND),
            GraphQLAstCapture::typeDeclarations),
        new Anchor(GRAPHQL_TYPE, List.of(GRAPHQL_TYPE.GRAPH_NAME, GRAPHQL_TYPE.TYPE_NAME),
            List.of(GRAPHQL_TYPE.GRAPH_NAME, GRAPHQL_TYPE.TYPE_NAME, GRAPHQL_TYPE.KIND,
                GRAPHQL_TYPE.DESCRIPTION),
            GraphQLAstCapture::types),
        new Anchor(GRAPHQL_FIELD, List.of(GRAPHQL_FIELD.GRAPH_NAME, GRAPHQL_FIELD.TYPE_NAME,
                GRAPHQL_FIELD.FIELD_NAME),
            List.of(GRAPHQL_FIELD.GRAPH_NAME, GRAPHQL_FIELD.TYPE_NAME, GRAPHQL_FIELD.FIELD_NAME,
                GRAPHQL_FIELD.ORDINAL, GRAPHQL_FIELD.DECLARATION_LINE, GRAPHQL_FIELD.DECLARATION_COLUMN,
                GRAPHQL_FIELD.TYPE_SDL, GRAPHQL_FIELD.NAMED_TYPE,
                GRAPHQL_FIELD.ITEM_NON_NULL, GRAPHQL_FIELD.LIST_DEPTH, GRAPHQL_FIELD.DEFAULT_VALUE_SDL,
                GRAPHQL_FIELD.DESCRIPTION, GRAPHQL_FIELD.SOURCE_NAME, GRAPHQL_FIELD.SOURCE_LINE,
                GRAPHQL_FIELD.SOURCE_COLUMN,
                GRAPHQL_FIELD.SITE_GRAPH_REF, GRAPHQL_FIELD.SITE_SOURCE_REF, GRAPHQL_FIELD.SITE_LINE_REF,
                GRAPHQL_FIELD.SITE_COLUMN_REF,
                GRAPHQL_FIELD.DECLARATION_GRAPH_REF, GRAPHQL_FIELD.DECLARATION_TYPE_REF,
                GRAPHQL_FIELD.DECLARATION_SOURCE_REF, GRAPHQL_FIELD.DECLARATION_LINE_REF,
                GRAPHQL_FIELD.DECLARATION_COLUMN_REF),
            GraphQLAstCapture::fields),
        new Anchor(GRAPHQL_ENUM_VALUE, List.of(GRAPHQL_ENUM_VALUE.GRAPH_NAME, GRAPHQL_ENUM_VALUE.TYPE_NAME,
                GRAPHQL_ENUM_VALUE.VALUE_NAME),
            List.of(GRAPHQL_ENUM_VALUE.GRAPH_NAME, GRAPHQL_ENUM_VALUE.TYPE_NAME, GRAPHQL_ENUM_VALUE.VALUE_NAME,
                GRAPHQL_ENUM_VALUE.ORDINAL, GRAPHQL_ENUM_VALUE.DECLARATION_LINE,
                GRAPHQL_ENUM_VALUE.DECLARATION_COLUMN, GRAPHQL_ENUM_VALUE.DESCRIPTION,
                GRAPHQL_ENUM_VALUE.SOURCE_NAME, GRAPHQL_ENUM_VALUE.SOURCE_LINE, GRAPHQL_ENUM_VALUE.SOURCE_COLUMN,
                GRAPHQL_ENUM_VALUE.SITE_GRAPH_REF, GRAPHQL_ENUM_VALUE.SITE_SOURCE_REF,
                GRAPHQL_ENUM_VALUE.SITE_LINE_REF, GRAPHQL_ENUM_VALUE.SITE_COLUMN_REF,
                GRAPHQL_ENUM_VALUE.DECLARATION_GRAPH_REF, GRAPHQL_ENUM_VALUE.DECLARATION_TYPE_REF,
                GRAPHQL_ENUM_VALUE.DECLARATION_SOURCE_REF, GRAPHQL_ENUM_VALUE.DECLARATION_LINE_REF,
                GRAPHQL_ENUM_VALUE.DECLARATION_COLUMN_REF),
            GraphQLAstCapture::enumValues),
        new Anchor(GRAPHQL_ARGUMENT, List.of(GRAPHQL_ARGUMENT.GRAPH_NAME, GRAPHQL_ARGUMENT.TYPE_NAME,
                GRAPHQL_ARGUMENT.FIELD_NAME, GRAPHQL_ARGUMENT.ARGUMENT_NAME),
            List.of(GRAPHQL_ARGUMENT.GRAPH_NAME, GRAPHQL_ARGUMENT.TYPE_NAME, GRAPHQL_ARGUMENT.FIELD_NAME,
                GRAPHQL_ARGUMENT.ARGUMENT_NAME, GRAPHQL_ARGUMENT.ORDINAL, GRAPHQL_ARGUMENT.TYPE_SDL,
                GRAPHQL_ARGUMENT.NAMED_TYPE, GRAPHQL_ARGUMENT.ITEM_NON_NULL,
                GRAPHQL_ARGUMENT.LIST_DEPTH, GRAPHQL_ARGUMENT.DEFAULT_VALUE_SDL, GRAPHQL_ARGUMENT.DESCRIPTION,
                GRAPHQL_ARGUMENT.SOURCE_NAME, GRAPHQL_ARGUMENT.SOURCE_LINE, GRAPHQL_ARGUMENT.SOURCE_COLUMN,
                GRAPHQL_ARGUMENT.SITE_GRAPH_REF, GRAPHQL_ARGUMENT.SITE_SOURCE_REF,
                GRAPHQL_ARGUMENT.SITE_LINE_REF, GRAPHQL_ARGUMENT.SITE_COLUMN_REF),
            GraphQLAstCapture::fieldArguments),
        new Anchor(GRAPHQL_UNION_MEMBER, List.of(GRAPHQL_UNION_MEMBER.GRAPH_NAME, GRAPHQL_UNION_MEMBER.UNION_NAME,
                GRAPHQL_UNION_MEMBER.MEMBER_TYPE_NAME),
            List.of(GRAPHQL_UNION_MEMBER.GRAPH_NAME, GRAPHQL_UNION_MEMBER.UNION_NAME,
                GRAPHQL_UNION_MEMBER.MEMBER_TYPE_NAME, GRAPHQL_UNION_MEMBER.POSITION,
                GRAPHQL_UNION_MEMBER.DECLARATION_LINE, GRAPHQL_UNION_MEMBER.DECLARATION_COLUMN,
                GRAPHQL_UNION_MEMBER.SOURCE_NAME, GRAPHQL_UNION_MEMBER.SOURCE_LINE,
                GRAPHQL_UNION_MEMBER.SOURCE_COLUMN,
                GRAPHQL_UNION_MEMBER.SITE_GRAPH_REF, GRAPHQL_UNION_MEMBER.SITE_SOURCE_REF,
                GRAPHQL_UNION_MEMBER.SITE_LINE_REF, GRAPHQL_UNION_MEMBER.SITE_COLUMN_REF,
                GRAPHQL_UNION_MEMBER.DECLARATION_GRAPH_REF, GRAPHQL_UNION_MEMBER.DECLARATION_TYPE_REF,
                GRAPHQL_UNION_MEMBER.DECLARATION_SOURCE_REF, GRAPHQL_UNION_MEMBER.DECLARATION_LINE_REF,
                GRAPHQL_UNION_MEMBER.DECLARATION_COLUMN_REF),
            GraphQLAstCapture::unionMembers),
        new Anchor(GRAPHQL_IMPLEMENTS_INTERFACE, List.of(GRAPHQL_IMPLEMENTS_INTERFACE.GRAPH_NAME,
                GRAPHQL_IMPLEMENTS_INTERFACE.TYPE_NAME, GRAPHQL_IMPLEMENTS_INTERFACE.INTERFACE_NAME),
            List.of(GRAPHQL_IMPLEMENTS_INTERFACE.GRAPH_NAME, GRAPHQL_IMPLEMENTS_INTERFACE.TYPE_NAME,
                GRAPHQL_IMPLEMENTS_INTERFACE.INTERFACE_NAME, GRAPHQL_IMPLEMENTS_INTERFACE.POSITION,
                GRAPHQL_IMPLEMENTS_INTERFACE.DECLARATION_LINE, GRAPHQL_IMPLEMENTS_INTERFACE.DECLARATION_COLUMN,
                GRAPHQL_IMPLEMENTS_INTERFACE.SOURCE_NAME, GRAPHQL_IMPLEMENTS_INTERFACE.SOURCE_LINE,
                GRAPHQL_IMPLEMENTS_INTERFACE.SOURCE_COLUMN,
                GRAPHQL_IMPLEMENTS_INTERFACE.SITE_GRAPH_REF, GRAPHQL_IMPLEMENTS_INTERFACE.SITE_SOURCE_REF,
                GRAPHQL_IMPLEMENTS_INTERFACE.SITE_LINE_REF, GRAPHQL_IMPLEMENTS_INTERFACE.SITE_COLUMN_REF,
                GRAPHQL_IMPLEMENTS_INTERFACE.DECLARATION_GRAPH_REF, GRAPHQL_IMPLEMENTS_INTERFACE.DECLARATION_TYPE_REF,
                GRAPHQL_IMPLEMENTS_INTERFACE.DECLARATION_SOURCE_REF,
                GRAPHQL_IMPLEMENTS_INTERFACE.DECLARATION_LINE_REF,
                GRAPHQL_IMPLEMENTS_INTERFACE.DECLARATION_COLUMN_REF),
            GraphQLAstCapture::implementsInterfaces),
        new Anchor(GRAPHQL_DIRECTIVE, List.of(GRAPHQL_DIRECTIVE.GRAPH_NAME, GRAPHQL_DIRECTIVE.DIRECTIVE_NAME),
            List.of(GRAPHQL_DIRECTIVE.GRAPH_NAME, GRAPHQL_DIRECTIVE.DIRECTIVE_NAME, GRAPHQL_DIRECTIVE.REPEATABLE,
                GRAPHQL_DIRECTIVE.DESCRIPTION, GRAPHQL_DIRECTIVE.SOURCE_NAME, GRAPHQL_DIRECTIVE.SOURCE_LINE,
                GRAPHQL_DIRECTIVE.SOURCE_COLUMN,
                GRAPHQL_DIRECTIVE.SITE_GRAPH_REF, GRAPHQL_DIRECTIVE.SITE_SOURCE_REF,
                GRAPHQL_DIRECTIVE.SITE_LINE_REF, GRAPHQL_DIRECTIVE.SITE_COLUMN_REF),
            GraphQLAstCapture::directives),
        new Anchor(GRAPHQL_DIRECTIVE_LOCATION, List.of(GRAPHQL_DIRECTIVE_LOCATION.GRAPH_NAME,
                GRAPHQL_DIRECTIVE_LOCATION.DIRECTIVE_NAME, GRAPHQL_DIRECTIVE_LOCATION.LOCATION),
            List.of(GRAPHQL_DIRECTIVE_LOCATION.GRAPH_NAME, GRAPHQL_DIRECTIVE_LOCATION.DIRECTIVE_NAME,
                GRAPHQL_DIRECTIVE_LOCATION.LOCATION),
            GraphQLAstCapture::directiveLocations),
        new Anchor(GRAPHQL_DIRECTIVE_ARGUMENT, List.of(GRAPHQL_DIRECTIVE_ARGUMENT.GRAPH_NAME,
                GRAPHQL_DIRECTIVE_ARGUMENT.DIRECTIVE_NAME, GRAPHQL_DIRECTIVE_ARGUMENT.ARGUMENT_NAME),
            List.of(GRAPHQL_DIRECTIVE_ARGUMENT.GRAPH_NAME, GRAPHQL_DIRECTIVE_ARGUMENT.DIRECTIVE_NAME,
                GRAPHQL_DIRECTIVE_ARGUMENT.ARGUMENT_NAME, GRAPHQL_DIRECTIVE_ARGUMENT.ORDINAL,
                GRAPHQL_DIRECTIVE_ARGUMENT.TYPE_SDL, GRAPHQL_DIRECTIVE_ARGUMENT.NAMED_TYPE,
                GRAPHQL_DIRECTIVE_ARGUMENT.ITEM_NON_NULL,
                GRAPHQL_DIRECTIVE_ARGUMENT.LIST_DEPTH, GRAPHQL_DIRECTIVE_ARGUMENT.DEFAULT_VALUE_SDL,
                GRAPHQL_DIRECTIVE_ARGUMENT.DESCRIPTION, GRAPHQL_DIRECTIVE_ARGUMENT.SOURCE_NAME,
                GRAPHQL_DIRECTIVE_ARGUMENT.SOURCE_LINE, GRAPHQL_DIRECTIVE_ARGUMENT.SOURCE_COLUMN,
                GRAPHQL_DIRECTIVE_ARGUMENT.SITE_GRAPH_REF, GRAPHQL_DIRECTIVE_ARGUMENT.SITE_SOURCE_REF,
                GRAPHQL_DIRECTIVE_ARGUMENT.SITE_LINE_REF, GRAPHQL_DIRECTIVE_ARGUMENT.SITE_COLUMN_REF),
            GraphQLAstCapture::directiveArguments),
        new Anchor(GRAPHQL_ROOT_OPERATION, List.of(GRAPHQL_ROOT_OPERATION.GRAPH_NAME,
                GRAPHQL_ROOT_OPERATION.OPERATION),
            List.of(GRAPHQL_ROOT_OPERATION.GRAPH_NAME, GRAPHQL_ROOT_OPERATION.OPERATION,
                GRAPHQL_ROOT_OPERATION.TYPE_NAME, GRAPHQL_ROOT_OPERATION.SOURCE_NAME,
                GRAPHQL_ROOT_OPERATION.SOURCE_LINE, GRAPHQL_ROOT_OPERATION.SOURCE_COLUMN,
                GRAPHQL_ROOT_OPERATION.SITE_GRAPH_REF, GRAPHQL_ROOT_OPERATION.SITE_SOURCE_REF,
                GRAPHQL_ROOT_OPERATION.SITE_LINE_REF, GRAPHQL_ROOT_OPERATION.SITE_COLUMN_REF),
            GraphQLAstCapture::rootOperations),
        new Anchor(GRAPHQL_DIRECTIVE_APPLICATION, List.of(GRAPHQL_DIRECTIVE_APPLICATION.GRAPH_NAME,
                GRAPHQL_DIRECTIVE_APPLICATION.COORDINATE, GRAPHQL_DIRECTIVE_APPLICATION.DIRECTIVE_NAME,
                GRAPHQL_DIRECTIVE_APPLICATION.ORDINAL),
            List.of(GRAPHQL_DIRECTIVE_APPLICATION.GRAPH_NAME, GRAPHQL_DIRECTIVE_APPLICATION.COORDINATE,
                GRAPHQL_DIRECTIVE_APPLICATION.DIRECTIVE_NAME, GRAPHQL_DIRECTIVE_APPLICATION.ORDINAL,
                GRAPHQL_DIRECTIVE_APPLICATION.SOURCE_NAME, GRAPHQL_DIRECTIVE_APPLICATION.SOURCE_LINE,
                GRAPHQL_DIRECTIVE_APPLICATION.SOURCE_COLUMN,
                GRAPHQL_DIRECTIVE_APPLICATION.SITE_GRAPH_REF, GRAPHQL_DIRECTIVE_APPLICATION.SITE_SOURCE_REF,
                GRAPHQL_DIRECTIVE_APPLICATION.SITE_LINE_REF, GRAPHQL_DIRECTIVE_APPLICATION.SITE_COLUMN_REF),
            GraphQLAstCapture::directiveApplications),
        new Anchor(GRAPHQL_DIRECTIVE_APPLICATION_ARG, List.of(GRAPHQL_DIRECTIVE_APPLICATION_ARG.GRAPH_NAME,
                GRAPHQL_DIRECTIVE_APPLICATION_ARG.COORDINATE, GRAPHQL_DIRECTIVE_APPLICATION_ARG.DIRECTIVE_NAME,
                GRAPHQL_DIRECTIVE_APPLICATION_ARG.ORDINAL, GRAPHQL_DIRECTIVE_APPLICATION_ARG.DIRECTIVE_ARGUMENT_NAME),
            List.of(GRAPHQL_DIRECTIVE_APPLICATION_ARG.GRAPH_NAME, GRAPHQL_DIRECTIVE_APPLICATION_ARG.COORDINATE,
                GRAPHQL_DIRECTIVE_APPLICATION_ARG.DIRECTIVE_NAME, GRAPHQL_DIRECTIVE_APPLICATION_ARG.ORDINAL,
                GRAPHQL_DIRECTIVE_APPLICATION_ARG.DIRECTIVE_ARGUMENT_NAME,
                GRAPHQL_DIRECTIVE_APPLICATION_ARG.VALUE_SDL),
            GraphQLAstCapture::directiveApplicationArguments));

    /**
     * Whether {@code coordinate} is one this reading touched, as the scope holds it. The element
     * relations, the applications and their arguments are keyed at a coordinate, so a touched
     * coordinate re-derives its own rows.
     */
    private static Condition touched(Field<String> coordinate) {
        return inScope(COORDINATE_SCOPE, coordinate);
    }

    /** Whether {@code name} is in this reading's scope as a {@code kind}, as {@link #scope} settled it. */
    private static Condition inScope(String kind, Field<String> name) {
        var s = RuleText.staged(SCOPE).as("scope");
        return exists(selectOne().from(s)
            .where(at("scope", SCOPE_KIND).eq(kind)).and(at("scope", SCOPE_NAME).eq(name)));
    }

    private static Condition typeInScope(Field<String> typeName) {
        return inScope(TYPE_SCOPE, typeName);
    }

    private static Condition directiveInScope(Field<String> directiveName) {
        return inScope(DIRECTIVE_SCOPE, directiveName);
    }

    private static Condition interfaceInScope(Field<String> interfaceName) {
        return inScope(INTERFACE_SCOPE, interfaceName);
    }

    /**
     * The rows of {@code table} this reading's scope reaches, which its stage restates and its prune
     * deletes the rest of: by its coordinate where it is keyed at one, by its type or union, by its
     * directive, or, for the implementors, by the interfaces in scope. The root operations are two
     * rows and re-derive whole.
     */
    private static Condition scopeOf(Table<?> table, String graph) {
        if (table.equals(GRAPHQL_ROOT_OPERATION)) {
            return DSL.trueCondition();
        }
        if (table.equals(GRAPHQL_IMPLEMENTS_INTERFACE)) {
            return interfaceInScope(column(table, "INTERFACE_NAME"));
        }
        if (table.field("COORDINATE") != null) {
            return touched(column(table, "COORDINATE"));
        }
        if (table.field("UNION_NAME") != null) {
            return typeInScope(column(table, "UNION_NAME"));
        }
        if (table.field("TYPE_NAME") != null) {
            return typeInScope(column(table, "TYPE_NAME"));
        }
        return directiveInScope(column(table, "DIRECTIVE_NAME"));
    }

    /**
     * The rows of {@code table} whose reference to the entry or the declaration site they were read
     * from was set null by that row's delete, which the prune takes whatever the scope unless this
     * reading's stage states them again, the merge then re-establishing the reference. So no row
     * outlives the reading with a reference it once had and no longer has, and a non-null reference
     * is the foreign key's to hold: a field hangs off a declaration site of its own type because its
     * reference is that site's key. A root operation bound by the naming convention was read from no
     * entry and names no source, which is why the emptied reference is one whose source still stands.
     */
    private static Condition emptied(Table<?> table) {
        var source = table.field("SOURCE_NAME", String.class);
        return Stream.of(table.fields())
            .filter(f -> f.getName().endsWith("_GRAPH_REF"))
            .map(Field::isNull)
            .reduce(Condition::or)
            .map(none -> none.and(source.isNotNull()))
            .orElse(DSL.falseCondition());
    }

    /** {@code table}'s own column, qualified, so a correlated scope reads it and not its own. */
    @SuppressWarnings("unchecked")
    private static Field<String> column(Table<?> table, String name) {
        return (Field<String>) table.field(name);
    }
}
