package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeSpec;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a routine write's emitted re-read answers where a record finds no row along its path, run
 * against PostgreSQL over the {@code scenarios/routine-write-reach} fact document. A path of plain
 * to-one hops answers every record in its own slot, a null where no row is; a path that fans out or
 * filters answers the rows it finds, in the records' order, so a record whose row is gone after such
 * a hop answers nothing. A step from a table to itself walks the way the store orients its columns.
 */
@ExecutionTier
class LiftReachExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "liftreach";

    private static EmittedCodeHarness harness;
    private static Map<String, Method> lifts;

    @BeforeAll
    static void emit() throws Exception {
        var rows = FACTS.read("scenarios/routine-write-reach", graph -> LiftQuery.read(graph.handle()));
        var selection = ClassName.get(PACKAGE, "SelectionOccurrences");
        var host = TypeSpec.classBuilder("Lifts").addModifiers(Modifier.PUBLIC);
        var units = new HashMap<String, TypeSpec>();
        for (var row : rows) {
            units.putIfAbsent(PACKAGE + "." + row.targetType(),
                LiftEmitterPipelineTest.projectionStub(row.targetType()));
            host.addMethod(LiftEmitter.lift(row, row.coordinate().substring(row.coordinate().indexOf('.') + 1),
                ClassName.get(PACKAGE, row.targetType()), selection));
        }
        units.put(PACKAGE + ".Lifts", host.build());
        units.put(PACKAGE + ".SelectionOccurrences", LiftEmitterPipelineTest.selectionStub());
        harness = EmittedCodeHarness.compile(units);
        lifts = Arrays.stream(harness.load(PACKAGE + ".Lifts").getDeclaredMethods())
            .collect(Collectors.toMap(Method::getName, Function.identity()));
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    private static final DataFetchingEnvironment ENV =
        DataFetchingEnvironmentImpl.newDataFetchingEnvironment().build();

    private static FilmRecord film(int id) {
        var r = new FilmRecord();
        r.set(Tables.FILM.FILM_ID, id);
        return r;
    }

    private static List<Record> lift(String name, List<? extends Record> records) throws Exception {
        return lift(TestDatabase.dsl(), name, records);
    }

    @SuppressWarnings("unchecked")
    private static List<Record> lift(DSLContext dsl, String name, List<? extends Record> records) throws Exception {
        return (List<Record>) lifts.get(name).invoke(null, ENV, dsl, records);
    }

    /** What {@code read} answers inside a transaction that is rolled back, so what it writes is never seen. */
    private static List<Record> rolledBack(Read read) {
        try {
            TestDatabase.dsl().transaction(configuration -> {
                throw new RolledBack(read.apply(DSL.using(configuration)));
            });
        } catch (RuntimeException e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof RolledBack rolledBack) return rolledBack.answer;
            }
            throw e;
        }
        throw new AssertionError("the transaction was not rolled back");
    }

    private interface Read {
        List<Record> apply(DSLContext tx) throws Exception;
    }

    private static final class RolledBack extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final transient List<Record> answer;

        RolledBack(List<Record> answer) {
            super(null, null, false, false);
            this.answer = answer;
        }
    }

    private static Object language(Record r) {
        return r == null ? null : r.get(Tables.LANGUAGE.LANGUAGE_ID.getName());
    }

    private static Object categoryName(Record r) {
        return r == null ? null : r.get(Tables.CATEGORY.NAME.getName());
    }

    @Test
    void plainToOneHopsAnswerEveryRecordInItsSlotWithANullWhereNoRowIs() throws Exception {
        var records = new ArrayList<FilmRecord>();
        records.add(film(1));       // original language 3
        records.add(film(4));       // no original language
        records.add(null);          // handed back as null
        records.add(film(999999));  // gone
        records.add(film(2));       // original language 2
        assertThat(lift("filmOriginalLanguages", records)).extracting(LiftReachExecutionTest::language)
            .containsExactly(3, null, null, null, 2);
    }

    @Test
    void aFanOutAnswersTheRowsFoundSoARowGoneAfterItAnswersNothing() throws Exception {
        // Film 2's one copy is held by store 1, managed by mike; a second copy, written here and
        // rolled back, is held by store 2, which has no manager.
        var lifted = rolledBack(tx -> {
            tx.insertInto(Tables.INVENTORY, Tables.INVENTORY.INVENTORY_ID, Tables.INVENTORY.FILM_ID,
                    Tables.INVENTORY.STORE_ID)
                .values(900, 2, 2).execute();
            return lift(tx, "filmStoreManagers", List.of(film(2), film(999999)));
        });
        assertThat(lifted).extracting(r -> r == null ? null : r.get(Tables.STAFF.USERNAME.getName()))
            .containsExactly("mike");
    }

    @Test
    void aFilteredHopAnswersTheRowsFoundSoARowItRefusesAnswersNothing() throws Exception {
        // Film 2 is filed only under Genre, a root category, which the hop's condition refuses.
        assertThat(lift("filmCategoriesNotRoot", List.of(film(2), film(999999), film(1), film(3))))
            .extracting(LiftReachExecutionTest::categoryName)
            .containsExactly("Comedy", "Animation");
    }

    @Test
    void aStepFromATableToItselfWalksTheWayTheStoreOrientsIt() throws Exception {
        // A list walks category's key to itself back to the rows pointing here: film 1 is filed under
        // Comedy, which has none, and film 2 under Genre, whose children are Action, Animation and
        // Comedy. Joined on the key's constant, the step walked to Genre instead.
        assertThat(lift("filmCategoryChildren", List.of(film(1), film(2))))
            .extracting(LiftReachExecutionTest::categoryName)
            .containsExactly("Action", "Animation", "Comedy");
    }
}
