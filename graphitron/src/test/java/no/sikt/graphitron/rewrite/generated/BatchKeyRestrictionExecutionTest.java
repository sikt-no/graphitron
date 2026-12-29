package no.sikt.graphitron.rewrite.generated;

import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import graphql.schema.DataFetchingFieldSelectionSet;
import no.sikt.graphitron.emit.stub.Selected;
import no.sikt.graphitron.emit.stub.Selection;
import no.sikt.graphitron.generated.facts.batch_key_restriction.Graphitron;
import no.sikt.graphitron.generated.facts.batch_key_restriction.fetchers.ActorCategoryFilmCountFetchers;
import no.sikt.graphitron.generated.facts.batch_key_restriction.fetchers.ActorFetchers;
import no.sikt.graphitron.generated.facts.batch_key_restriction.util.Connections;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.Query;
import org.jooq.Record;
import org.jooq.Record1;
import org.jooq.Record2;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The child list, connection and single loads of the fact scenario
 * {@code batch-key-restriction.graphqls}, called directly against the shared database. Each is a target lift over the grouping view
 * {@code actor_category_film_count_keyed}, so its statement restricts the view's key columns to the
 * batch's values beside the parent-input join. The restriction is redundant by construction, so
 * the rows are the same as without it; the rows-visited case is what shows it reaching the view.
 * The view counts each actor's films per category: actor 1 has one film in each of categories 1, 3
 * and 4, actor 2 two in category 4, actor 3 two in category 1, and actor 4 none. {@code film_actor}
 * holds seven rows, five of them actor 1's and actor 2's.
 */
@ExecutionTier
class BatchKeyRestrictionExecutionTest {

    private static DataFetchingEnvironment env(DSLContext dsl, Map<String, Object> arguments,
            DataFetchingFieldSelectionSet selection) {
        var input = Graphitron.newExecutionInput(dsl).query("{ filmCounts { filmCount } }").build();
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .graphQLContext(input.getGraphQLContext())
            .dataLoaderRegistry(input.getDataLoaderRegistry())
            .arguments(arguments)
            .selectionSet(selection)
            .build();
    }

    /** A selection of the count row's own fields, as {@code { categoryId filmCount }} hands it over. */
    private static DataFetchingFieldSelectionSet countFields(String typeName) {
        return Selection.of(
            new Selected("categoryId", "categoryId", List.of(typeName)),
            new Selected("filmCount", "filmCount", List.of(typeName)));
    }

    /** A count row as {@code category:films}. */
    private static String countOf(Record row) {
        return row.get("category_id", Integer.class) + ":" + row.get("film_count", Integer.class);
    }

    /** A context over the shared database keeping every statement it runs. */
    private static DSLContext recording(List<Query> statements) {
        return TestDatabase.dsl().configuration()
            .derive(new DefaultExecuteListenerProvider(new ExecuteListener() {
                @Override
                public void executeStart(ExecuteContext ctx) {
                    statements.add(ctx.query());
                }
            }))
            .dsl();
    }

    @Test
    void eachActorGetsItsOwnCounts_andAnActorWithNoneGetsNone() {
        // A child list the store loads: one statement for every actor, each actor's rows in its order.
        var actors = List.of(actor(2), actor(1), actor(4));
        Map<Record1<Integer>, List<Record>> byActor = ActorFetchers.filmCounts$Load(new LinkedHashSet<>(actors),
            env(TestDatabase.dsl(), Map.of(), countFields("ActorCategoryFilmCount")), TestDatabase.dsl());

        assertThat(actors.stream().map(a -> byActor.get(a).stream().map(BatchKeyRestrictionExecutionTest::countOf).toList()).toList())
            .containsExactly(List.of("4:2"), List.of("1:1", "3:1", "4:1"), List.of());
    }

