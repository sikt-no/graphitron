package no.sikt.graphitron.model.capture;

import no.sikt.graphitron.model.test.CatalogInput;

import no.sikt.graphitron.model.test.TestRunContext;
import no.sikt.graphitron.model.boot.GraphitronModelStore;
import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.FactStores;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import org.jooq.DSLContext;
import org.jooq.Record;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SUPERGRAPH;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_TYPE_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHQL_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_TYPE_DECLARATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FEDERATION_KEY_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_TABLE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE;
import static no.sikt.graphitron.model.Tables.META_FAMILY;
import static no.sikt.graphitron.model.Tables.META_GATHERER;
import static no.sikt.graphitron.model.Tables.META_PREFIXLESS_RELATION;
import static no.sikt.graphitron.model.Tables.META_RELATION_FAMILY;
import static no.sikt.graphitron.model.Tables.META_STAGE_WRITE;
import static no.sikt.graphitron.model.Tables.SQL_NODE_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_ROUTINE;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SCHEMA_INPUT;
import static no.sikt.graphitron.model.Tables.STORE_SOURCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.asterisk;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.max;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.table;
import no.sikt.graphitron.model.diagnostics.BuildWarningFacts;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.lint.LintConfig;
import no.sikt.graphitron.model.config.SessionStateConfig;
import no.sikt.graphitron.model.run.SubjectConfig;
import no.sikt.graphitron.model.schema.input.SchemaRecipe;
import no.sikt.graphitron.model.schema.input.SchemaSource;

/**
 * The fact schema's gate family: the invariants the DDL itself cannot state, each as its own
 * named query against a bootstrapped store.
 *
 * <p>These are siblings of the comment-coverage gate rather than detections. Every one of them
 * ranges over something capture controls, so a failure here is a capture bug or a DDL defect,
 * never an author error. The most-cited counterexample is deliberately absent: a repeated
 * application of a non-repeatable directive is author-reachable under registry capture, so it is
 * a detection and has no business failing a build.
 */
@org.junit.jupiter.api.Order(3)
class FactSchemaGateTest {

    /** The empty store the gates that read only the schema's own metadata share. */
    @org.junit.jupiter.api.extension.RegisterExtension
    static final FactStores.ClassStore STORE = FactStores.perClass();

    /** The pool, which lends the case that writes a store of its own graph. */
    @org.junit.jupiter.api.extension.RegisterExtension
    static final no.sikt.graphitron.model.test.FactGraphs.Reader FACTS =
        no.sikt.graphitron.model.test.FactGraphs.reader();

    /**
     * The slice the supergraph case captures under each graph: extended types, both field
     * families, and repeated applications, so each graph's partition holds rows beside its
     * membership.
     */
    private static final String FIXTURE = """
        directive @audit(note: String) repeatable on OBJECT | FIELD_DEFINITION | ARGUMENT_DEFINITION | ENUM_VALUE
        directive @key(fields: String!, resolvable: Boolean) repeatable on OBJECT

        type Query {
          films(first: Int = 10, title: String @audit(note: "filter")): [Film!]!
          node: Node
        }

        interface Node { id: ID! }

        type Film implements Node @table(name: "film") @audit(note: "one") @audit(note: "two")
                                  @key(fields: "filmId") @key(fields: "title year") {
          id: ID!
          filmId: ID! @field(name: "film_id")
          title: String @audit
          year: Int
        }

        extend type Film {
          rating: Rating
        }

        enum Rating {
          G @audit(note: "general")
          PG @field(name: "pg")
        }

        input FilmFilter {
          title: String = "any"
          year: Int
        }

        union Searchable = Film
        """;

    /**
     * The slice the stage gate needs, which is a different slice: a table spelling for
     * {@code graphitron_spelled_table} to resolve against the catalog, a {@code @routine} application
     * carrying an {@code argMapping} so {@code graphitron_argmapping_site} has a row, and a
     * {@code @nodeId} argument whose decode actually walks a foreign key so the two decode targets
     * are non-empty. Separate from {@code FIXTURE} because that one wants breadth of declaration
     * sites, and this one wants every stage-written table to be non-empty.
     *
     * <p>Populating all of them is a property of this fixture and the fixture catalog together, and
     * it has to be maintained as stages are added: a table the fixture leaves empty makes
     * the gate assert nothing about it, which is why the gate names the relation rather than merely
     * comparing what it found.
     *
     * <p>{@code inCategory} is the one that walks. Its scope table is {@code film_category}, the
     * node type's is {@code category}, and exactly one foreign key connects them, which is what the
     * unwritten-path resolution demands. The obvious shorter pairing does not work: {@code film}
     * declares two foreign keys to {@code language}, so a decode between them is ambiguous and
     * contributes no hop at all. {@code sequelTo} stays for the instruction population's sake and
     * contributes no hop either, its own type being what it binds against.
     */
    private static final String STAGE_FIXTURE = """
        type Query {
          films(sequelTo: ID @nodeId(typeName: "Film")): [Film!]!
          filmCategories(
            inCategory: ID @nodeId(typeName: "Category"),
            filter: FilmCategoryFilter,
            byFilmTitle: String @reference(path: [{table: "film"}]) @field(name: "title")
          ): [FilmCategory!]!
          categories: [Category!]!
          filmsForActor(actorId: ID!, minLength: Int): [Film!]!
            @routine(name: "films_for_actor", argMapping: "pActorId: actorId, pMinLength: minLength")
        }

        type Mutation {
          actorFilms(actorId: ID!, minLength: Int): ActorFilmsPayload
            @routine(name: "films_for_actor", argMapping: "pActorId: actorId, pMinLength: minLength")
        }

        type ActorFilmsFailed @error(handlers: [{
            handler: GENERIC,
            className: "org.jooq.exception.IntegrityConstraintViolationException"
          }]) {
          path: [String!]!
          message: String!
        }

        union ActorFilmsError = ActorFilmsFailed

        type ActorFilmsPayload {
          films: [Film]
          errors: [ActorFilmsError]
        }

        input FilmCategoryFilter {
          lastUpdate: String @field(name: "last_update")
        }

        type Film @table(name: "film") @node {
          filmId: ID! @field(name: "film_id")
          title: String
        }

        type FilmCategory @table(name: "film_category") {
          film: Film @reference(path: [{table: "film"}])
        }

        type Category @table(name: "category") @node {
          categoryId: ID! @field(name: "category_id")
          name: String
        }
        """;

