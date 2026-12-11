package no.sikt.graphitron.rewrite.generators.util;

import com.palantir.javapoet.JavaFile;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingFieldSelectionSet;
import graphql.schema.SelectedField;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The emitted {@code ConnectionHelper.BatchFacets}, compiled and run against PostgreSQL over a batch
 * of three parents, two films and a key no film has: one grouped statement fills every parent's
 * buckets the first time any slot is read, a parent with no rows gets an empty list per selected
 * facet, and a failed statement is rethrown by later slots without running again. The single-page
 * {@code facetBuckets} it shares its arms with is read beside it.
 */
@ExecutionTier
class BatchFacetsTest {

    private static final String PACKAGE = "batchfacets";
    private static final String HELPER = PACKAGE + ".util." + ConnectionHelperClassGenerator.CLASS_NAME;
    private static final no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film FILM = Tables.FILM;

    private static EmittedCodeHarness harness;
    private static Constructor<?> facetSpec;
    private static Constructor<?> batchFacets;
    private static Method slot;
    private static Method slotBuckets;
    private static Method facetBuckets;

    @BeforeAll
    static void emit() throws Exception {
        var units = new ArrayList<JavaFile>();
        for (var spec : ConnectionHelperClassGenerator.generate(PACKAGE, true, OptionalInt.empty())) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : ColumnValuesClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".schema", spec).build());
        }
        var dir = Files.createTempDirectory("batchfacets");
        var files = new ArrayList<Path>();
        for (var unit : units) {
            files.add(unit.writeToPath(dir));
        }
        harness = EmittedCodeHarness.compileFilesStrictly(files);
        var helper = harness.load(HELPER);
        var spec = harness.load(HELPER + "$" + ConnectionHelperClassGenerator.FACET_SPEC_CLASS_NAME);
        var batch = harness.load(HELPER + "$" + ConnectionHelperClassGenerator.BATCH_FACETS_CLASS_NAME);
        var slotClass = harness.load(HELPER + "$" + ConnectionHelperClassGenerator.BATCH_FACETS_CLASS_NAME
            + "$" + ConnectionHelperClassGenerator.SLOT_CLASS_NAME);
        facetSpec = spec.getConstructor(String.class, Table.class, Field.class, boolean.class, Field[].class);
        batchFacets = batch.getConstructor(Condition.class, Map.class, List.class, Field.class, int.class);
        slot = batch.getMethod("slot", int.class);
        slotBuckets = slotClass.getMethod("buckets", DSLContext.class, DataFetchingEnvironment.class);
        facetBuckets = helper.getMethod("facetBuckets", DSLContext.class, DataFetchingEnvironment.class,
            Condition.class, Map.class, List.class);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    /** Parents 0 and 1 are films 1 and 2; parent 2's key matches no film. */
    private static final Table<?> PARENT_INPUT = DSL.values(DSL.row(0, 1), DSL.row(1, 2), DSL.row(2, -1))
        .as("parentInput", "idx", "film_id");
    private static final Field<Integer> IDX = PARENT_INPUT.field("idx", Integer.class);
    private static final Table<?> SOURCE = PARENT_INPUT.join(FILM)
        .on(FILM.FILM_ID.eq(PARENT_INPUT.field("film_id", Integer.class)));

    private static Object spec(String label, Table<?> source, Field<?> column) throws Exception {
        return facetSpec.newInstance(label, source, column, true, new Field<?>[0]);
    }

    private static Object batch(Object... specs) throws Exception {
        var conditions = new LinkedHashMap<String, Condition>();
        return batchFacets.newInstance(DSL.noCondition(), conditions, List.of(specs), IDX, 3);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, List<Map<String, Object>>> buckets(Object batch, int index, DSLContext dsl,
            String... selected) throws Throwable {
        try {
            return (Map<String, List<Map<String, Object>>>) slotBuckets.invoke(slot.invoke(batch, index), dsl,
                environment(selected));
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /** An environment whose selection holds the facet labels {@code selected}, all it is read for. */
    private static DataFetchingEnvironment environment(String... selected) {
        var fields = new ArrayList<SelectedField>();
        for (var name : selected) {
            fields.add((SelectedField) Proxy.newProxyInstance(BatchFacetsTest.class.getClassLoader(),
                new Class<?>[] {SelectedField.class}, (p, m, a) -> m.getName().equals("getName") ? name : null));
        }
        var selection = (DataFetchingFieldSelectionSet) Proxy.newProxyInstance(BatchFacetsTest.class.getClassLoader(),
            new Class<?>[] {DataFetchingFieldSelectionSet.class},
            (p, m, a) -> m.getName().equals("getImmediateFields") ? fields : null);
        return (DataFetchingEnvironment) Proxy.newProxyInstance(BatchFacetsTest.class.getClassLoader(),
            new Class<?>[] {DataFetchingEnvironment.class},
            (p, m, a) -> m.getName().equals("getSelectionSet") ? selection : null);
    }

    /** The test database's context, counting the statements it runs into {@code count}. */
    private static DSLContext counting(AtomicInteger count) {
        return DSL.using(TestDatabase.dsl().configuration().derive(
            new org.jooq.impl.DefaultExecuteListenerProvider(new org.jooq.ExecuteListener() {
                @Override
                public void executeStart(org.jooq.ExecuteContext ctx) {
                    count.incrementAndGet();
                }
            })));
    }

    private static List<Object> values(Map<String, List<Map<String, Object>>> buckets, String label) {
        return buckets.get(label).stream().map(b -> b.get("value")).toList();
    }

    @Test
    @DisplayName("one statement buckets every parent of the batch, each its own rows only")
    void oneStatementServesEverySlot() throws Throwable {
        var count = new AtomicInteger();
        var dsl = counting(count);
        var batch = batch(spec("length", SOURCE, FILM.LENGTH), spec("title", SOURCE, FILM.TITLE));
        var lengths = TestDatabase.dsl().select(FILM.FILM_ID, FILM.LENGTH).from(FILM).where(FILM.FILM_ID.in(1, 2))
            .fetchMap(FILM.FILM_ID, FILM.LENGTH);

        var first = buckets(batch, 0, dsl, "length", "title");
        var second = buckets(batch, 1, dsl, "length", "title");

        assertThat(count.get()).isEqualTo(1);
        assertThat(values(first, "length")).containsExactly(lengths.get(1));
        assertThat(values(second, "length")).containsExactly(lengths.get(2));
        assertThat(first.get("length")).allSatisfy(b -> assertThat(b.get("count")).isEqualTo(1));
        assertThat(first).containsOnlyKeys("length", "title");
    }

    @Test
    @DisplayName("a parent with no rows has an empty list per selected facet")
    void aParentWithNoRowsHasEmptyBuckets() throws Throwable {
        var batch = batch(spec("length", SOURCE, FILM.LENGTH), spec("title", SOURCE, FILM.TITLE));

        var none = buckets(batch, 2, TestDatabase.dsl(), "length");

        assertThat(none).containsOnlyKeys("length");
        assertThat(none.get("length")).isEmpty();
    }

    @Test
    @DisplayName("nothing selected runs nothing")
    void nothingSelectedRunsNothing() throws Throwable {
        var count = new AtomicInteger();
        var batch = batch(spec("length", SOURCE, FILM.LENGTH));

        assertThat(buckets(batch, 0, counting(count))).isEmpty();
        assertThat(count.get()).isZero();
    }

    @Test
    @DisplayName("a failed statement is rethrown by every later slot without running again")
    void aFailureIsKeptAndRethrown() throws Throwable {
        var count = new AtomicInteger();
        var dsl = counting(count);
        var batch = batch(spec("broken", SOURCE, DSL.field(DSL.name("no_such_column"), Integer.class)));

        var first = catchThrowable(() -> buckets(batch, 0, dsl, "broken"));
        var second = catchThrowable(() -> buckets(batch, 1, dsl, "broken"));

        assertThat(first).isInstanceOf(org.jooq.exception.DataAccessException.class);
        assertThat(second).isSameAs(first);
        assertThat(count.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("the single-page facetBuckets buckets through the same arms, without the batch index")
    @SuppressWarnings("unchecked")
    void facetBucketsSharesTheArms() throws Throwable {
        var specs = List.of(spec("length", FILM, FILM.LENGTH));
        var filmIds = FILM.FILM_ID.in(1, 2);
        var expected = TestDatabase.dsl().select(FILM.LENGTH).from(FILM).where(filmIds).fetch(FILM.LENGTH);

        var buckets = (Map<String, List<Map<String, Object>>>) facetBuckets.invoke(null, TestDatabase.dsl(),
            environment("length"), filmIds, Map.of(), specs);

        assertThat(values(buckets, "length")).containsExactlyInAnyOrderElementsOf(expected.stream().distinct().toList());
    }
}