    @Test
    void eachActorPagesItsOwnCounts_andCountsThemAll() {
        // A child connection the store loads: one keyed page per actor, each a LATERAL read of the
        // view correlated with that actor's key.
        var env = env(TestDatabase.dsl(), Map.of("first", 2),
            Selection.of(new Selected("pageInfo", "pageInfo", List.of("ActorCategoryFilmCountsConnection"))));
        var actors = List.of(actor(1), actor(3), actor(4));
        Map<Record1<Integer>, Connections.ActorCategoryFilmCountsConnection> byActor =
            ActorFetchers.filmCountsByCategory$Load(new LinkedHashSet<>(actors), env, TestDatabase.dsl());
        var pages = actors.stream().map(byActor::get).toList();

        assertThat(pages.stream().map(p -> p.nodes().stream().map(r -> r.get("category_id", Integer.class)).toList()).toList())
            .containsExactly(List.of(1, 3), List.of(1), List.of());
        assertThat(pages.stream().map(p -> p.pageInfo().hasNextPage()).toList())
            .containsExactly(true, false, false);
        assertThat(pages.stream().map(p -> p.totalCount(env)).toList()).containsExactly(3, 1, 0);
    }

    /** An actor's key, as the frame reads it off the parent's row. */
    private static Record1<Integer> actor(int id) {
        return DSL.using(SQLDialect.POSTGRES).newRecord(DSL.field(DSL.name("actor_id"), Integer.class)).values(id);
    }

    @Test
    void aTwoColumnKeyReadsExactlyEachParentsOwnRow_noRowTheColumnsCrossInto() {
        // A single child the store loads: one qualifier per key column, actor_id in (1, 2) and
        // category_id in (1, 4), which admits (1, 4) and (2, 1) as well. (1, 4) is a row of the view;
        // neither parent may receive it, the parent-input join pairing the columns exactly.
        var first = countRow(1, 1);
        var second = countRow(2, 4);
        Map<Record2<Integer, Integer>, Record> rows = ActorCategoryFilmCountFetchers.sameRow$Load(
            new LinkedHashSet<>(List.of(first, second)),
            env(TestDatabase.dsl(), Map.of(), Selection.of(
                new Selected("actorId", "actorId", List.of("ActorCategoryFilmCountRow")),
                new Selected("categoryId", "categoryId", List.of("ActorCategoryFilmCountRow")),
                new Selected("filmCount", "filmCount", List.of("ActorCategoryFilmCountRow")))),
            TestDatabase.dsl());

        assertThat(rows).hasSize(2);
        assertThat(rows.get(first).get("actor_id", Integer.class)).isEqualTo(1);
        assertThat(countOf(rows.get(first))).isEqualTo("1:1");
        assertThat(rows.get(second).get("actor_id", Integer.class)).isEqualTo(2);
        assertThat(countOf(rows.get(second))).isEqualTo("4:2");
    }

    /** A count row's key, as the load reads it off the parent's row. */
    private static Record2<Integer, Integer> countRow(int actorId, int categoryId) {
        return DSL.using(SQLDialect.POSTGRES).newRecord(DSL.field(DSL.name("actor_id"), Integer.class),
            DSL.field(DSL.name("category_id"), Integer.class)).values(actorId, categoryId);
    }

    @Test
    void theViewIsComputedForTheBatchsActorsOnly() {
        // The goal's evidence, which rows cannot show: run under EXPLAIN ANALYZE, the statement
        // the batch of actors 1 and 2 sends reads five of film_actor's seven rows beneath the
        // view's aggregate, the restriction on the view's actor_id having reached the scan. Joined
        // to the batch's keys alone, Postgres computes the whole view and reads all seven.
        var statements = new ArrayList<Query>();
        var dsl = recording(statements);
        ActorFetchers.filmCounts$Load(new LinkedHashSet<>(List.of(actor(1), actor(2))),
            env(dsl, Map.of(), countFields("ActorCategoryFilmCount")), dsl);
        assertThat(statements).as("the batch is one statement").hasSize(1);

        String plan = TestDatabase.dsl()
            .resultQuery("explain (analyze, format json) {0}", statements.get(0))
            .fetchSingle(0, String.class);
        BigDecimal visited = TestDatabase.dsl()
            .resultQuery("""
                select coalesce(sum(cast(n ->> 'Actual Rows' as numeric) * cast(n ->> 'Actual Loops' as numeric)), 0)
                  from jsonb_path_query(cast({0} as jsonb), cast({1} as jsonpath)) as n""",
                DSL.val(plan), DSL.val("strict $.** ? (@.\"Relation Name\" == \"film_actor\")"))
            .fetchSingle(0, BigDecimal.class);

        assertThat(visited).as("film_actor rows the view's scan returned, actor 1's three and actor 2's two")
            .isEqualByComparingTo("5");
    }
}