    @Test
    @DisplayName("every table and every column carries a COMMENT ON")
    void commentCoverageIsTotal() {
        var store = STORE.handle();
        var tables = store.dsl()
            .select(field(name("TABLE_NAME"), String.class))
            .from(table(name("INFORMATION_SCHEMA", "TABLES")))
            .where(field(name("TABLE_SCHEMA"), String.class).eq("PUBLIC"))
            .and(field(name("REMARKS"), String.class).isNull())
            .fetch(0, String.class);
        assertThat(tables).as("uncommented relations").isEmpty();

        // A view's columns are left out: H2 2.5 refuses a comment on a view's column, and the
        // graph node "A view's column prose lives where the store keeps it" widens this back.
        var columns = store.dsl()
            .select(field(name("TABLE_NAME"), String.class)
                .concat(".").concat(field(name("COLUMN_NAME"), String.class)))
            .from(table(name("INFORMATION_SCHEMA", "COLUMNS")))
            .where(field(name("TABLE_SCHEMA"), String.class).eq("PUBLIC"))
            .and(field(name("TABLE_NAME"), String.class).notIn(
                select(field(name("TABLE_NAME"), String.class))
                    .from(table(name("INFORMATION_SCHEMA", "TABLES")))
                    .where(field(name("TABLE_SCHEMA"), String.class).eq("PUBLIC"))
                    .and(field(name("TABLE_TYPE"), String.class).eq("VIEW"))))
            .and(field(name("REMARKS"), String.class).isNull())
            .fetch(0, String.class);
        assertThat(columns).as("uncommented columns").isEmpty();
    }

    @Test
    @DisplayName("every relation resolves to one family page or carries an exemption row")
    void everyRelationHasExactlyOneDocumentationHome() {
        var store = STORE.handle();
        var unhoused = store.dsl()
            .select(META_RELATION_FAMILY.RELATION_NAME)
            .from(META_RELATION_FAMILY)
            .where(META_RELATION_FAMILY.PREFIX.isNull())
            .and(META_RELATION_FAMILY.EXEMPTED.isFalse())
            .fetch(0, String.class);
        assertThat(unhoused)
            .as("relations outside every family and carrying no exemption row; add the"
                + " meta_family row or argue the meta_prefixless_relation exemption in")
            .isEmpty();

        var doublyHoused = store.dsl()
            .select(META_RELATION_FAMILY.RELATION_NAME)
            .from(META_RELATION_FAMILY)
            .where(META_RELATION_FAMILY.PREFIX.isNotNull())
            .and(META_RELATION_FAMILY.EXEMPTED.isTrue())
            .fetch(0, String.class);
        assertThat(doublyHoused)
            .as("exemption rows for relations a family already covers")
            .isEmpty();

        var duplicated = store.dsl()
            .select(META_RELATION_FAMILY.RELATION_NAME)
            .from(META_RELATION_FAMILY)
            .groupBy(META_RELATION_FAMILY.RELATION_NAME)
            .having(count().gt(1))
            .fetch(0, String.class);
        assertThat(duplicated)
            .as("relations the census matched more than once; no family prefix may prefix another")
            .isEmpty();
    }

    @Test
    @DisplayName("every family row covers at least one observed relation")
    void everyFamilyRowHasAnObservedRelation() {
        var store = STORE.handle();
        var vacant = store.dsl()
            .select(META_FAMILY.PREFIX)
            .from(META_FAMILY)
            .whereNotExists(select().from(META_RELATION_FAMILY)
                .where(META_RELATION_FAMILY.PREFIX.eq(META_FAMILY.PREFIX)))
            .fetch(0, String.class);
        assertThat(vacant)
            .as("family rows no observed relation carries; a roster entry outlived its family")
            .isEmpty();
    }

    /**
     * The keys a table would take from the engine, held by gate instead: the meta relations are
     * views over row values, so prefix and ordinal uniqueness cannot be a PRIMARY KEY, and the
     * census's exact-prefix match is only unambiguous while no family prefix prefixes another.
     */
    @Test
    @DisplayName("the family roster is well-formed: unique prefixes and ordinals, exact-match safe")
    void theFamilyRosterIsWellFormed() {
        var store = STORE.handle();
        var rows = store.dsl()
            .select(META_FAMILY.PREFIX, META_FAMILY.ORDINAL)
            .from(META_FAMILY)
            .fetch();
        assertThat(rows).as("family rows to gate").isNotEmpty();
        var prefixes = rows.map(org.jooq.Record2::value1);
        assertThat(prefixes)
            .as("family prefixes, the roster's key")
            .doesNotHaveDuplicates();
        assertThat(prefixes)
            .as("family prefixes end with their underscore")
            .allSatisfy(prefix -> assertThat(prefix).endsWith("_"));
        var nested = new java.util.ArrayList<String>();
        for (String outer : prefixes) {
            for (String inner : prefixes) {
                if (!outer.equals(inner) && outer.startsWith(inner)) {
                    nested.add(inner + " prefixes " + outer);
                }
            }
        }
        assertThat(nested)
            .as("family prefixes that prefix another; the census's exact match relies on none")
            .isEmpty();
        assertThat(rows.map(org.jooq.Record2::value2))
            .as("family ordinals, the reference's page order")
            .doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("every exemption row names an observed relation and a resolvable page")
    void everyExemptionRowResolves() {
        var store = STORE.handle();
        var danglingRelations = store.dsl()
            .select(META_PREFIXLESS_RELATION.RELATION_NAME)
            .from(META_PREFIXLESS_RELATION)
            .whereNotExists(select().from(META_RELATION_FAMILY)
                .where(META_RELATION_FAMILY.RELATION_NAME
                    .eq(META_PREFIXLESS_RELATION.RELATION_NAME)))
            .fetch(0, String.class);
        assertThat(danglingRelations)
            .as("exemption rows naming relations the schema does not declare")
            .isEmpty();

        var danglingPages = store.dsl()
            .select(META_PREFIXLESS_RELATION.RELATION_NAME)
            .from(META_PREFIXLESS_RELATION)
            .where(META_PREFIXLESS_RELATION.PAGE.isNotNull())
            .andNotExists(select().from(META_FAMILY)
                .where(META_FAMILY.PREFIX.eq(META_PREFIXLESS_RELATION.PAGE)))
            .fetch(0, String.class);
        assertThat(danglingPages)
            .as("exemption rows whose page is not a family prefix; NULL means the index,"
                + " anything else must resolve")
            .isEmpty();
    }

    /**
     * The gatherer roster names each gatherer's class precisely so it cannot become a second
     * vocabulary that outlives the code, and this is the gate that makes the claim true: a
     * renamed or deleted gatherer fails here until its row is repointed. The roster and the
     * classes it names are both this module's, so the gate resolves each name on the test
     * classpath.
     */
    @Test
    @DisplayName("every gatherer row names a Java class that exists")
    void everyGathererRowNamesAClassThatExists() {
        var store = STORE.handle();
        var rows = store.dsl()
            .select(META_GATHERER.GATHERER_NAME, META_GATHERER.GATHERER_CLASS)
            .from(META_GATHERER)
            .fetch();
        assertThat(rows).as("gatherer rows to gate").isNotEmpty();
        var dangling = new java.util.ArrayList<String>();
        for (var row : rows) {
            try {
                Class.forName(row.value2(), false, FactSchemaGateTest.class.getClassLoader());
            } catch (ClassNotFoundException e) {
                dangling.add(row.value1() + " names " + row.value2());
            }
        }
        assertThat(dangling)
            .as("gatherer rows naming classes the reactor no longer declares;"
                + " repoint the row at the class that took the job")
            .isEmpty();
    }

    /**
     * Everything hanging off an anchor the corpus can stop declaring goes when the anchor goes,
     * and the key is what says so.
     *
     * <p>The document gatherers sweep the {@code graphql_} coordinates near the head of the pass:
     * a coordinate this reading did not find is deleted there, before most of the writers keyed
     * into it have run. Nothing downstream can order itself against that, so a dependent row whose
     * key merely restricts turns an author deleting a field into a referential failure, and the
     * run dies rather than recording the deletion. Four consecutive builds found this one relation
     * at a time, each fix exposing the next key one level further out, which is what a rule stated
     * as a list of fixes does.
     *
     * <p>So it is stated as a closure instead: transitively, from the anchors outward. Keys inside
     * the {@code graphql_} family itself are out of scope, being one gatherer's own sweep to order
     * against itself, which it does. {@code store_graph} is out of scope too and for a stronger
     * reason: its row is upserted and never deleted, so there is nothing for its keys to cascade.
     *
     * <p>A key that sets its column null rather than restricting lets the delete through as well. It
     * is how an anchor keyed by name holds the entry it was read from: an edit that moves the entry
     * empties the link, and the anchor and what hangs off it stay.
     */
    @Test
    @DisplayName("every key reachable from the graphql_ anchors deletes with them")
    void everyKeyReachableFromTheAnchorsCascades() {
        var store = STORE.handle();
        var parents = new java.util.HashMap<String, List<String>>();
        var rules = new java.util.HashMap<String, String>();
        store.dsl().resultQuery("""
                select fk.table_name, pk.table_name, rc.delete_rule, rc.constraint_name
                from information_schema.referential_constraints rc
                join information_schema.table_constraints fk
                  on fk.constraint_name = rc.constraint_name
                join information_schema.table_constraints pk
                  on pk.constraint_name = rc.unique_constraint_name
                """)
            .fetch()
            .forEach(row -> {
                String child = String.valueOf(row.get(0)).toLowerCase(Locale.ROOT);
                String parent = String.valueOf(row.get(1)).toLowerCase(Locale.ROOT);
                parents.computeIfAbsent(child, key -> new java.util.ArrayList<>()).add(parent);
                // SET NULL lets the delete through as CASCADE does; it is an anchor's link to the
                // entry it was read from, which stays when the entry moves.
                String rule = String.valueOf(row.get(2));
                if (!"CASCADE".equals(rule) && !"SET NULL".equals(rule)) {
                    rules.put(child + " -> " + parent, String.valueOf(row.get(3)));
                }
            });
        assertThat(parents)
            .as("the schema's foreign keys, read back; an empty read would pass vacuously")
            .isNotEmpty();

        var closure = parents.keySet().stream().filter(t -> t.startsWith("graphql_"))
            .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
        parents.values().forEach(list -> list.stream().filter(t -> t.startsWith("graphql_"))
            .forEach(closure::add));
        for (boolean grew = true; grew; ) {
            grew = false;
            for (var entry : parents.entrySet()) {
                if (!closure.contains(entry.getKey())
                    && entry.getValue().stream().anyMatch(closure::contains)) {
                    closure.add(entry.getKey());
                    grew = true;
                }
            }
        }

        var restricting = rules.keySet().stream()
            .filter(key -> {
                String child = key.substring(0, key.indexOf(" -> "));
                String parent = key.substring(key.indexOf(" -> ") + 4);
                return !child.startsWith("graphql_") && closure.contains(parent)
                    && !"store_graph".equals(parent);
            })
            .sorted()
            .toList();
        assertThat(restricting)
            .as("keys into a relation the anchor sweep can delete, which merely restrict. The"
                + " sweep runs before the writers keyed into it, so a restricting key here"
                + " fails the run on the author edit it is supposed to record. Declare"
                + " ON DELETE CASCADE on each.")
            .isEmpty();
    }

    /**
     * The graph partition dimension, in exemption polarity: every base relation leads its primary
     * key with {@code graph_name} unless its family is deliberately graph-free, so a new family is
     * covered by default and its exemption has to be argued in. Five prefixes are exempt, each
     * for a stated reason. {@code sql_} and {@code code_} partition by <em>source</em>
     * rather than by graph (a jar or a generated package is shared between graphs, and which
     * sources make up a graph is a membership question deferred with its first consumer), so the
     * same gate holds them to leading with {@code source_name} instead: the exemption is not
     * key-freedom. For {@code code_} the argument is the sharing itself: what a classpath entry
     * declares is true of the entry whoever reads it, so a second graph reading the same entry
     * reads the same rows rather than a copy of them, and a reading replaces the rows of the
     * entries it read and no others. Which class a name resolves to is a question about an ordered
     * classpath rather than about any entry, so {@code code_classpath}, its entries, its classes
     * {@code code_classpath_class} and the entry versions they were derived from lead with
     * {@code classpath_id}, written by the code gatherer's anchor stage over the entry rows; and
     * {@code code_graph_classpath}, which classpath a graph reads, leads with {@code graph_name}.
     * {@code federation_} leads with {@code source_name} on the same terms: the federation library
     * is one source every graph claims, and what it supports is true of it whoever reads it.
     * {@code java_} partitions by source too, at the grain its refresh runs at, and its dimension
     * is spelled {@code file} rather than {@code source_name} on purpose: a source file is not a
     * {@code store_source} row, and two columns with one name that never join would read as though
     * they did. {@code java_source_root} leads with {@code source_root}, the walked root being the
     * scope a walk owns and the grain that relation is at.
     * {@code store_} is the store's own bookkeeping and answers the question per relation rather
     * than per prefix: {@code store_graph} is keyed on {@code graph_name} and its two recipe
     * children lead with it, while {@code store_source} and {@code store_stamp} carry neither
     * dimension, being store-global by design.
     * {@code meta_} answers per relation for the same reason: its rows describe the schema itself
     * and no run's partition, so a keyed one leads with its own subject. The family had no keyed
     * relation at all until a register since dropped, so this arm is a hole that register opened
     * rather than a rule it breaks.
     */
    @Test
    @DisplayName("every base relation leads its key with its partition dimension")
    void everyRelationLeadsWithItsPartitionDimension() {
        var store = STORE.handle();
        var leading = leadingPrimaryKeyColumns(store);
        var stated = statedRelations(store);
        var offenders = new java.util.ArrayList<String>();
        for (var entry : leading.entrySet()) {
            String table = entry.getKey();
            String column = entry.getValue();
            String expected;
            // A stated relation holds rows this file supplies, so there is no graph to keep
            // apart and its key is its own vocabulary's: which one that is varies by relation
            // and is not this gate's to know. The claim inverts rather than lapsing, because
            // leading with the partition dimension here would mean a relation partitioned by
            // something its rows cannot vary by.
            if (stated.contains(table)) {
                if ("graph_name".equals(column)) {
                    offenders.add(table + " states its own rows yet leads with graph_name");
                }
                continue;
            }
            if ("code_graph_classpath".equals(table)) {
                expected = "graph_name";
            } else if (table.startsWith("code_classpath")) {
                expected = "classpath_id";
            } else if (table.startsWith("sql_")
                || table.startsWith("code_")
                || table.startsWith("federation_")) {
                expected = "source_name";
            } else if (table.startsWith("java_")) {
                expected = "java_source_root".equals(table) ? "source_root" : "file";
            } else if (table.startsWith("store_")) {
                expected = switch (table) {
                    case "store_graph", "store_graph_schema_input", "store_graph_schema_extension"
                        -> "graph_name";
                    case "store_source", "store_class_file" -> "source_name";
                    case "store_stamp" -> "singleton";
                    default -> "graph_name";
                };
            } else if (table.startsWith("meta_")) {
                expected = switch (table) {
                    case "meta_corpus" -> "corpus_name";
                    case "meta_gatherer", "meta_gatherer_corpus", "meta_gatherer_dependency"
                        -> "gatherer_name";
                    case "meta_grain" -> "grain_name";
                    case "meta_stage", "meta_stage_write" -> "stage_name";
                    case "meta_relation" -> "relation_name";
                    default -> "graph_name";
                };
            } else {
                expected = "graph_name";
            }
            if (!expected.equals(column)) {
                offenders.add(table + " leads with " + column + ", expected " + expected);
            }
        }
        assertThat(offenders).as("relations keyed without their partition dimension").isEmpty();
    }

    /**
     * An index on a graph-keyed relation that does not hold {@code graph_name} reads every graph's
     * rows of what it matches, and the planner takes it whenever it looks more selective than the
     * graph, which on a store of few graphs is whenever it can. So the only such index is a foreign
     * key's own, over exactly the key's columns: it serves the key's checks and cascades, which come
     * from a parent every graph may reference. A key of the relation's own, or an index written to
     * serve a read, holds the graph. Whether a capture's statement reads through a foreign key's
     * index is a question about the statement, and {@code RulePlanGateTest} asks it of the plans.
     */
    @Test
    @DisplayName("every index on a graph-keyed relation holds the graph, or is a foreign key's own")
    void everyIndexOnAGraphKeyedRelationHoldsTheGraph() {
        var offenders = STORE.handle().dsl().fetch("""
                SELECT i.table_name, i.index_name FROM information_schema.indexes i
                  JOIN information_schema.tables t
                    ON t.table_schema = i.table_schema AND t.table_name = i.table_name
                   AND t.table_type = 'BASE TABLE'
                 WHERE i.index_schema = 'PUBLIC'
                   AND EXISTS (SELECT 1 FROM information_schema.columns c
                                WHERE c.table_schema = 'PUBLIC' AND c.table_name = i.table_name
                                  AND c.column_name = 'GRAPH_NAME')
                   AND NOT EXISTS (SELECT 1 FROM information_schema.index_columns x
                                    WHERE x.index_schema = 'PUBLIC' AND x.table_name = i.table_name
                                      AND x.index_name = i.index_name AND x.column_name = 'GRAPH_NAME')
                   AND NOT EXISTS (
                         SELECT 1 FROM information_schema.table_constraints fk
                          WHERE fk.table_schema = 'PUBLIC' AND fk.table_name = i.table_name
                            AND fk.constraint_type = 'FOREIGN KEY'
                            AND (SELECT LISTAGG(k.column_name, ',') WITHIN GROUP (ORDER BY k.column_name)
                                   FROM information_schema.key_column_usage k
                                  WHERE k.constraint_schema = 'PUBLIC' AND k.constraint_name = fk.constraint_name)
                              = (SELECT LISTAGG(x.column_name, ',') WITHIN GROUP (ORDER BY x.column_name)
                                   FROM information_schema.index_columns x
                                  WHERE x.index_schema = 'PUBLIC' AND x.table_name = i.table_name
                                    AND x.index_name = i.index_name))
                 ORDER BY i.table_name, i.index_name""")
            .map(row -> row.get(0, String.class).toLowerCase(Locale.ROOT) + "."
                + row.get(1, String.class).toLowerCase(Locale.ROOT));
        assertThat(offenders)
            .as("indexes on graph-keyed relations that hold no graph and are no foreign key's own;"
                + " lead the index with graph_name")
            .isEmpty();
    }

    /** The relations the schema supplies the rows of, which carry no graph partition. */
    private static java.util.Set<String> statedRelations(GraphitronModelStore store) {
        return new java.util.HashSet<>(store.dsl()
            .select(no.sikt.graphitron.model.Tables.META_STATED_RELATION.RELATION_NAME)
            .from(no.sikt.graphitron.model.Tables.META_STATED_RELATION)
            .fetch(0, String.class));
    }

    /**
     * A content stamp says what an input's bytes were; it cannot say when they were read, and a
     * reader deciding whether it may skip re-reading needs both. The two therefore travel as a
     * pair: a relation that partitions by input and records a stamp records a {@code read_at}
     * beside it.
     *
     * <p>Stated as a gate rather than left to each family, because the failure mode is silent. A
     * family that gains a stamp later and no currency column beside it does not break: it simply
     * falls outside the mechanism, is re-read on every round for the life of every session, and
     * nothing says so.
     */
    @Test
    @DisplayName("every relation carrying a content stamp carries a read_at beside it")
    void currencyAccompaniesEveryStamp() {
        var offenders = new java.util.ArrayList<String>();
        for (org.jooq.Table<?> table : no.sikt.graphitron.model.Public.PUBLIC.getTables()) {
            if (column(table, "stamp") && !column(table, "read_at")) {
                offenders.add(table.getName());
            }
        }
        assertThat(offenders)
            .as("relations whose stamp has no currency beside it, so nothing can ever skip"
                + " re-reading them")
            .isEmpty();
    }

    /** Whether {@code table} declares a column of that name, however the dialect cases it. */
    private static boolean column(org.jooq.Table<?> table, String name) {
        for (org.jooq.Field<?> field : table.fields()) {
            if (field.getName().equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * A {@code graph_name} column with no foreign-key path to {@code store_graph} is a column the
     * database will not defend: it admits rows naming a graph that was never captured, and the
     * ownership-scoped delete would rely on a value nothing constrains. The presence gate above
     * checks the column is there and leading; this one checks it means something. Walked as a
     * closure over the declared foreign keys (the generated model's own rendering of them,
     * regenerated from the DDL every build) rather than compared against a hand-kept list,
     * because the parentless roots are exactly what an eye misses: nothing references them
     * either, so they read as leaves. Only an edge that itself threads {@code graph_name} counts
     * towards the closure: a graph-keyed relation reaching the anchor solely through some other,
     * graph-free reference would still leave its own {@code graph_name} column unconstrained,
     * which is exactly the hole this gate exists to close. {@code store_graph} itself is the one
     * excluded row, the anchor being unable to reach itself by a foreign key; excluding it
     * silently would read as a gate that passes because it never ran, so it is stated.
     */
    @Test
    @DisplayName("every graph-keyed relation reaches store_graph by foreign key")
    void everyGraphKeyedRelationReachesTheAnchor() {
        var reaches = new java.util.HashSet<org.jooq.Table<?>>();
        reaches.add(no.sikt.graphitron.model.Tables.STORE_GRAPH);
        boolean grew = true;
        var tables = no.sikt.graphitron.model.Public.PUBLIC.getTables();
        while (grew) {
            grew = false;
            for (org.jooq.Table<?> table : tables) {
                if (reaches.contains(table)) {
                    continue;
                }
                var graphField = table.field("GRAPH_NAME", String.class);
                if (graphField == null) {
                    continue;
                }
                for (var reference : table.getReferences()) {
                    // Only a foreign key that itself threads graph_name counts: a graph-keyed
                    // relation reaching its anchor through some other, graph-free reference would
                    // still leave the graph_name column unconstrained, which is the failure this
                    // gate exists to catch.
                    if (reference.getFields().contains(graphField)
                        && reaches.contains(reference.getKey().getTable())) {
                        reaches.add(table);
                        grew = true;
                        break;
                    }
                }
            }
        }
        var unanchored = new java.util.ArrayList<String>();
        for (org.jooq.Table<?> table : tables) {
            boolean graphKeyed = table.field("GRAPH_NAME", String.class) != null
                && table.getOptions().type() != org.jooq.TableOptions.TableType.VIEW
                && !table.equals(no.sikt.graphitron.model.Tables.STORE_GRAPH);
            if (graphKeyed && !reaches.contains(table)) {
                unanchored.add(table.getName());
            }
        }
        assertThat(unanchored).as("graph-keyed relations with no FK path to store_graph").isEmpty();
    }

    /**
     * The two-graph fusion test the partition dimension's motivation promises, doubling as the
     * enforcer for per-run single-graph capture now that a store legitimately holds many graphs:
     * a run writes only under its own graph, and a pre-seeded sibling partition comes out of the
     * run byte-identical, its marks included.
     *
     * <p>This is where a stage's scoping is held: both graphs capture the stage fixture over one
     * catalog, so the sibling's stage-written tables hold rows and the snapshot covers them, inputs
     * and stages alike. An unpopulated sibling cannot tell "left the sibling alone" from "there was
     * nothing to disturb", which the populated-stages assertion refuses.
     *
     * <p>It holds a refresh too: a second capture of the own graph, under a revised recipe, leaves
     * the sibling's partition as it was, its {@code store_graph} row and recipe included, while
     * the own graph's recipe is rewritten by its own run. And it holds a catalog source no run
     * reads: rows seeded under a foreign source keep their whole partition through both captures.
     *
     * <p>It writes, so it is lent a pool store: its sibling and own graphs are named after the lent
     * one, and a graph the store already held must come out of both captures holding no row under a
     * graph name it did not hold before.
     */
    @Test
    @DisplayName("a run writes only under its own graph")
    void aRunWritesOnlyUnderItsOwnGraph() {
        FACTS.lend(fixtureCatalog(), List.of(), lent -> {
            var dsl = lent.dsl();
            String sibling = lent.graphName() + ".sibling";
            String own = lent.graphName() + ".own";
            Path siblingDir = directory(lent.directory().resolve("sibling"));
            Path ownDir = directory(lent.directory().resolve("own"));
            // The graphs the lent store already holds, which the captures below must leave alone too.
            var held = graphNamesByTable(dsl);
            captureStageFixture(dsl, sibling, siblingDir);
            // The graph-keyed tables a stage declares it writes, which its rule files fill.
            var stageTables = dsl.selectDistinct(META_STAGE_WRITE.RELATION_NAME).from(META_STAGE_WRITE)
                .fetch(META_STAGE_WRITE.RELATION_NAME).stream()
                .filter(relation -> columnNames(dsl, relation).contains("GRAPH_NAME"))
                .toList();
            assertThat(stageTables.stream()
                    .filter(relation -> dsl.fetchExists(table(name(relation.toUpperCase(Locale.ROOT))),
                        field(name("GRAPH_NAME"), String.class).eq(sibling)))
                    .count())
                .as("stages the fixture populates in the sibling graph; with none, the snapshot below"
                    + " has no stage rows to disturb")
                .isPositive();
            var before = partitionSnapshot(dsl, sibling);
            var classes = no.sikt.graphitron.model.Tables.CODE_CLASSPATH_CLASS;
            var siblingGraph = graphRow(dsl, sibling);
            var siblingRecipe = recipeRows(dsl, sibling);
            assertThat(siblingRecipe).as("the sibling's recipe rows, which the refresh must leave")
                .isNotEmpty();

            // Rows of a catalog source no run reads: well-formed and foreign is all they need be. They
            // are store-wide, so the lent store gives them back before the lend ends.
            String foreign = "com.example.othermodule.jooq";
            dsl.insertInto(STORE_SOURCE, STORE_SOURCE.SOURCE_NAME, STORE_SOURCE.SOURCE_KIND)
                .values(foreign, "JOOQ_SCHEMA")
                .execute();
            dsl.insertInto(SQL_SCHEMA, SQL_SCHEMA.SOURCE_NAME, SQL_SCHEMA.TABLE_SCHEMA,
                    SQL_SCHEMA.SCHEMA_PACKAGE)
                .values(foreign, "public", "com.example.othermodule.jooq.public_").execute();
            dsl.insertInto(SQL_ROUTINE, SQL_ROUTINE.SOURCE_NAME, SQL_ROUTINE.TABLE_SCHEMA,
                    SQL_ROUTINE.ROUTINE_NAME, SQL_ROUTINE.ROUTINE_TYPE)
                .values(foreign, "public", "reported_films", "FUNCTION").execute();
            try {

                captureStageFixture(dsl, own, ownDir);

                assertThat(partitionSnapshot(dsl, sibling))
                    .as("the sibling's partition, after another graph's capture")
                    .isEqualTo(before);
                var ownRecipe = recipeRows(dsl, own);
                assertThat(ownRecipe).as("the own graph's recipe rows, before its refresh").isNotEmpty();

                // The refresh: the same file under a tag, so the recipe the run writes differs.
                var tagged = SubjectConfig.of(new SchemaRecipe(ownDir.resolve("pom.xml"),
                    List.of(new SchemaRecipe.Binding(
                        new SchemaRecipe.Entry.Literal(SchemaSource.file(CapturedStore.fixtureFile(ownDir))),
                        java.util.Optional.of("v2"), java.util.Optional.empty())),
                    List.of("graphqls")));
                captureStageFixture(dsl, own, ownDir, tagged);

                assertThat(partitionSnapshot(dsl, sibling))
                    .as("the sibling's partition, after another graph's refresh")
                    .isEqualTo(before);
                assertThat(graphRow(dsl, sibling))
                    .as("the sibling's store_graph row, after another graph's refresh")
                    .isEqualTo(siblingGraph);
                assertThat(recipeRows(dsl, sibling))
                    .as("the sibling's recipe rows, after another graph's refresh")
                    .isEqualTo(siblingRecipe);
                assertThat(dsl.select(STORE_GRAPH_SCHEMA_INPUT.TAG).from(STORE_GRAPH_SCHEMA_INPUT)
                    .where(STORE_GRAPH_SCHEMA_INPUT.GRAPH_NAME.eq(own)).fetch(STORE_GRAPH_SCHEMA_INPUT.TAG))
                    .as("the own graph's recipe, written fresh by its own run")
                    .containsExactly("v2");
                assertThat(dsl.fetchCount(SQL_SCHEMA, SQL_SCHEMA.SOURCE_NAME.eq(foreign)))
                    .as("the unread source's schema row, after two captures that never read it")
                    .isEqualTo(1);
                assertThat(dsl.fetchCount(SQL_ROUTINE, SQL_ROUTINE.SOURCE_NAME.eq(foreign)))
                    .as("and the routine row under it, on the same terms; a partition kept by halves"
                        + " reads as a schema that declares no routine")
                    .isEqualTo(1);
                for (org.jooq.Table<?> table : no.sikt.graphitron.model.Public.PUBLIC.getTables()) {
                    var graphField = table.field("GRAPH_NAME", String.class);
                    if (graphField == null
                        || table.getOptions().type() == org.jooq.TableOptions.TableType.VIEW) {
                        continue;
                    }
                    assertThat(dsl.selectDistinct(graphField).from(table).fetch(0, String.class))
                        .as("graph names present in %s, beyond the ones the store held", table.getName())
                        .isSubsetOf(union(held.getOrDefault(table.getName(), java.util.Set.of()), sibling, own));
                }
                // A classpath's rows are a graph's through the graph naming it, so a run writes them
                // only under a classpath some graph names: its own, or one it shares.
                var named = no.sikt.graphitron.model.Tables.CODE_GRAPH_CLASSPATH;
                assertThat(dsl.selectDistinct(classes.CLASSPATH_ID).from(classes)
                        .whereNotExists(org.jooq.impl.DSL.selectOne().from(named)
                            .where(named.CLASSPATH_ID.eq(classes.CLASSPATH_ID)))
                        .fetch(classes.CLASSPATH_ID))
                    .as("classpaths holding classes that no graph reads")
                    .isEmpty();
            } finally {
                dsl.deleteFrom(SQL_ROUTINE).where(SQL_ROUTINE.SOURCE_NAME.eq(foreign)).execute();
                dsl.deleteFrom(SQL_SCHEMA).where(SQL_SCHEMA.SOURCE_NAME.eq(foreign)).execute();
                dsl.deleteFrom(STORE_SOURCE).where(STORE_SOURCE.SOURCE_NAME.eq(foreign)).execute();
            }
            return null;
        });
    }

    /**
     * A capture that populates the stage-written tables, which is a property of the fixture SDL and
     * the fixture catalog together. The catalog
     * is what {@code graphitron_spelled_table} resolves its table spellings against; the
     * {@code @routine} application is what gives {@code graphitron_argmapping_site} a row; the
     * {@code @reference} whose element names a table a
     * foreign key reaches is what puts one in {@code graphitron_join_path_step}, as the
     * {@code byFilmTitle} argument's own {@code @reference} does from the argument's side. Without any
     * of them {@link #aRunWritesOnlyUnderItsOwnGraph} would snapshot empty
     * stage tables, which is exactly what its populated-stages assertion refuses to let happen quietly.
     */
    private static void captureStageFixture(DSLContext dsl, String graphName,
                                                      Path directory) {
        captureStageFixture(dsl, graphName, directory, CapturedStore.corpusOf(directory));
    }

    /** {@link #captureStageFixture(DSLContext, String, Path)} under the recipe {@code corpus} states. */
    private static void captureStageFixture(DSLContext dsl, String graphName, Path directory,
                                            SubjectConfig corpus) {
        CapturedStore.registryOf(directory, STAGE_FIXTURE);
        CapturedStore.capture(dsl, new GraphIdentity(graphName, directory), corpus, fixtureCatalog());
    }

    /** The generated catalog the stage fixture resolves against; a composite key lives in it. */
    private static CatalogInput fixtureCatalog() {
        var ctx = TestRunContext.of();
        return CatalogInput.of(ctx);
    }

    private static List<String> columnNames(DSLContext dsl, String relationName) {
        return dsl.select(field(name("COLUMN_NAME"), String.class))
            .from(table(name("INFORMATION_SCHEMA", "COLUMNS")))
            .where(field(name("TABLE_SCHEMA"), String.class).eq("PUBLIC"))
            .and(field(name("TABLE_NAME"), String.class).eq(relationName.toUpperCase(Locale.ROOT)))
            .orderBy(field(name("ORDINAL_POSITION")))
            .fetch(0, String.class);
    }

    /**
     * A diagnostics preamble written after a capture leaves the graph's supergraph membership as
     * the capture stated it, so a compile-facts run can neither erase nor invent membership. That
     * the capture states it for a graph that declares one and for no other, and that a capture
     * without the declaration drops it, is configuration's and configuration-sweep's to claim; this
     * case writes, so it is lent a pool store.
     */
    @Test
    @DisplayName("a diagnostics preamble leaves the supergraph membership the capture stated")
    void aDiagnosticsPreambleLeavesTheSupergraphMembership() {
        var config = new SubjectConfig(java.util.Optional.empty(), java.util.Optional.empty(),
            java.util.Optional.of("checkout-supergraph"), java.util.Optional.empty(),
            java.util.Optional.empty(), no.sikt.graphitron.model.lint.LintConfig.empty(),
            no.sikt.graphitron.model.config.SessionStateConfig.none(),
            java.util.OptionalInt.empty());
        FACTS.lend(null, java.util.List.of(), graph -> {
            var identity = new GraphIdentity(graph.graphName(), graph.directory());
            CapturedStore.writeSource(graph.directory(), FIXTURE);
            CapturedStore.capture(graph.dsl(), identity, config, null);
            new no.sikt.graphitron.model.diagnostics.BuildWarningFacts(graph.dsl(), identity)
                .write(java.util.List.of());
            assertThat(graph.dsl().select(STORE_GRAPH_SUPERGRAPH.SUPERGRAPH_NAME)
                    .from(STORE_GRAPH_SUPERGRAPH)
                    .where(STORE_GRAPH_SUPERGRAPH.GRAPH_NAME.eq(graph.graphName()))
                    .fetch(0, String.class))
                .as("a diagnostics preamble never touches the relation")
                .containsExactly("checkout-supergraph");
            return null;
        });
    }

    /** The graph names each graph-keyed table holds rows under, by table. */
    private static java.util.Map<String, java.util.Set<String>> graphNamesByTable(DSLContext dsl) {
        var held = new java.util.HashMap<String, java.util.Set<String>>();
        for (org.jooq.Table<?> table : no.sikt.graphitron.model.Public.PUBLIC.getTables()) {
            var graphField = table.field("GRAPH_NAME", String.class);
            if (graphField != null && table.getOptions().type() != org.jooq.TableOptions.TableType.VIEW) {
                held.put(table.getName(), new java.util.HashSet<>(
                    dsl.selectDistinct(graphField).from(table).fetch(0, String.class)));
            }
        }
        return held;
    }

    private static java.util.Set<String> union(java.util.Set<String> names, String... more) {
        var all = new java.util.HashSet<>(names);
        all.addAll(List.of(more));
        return all;
    }

    private static Path directory(Path path) {
        try {
            return java.nio.file.Files.createDirectories(path);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** The graph's {@code store_graph} row. */
    private static Record graphRow(DSLContext dsl, String graphName) {
        return dsl.selectFrom(STORE_GRAPH).where(STORE_GRAPH.GRAPH_NAME.eq(graphName)).fetchOne();
    }

    /** The graph's recipe rows, in recipe order, rendered for comparison. */
    private static List<String> recipeRows(DSLContext dsl, String graphName) {
        var r = STORE_GRAPH_SCHEMA_INPUT;
        return dsl.select(r.ORDINAL, r.KIND, r.ENTRY_VALUE, r.TAG, r.DESCRIPTION_NOTE)
            .from(r)
            .where(r.GRAPH_NAME.eq(graphName))
            .orderBy(r.ORDINAL)
            .fetch(Record::toString);
    }

    /** Every graph-keyed relation's rows for {@code graphName}, rendered stably for comparison. */
    private static java.util.List<String> partitionSnapshot(DSLContext dsl, String graphName) {
        var rows = new java.util.ArrayList<String>();
        var classpath = classpathOf(graphName);
        for (org.jooq.Table<?> table : no.sikt.graphitron.model.Public.PUBLIC.getTables()) {
            if (table.getOptions().type() == org.jooq.TableOptions.TableType.VIEW) {
                continue;
            }
            var graphField = table.field("GRAPH_NAME", String.class);
            var classpathField = table.field("CLASSPATH_ID", String.class);
            // A relation keyed by the ordered classpath the graph reads is the graph's too, shared
            // with every graph reading the same entries in the same order.
            var partition = graphField != null ? graphField.eq(graphName)
                : classpathField != null ? classpathField.eq(classpath) : null;
            if (partition == null) {
                continue;
            }
            dsl.selectFrom(table).where(partition).fetch()
                .forEach(record -> rows.add(table.getName() + "|" + record));
        }
        java.util.Collections.sort(rows);
        return rows;
    }

    /** The ordered classpath {@code graphName} reads, as a scalar subquery. */
    private static org.jooq.Field<String> classpathOf(String graphName) {
        var g = no.sikt.graphitron.model.Tables.CODE_GRAPH_CLASSPATH;
        return field(org.jooq.impl.DSL.select(g.CLASSPATH_ID).from(g).where(g.GRAPH_NAME.eq(graphName)));
    }

    /** The first primary-key column of every base relation, from the booted store's metadata. */
    private static java.util.Map<String, String> leadingPrimaryKeyColumns(GraphitronModelStore store) {
        var leading = new java.util.LinkedHashMap<String, String>();
        store.dsl()
            .select(field(name("TC", "TABLE_NAME"), String.class),
                field(name("KCU", "COLUMN_NAME"), String.class))
            .from(table(name("INFORMATION_SCHEMA", "TABLE_CONSTRAINTS")).as("TC"))
            .join(table(name("INFORMATION_SCHEMA", "KEY_COLUMN_USAGE")).as("KCU"))
            .on(field(name("KCU", "CONSTRAINT_NAME"), String.class)
                .eq(field(name("TC", "CONSTRAINT_NAME"), String.class)))
            .where(field(name("TC", "CONSTRAINT_TYPE"), String.class).eq("PRIMARY KEY"))
            .and(field(name("TC", "TABLE_SCHEMA"), String.class).eq("PUBLIC"))
            .and(field(name("KCU", "ORDINAL_POSITION"), Integer.class).eq(1))
            .fetch()
            .forEach(row -> leading.put(row.value1().toLowerCase(java.util.Locale.ROOT),
                row.value2().toLowerCase(java.util.Locale.ROOT)));
        return leading;
    }
}
