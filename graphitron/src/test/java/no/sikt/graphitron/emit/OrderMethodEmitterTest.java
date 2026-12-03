package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import graphql.schema.DataFetchingEnvironment;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.OrderByResultClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.PageInfoClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.SortField;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link OrderMethodEmitter}'s {@code <Table>Orders} units and {@link OrderedEmitter}'s carrier, emitted
 * from the store's orders, compiled as a consumer compiles them and run against PostgreSQL. Each order's
 * method orders a select over its table and seeks with jOOQ's typed {@code seek} past a cursor the
 * connection helper wrote, and the rows that come back are checked against the same order written out
 * by hand: walked forward a page at a time and back again, with no cursor, in the request's direction,
 * down a path, collated, over a column the database writes in a cursor, over two tables of one name in
 * two schemas through units of their own, and refused for a cursor of another order's arity. Read over the {@code scenarios/order-methods} fact document.
 */
@ExecutionTier
class OrderMethodEmitterTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "ordermethods";
    private static final String UTIL = PACKAGE + ".util";
    private static final ClassName CONTEXT = ClassName.get(PACKAGE + ".schema", "GraphitronContext");

    private static EmittedCodeHarness harness;
    private static Method films;
    private static Method sortValues;
    private static Method events;

    @BeforeAll
    static void emit() throws Exception {
        var orders = FACTS.read("scenarios/order-methods", graph -> OrderMethodQuery.read(graph.handle()));
        int arity = orders.stream().mapToInt(OrderMethodEmitter::arity).max().orElseThrow();
        var units = new ArrayList<JavaFile>(OrderMethodEmitter.render(orders, PACKAGE, UTIL));
        units.add(JavaFile.builder(UTIL, OrderedEmitter.render(arity,
            ClassName.get(UTIL, ConnectionHelperClassGenerator.CLASS_NAME))).build());
        for (var spec : ConnectionHelperClassGenerator.generate(PACKAGE, false, OptionalInt.empty())) {
            units.add(JavaFile.builder(UTIL, spec).build());
        }
        for (var spec : ColumnValuesClassGenerator.generate()) {
            units.add(JavaFile.builder(UTIL, spec).build());
        }
        for (var spec : PageInfoClassGenerator.generate()) {
            units.add(JavaFile.builder(UTIL, spec).build());
        }
        for (var spec : OrderByResultClassGenerator.generate()) {
            units.add(JavaFile.builder(UTIL, spec).build());
        }
        for (var spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".schema", spec).build());
        }
        units.add(JavaFile.builder(PACKAGE + ".schema", contextStub()).build());
        var dir = Files.createTempDirectory("ordermethods");
        var files = new ArrayList<Path>();
        for (var unit : units) {
            files.add(unit.writeToPath(dir));
        }
        var probes = dir.resolve(PACKAGE).resolve("Probes.java");
        Files.writeString(probes, PROBES);
        files.add(probes);
        harness = EmittedCodeHarness.compileFilesStrictly(files);
        var cls = harness.load(PACKAGE + ".Probes");
        films = cls.getMethod("films", DSLContext.class, String.class, String.class, String.class, boolean.class, int.class);
        sortValues = cls.getMethod("sortValues", DSLContext.class, String.class, String.class, boolean.class, int.class);
        events = cls.getMethod("events", DSLContext.class, String.class, int.class);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    /**
     * The calls a fetcher makes, written as a consumer would: the order's method, reversed for a backward
     * page, the cursor decoded into fields of the order's own types, and jOOQ's typed seek. A page is the
     * ids it read, in the order's direction, and the cursors of its first and last rows.
     */
    private static final String PROBES = """
        package ordermethods;

        import java.util.ArrayList;
        import java.util.Collections;
        import java.util.List;
        import org.jooq.DSLContext;
        import org.jooq.Field;
        import org.jooq.Record;
        import org.jooq.SortOrder;
        import org.jooq.Table;
        import ordermethods.orders.public_.CursorSortValueOrders;
        import ordermethods.orders.public_.FilmOrders;
        import ordermethods.util.ConnectionHelper;
        import ordermethods.util.Ordered;
        import static no.sikt.graphitron.rewrite.test.jooq.multischema_a.Tables.EVENT;
        import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.CURSOR_SORT_VALUE;
        import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.FILM;

        public final class Probes {

            public static Object[] films(DSLContext dsl, String order, String dir, String cursor, boolean backward,
                                         int size) {
                return switch (order) {
                    case "primaryKey" -> page1(dsl, FILM, FILM.FILM_ID, FilmOrders.primaryKey(FILM), cursor, backward, size);
                    case "TITLE" -> page2(dsl, FILM, FILM.FILM_ID, dir == null ? FilmOrders.filmSort$TITLE(FILM)
                        : FilmOrders.filmSort$TITLE(FILM, SortOrder.valueOf(dir)), cursor, backward, size);
                    case "LENGTH_DESC" -> page2(dsl, FILM, FILM.FILM_ID, dir == null ? FilmOrders.filmSort$LENGTH_DESC(FILM)
                        : FilmOrders.filmSort$LENGTH_DESC(FILM, SortOrder.valueOf(dir)), cursor, backward, size);
                    case "ORIGINAL_LANGUAGE" -> page2(dsl, FILM, FILM.FILM_ID, dir == null
                        ? FilmOrders.filmSort$ORIGINAL_LANGUAGE(FILM)
                        : FilmOrders.filmSort$ORIGINAL_LANGUAGE(FILM, SortOrder.valueOf(dir)), cursor, backward, size);
                    case "TITLE_C" -> page2(dsl, FILM, FILM.FILM_ID, FilmOrders.filmSort$TITLE_C(FILM), cursor, backward,
                        size);
                    case "filmsByRate" -> page3(dsl, FILM, FILM.FILM_ID, FilmOrders.query$filmsByRate(FILM), cursor,
                        backward, size);
                    default -> throw new IllegalArgumentException(order);
                };
            }

            public static Object[] sortValues(DSLContext dsl, String order, String cursor, boolean backward, int size) {
                var t = CURSOR_SORT_VALUE;
                return switch (order) {
                    case "NUMBERS" -> page2(dsl, t, t.ROW_ID, CursorSortValueOrders.sortValueSort$NUMBERS(t), cursor,
                        backward, size);
                    case "AT_TIME" -> page2(dsl, t, t.ROW_ID, CursorSortValueOrders.sortValueSort$AT_TIME(t), cursor,
                        backward, size);
                    default -> throw new IllegalArgumentException(order);
                };
            }

            public static Object[] events(DSLContext dsl, String schema, int size) {
                var b = no.sikt.graphitron.rewrite.test.jooq.multischema_b.Tables.EVENT;
                return switch (schema) {
                    case "multischema_a" -> page1(dsl, EVENT, EVENT.EVENT_ID,
                        ordermethods.orders.multischema_a.EventOrders.primaryKey(EVENT), null, false, size);
                    case "multischema_b" -> page1(dsl, b, b.EVENT_ID,
                        ordermethods.orders.multischema_b.EventOrders.primaryKey(b), null, false, size);
                    default -> throw new IllegalArgumentException(schema);
                };
            }

            static <T1> Object[] page1(DSLContext dsl, Table<?> table, Field<Integer> id, Ordered.Of1<T1> order,
                                       String cursor, boolean backward, int size) {
                var seek = backward ? order.reversed() : order;
                var after = seek.after(cursor);
                List<Field<?>> columns = List.of(order.s1().$field());
                var rows = dsl.select(fields(id, columns)).from(table)
                    .orderBy(seek.s1()).seek(after.field1()).limit(size).fetch();
                return page(rows, id, columns, backward);
            }

            static <T1, T2> Object[] page2(DSLContext dsl, Table<?> table, Field<Integer> id, Ordered.Of2<T1, T2> order,
                                           String cursor, boolean backward, int size) {
                var seek = backward ? order.reversed() : order;
                var after = seek.after(cursor);
                List<Field<?>> columns = List.of(order.s1().$field(), order.s2().$field());
                var rows = dsl.select(fields(id, columns)).from(table)
                    .orderBy(seek.s1(), seek.s2()).seek(after.field1(), after.field2()).limit(size).fetch();
                return page(rows, id, columns, backward);
            }

            static <T1, T2, T3> Object[] page3(DSLContext dsl, Table<?> table, Field<Integer> id,
                                               Ordered.Of3<T1, T2, T3> order, String cursor, boolean backward, int size) {
                var seek = backward ? order.reversed() : order;
                var after = seek.after(cursor);
                List<Field<?>> columns = List.of(order.s1().$field(), order.s2().$field(), order.s3().$field());
                var rows = dsl.select(fields(id, columns)).from(table)
                    .orderBy(seek.s1(), seek.s2(), seek.s3()).seek(after.field1(), after.field2(), after.field3())
                    .limit(size).fetch();
                return page(rows, id, columns, backward);
            }

            private static List<Field<?>> fields(Field<Integer> id, List<Field<?>> columns) {
                var out = new ArrayList<Field<?>>();
                out.add(id);
                out.addAll(columns);
                out.addAll(ConnectionHelper.cursorTexts(columns, columns));
                return out;
            }

            private static Object[] page(List<? extends Record> rows, Field<Integer> id, List<Field<?>> columns,
                                         boolean backward) {
                var read = new ArrayList<Record>(rows);
                if (backward) Collections.reverse(read);
                var ids = new ArrayList<Integer>();
                for (var row : read) ids.add(row.get(id));
                String first = read.isEmpty() ? null : ConnectionHelper.encodeCursor(read.get(0), columns);
                String last = read.isEmpty() ? null : ConnectionHelper.encodeCursor(read.get(read.size() - 1), columns);
                return new Object[] {ids, first, last};
            }
        }
        """;

    /** The request's context, which the connection helper's runtime names. */
    private static TypeSpec contextStub() {
        return TypeSpec.classBuilder(CONTEXT.simpleName()).addModifiers(Modifier.PUBLIC)
            .addField(DSLContext.class, "dsl", Modifier.PUBLIC, Modifier.STATIC)
            .addMethod(MethodSpec.methodBuilder("getDslContext").addModifiers(Modifier.PUBLIC)
                .returns(DSLContext.class).addParameter(DataFetchingEnvironment.class, "env")
                .addStatement("return dsl").build())
            .build();
    }

    private record Page(List<Integer> ids, String first, String last) {}

    @SuppressWarnings("unchecked")
    private static Page page(Method probe, Object... args) throws Exception {
        var all = new Object[args.length + 1];
        all[0] = TestDatabase.dsl();
        System.arraycopy(args, 0, all, 1, args.length);
        try {
            var read = (Object[]) probe.invoke(null, all);
            return new Page((List<Integer>) read[0], (String) read[1], (String) read[2]);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof Exception cause ? cause : e;
        }
    }

    private static Page film(String order, String dir, String cursor, boolean backward) throws Exception {
        return page(films, order, dir, cursor, backward, 2);
    }

    /** Every film, two to a page from no cursor to the last, each page after the one before's last row. */
    private static List<Integer> walk(String order, String dir) throws Exception {
        var out = new ArrayList<Integer>();
        String cursor = null;
        while (true) {
            var page = film(order, dir, cursor, false);
            out.addAll(page.ids());
            if (page.ids().size() < 2) return out;
            cursor = page.last();
        }
    }

    /** Every film, two to a page from the last backward, each page before the one after's first row. */
    private static List<Integer> walkBack(String order, String dir, String fromLast) throws Exception {
        var out = new ArrayList<Integer>();
        String cursor = fromLast;
        while (true) {
            var page = film(order, dir, cursor, true);
            out.addAll(0, page.ids());
            if (page.ids().size() < 2) return out;
            cursor = page.first();
        }
    }

    private static List<Integer> films(SortField<?>... order) {
        return TestDatabase.dsl().select(Tables.FILM.FILM_ID).from(Tables.FILM).orderBy(order)
            .fetch(Tables.FILM.FILM_ID);
    }

    @Test
    void aChoiceIsWalkedForwardAPageAtATimeInItsOrderWithItsKeyAsTheTiebreak() throws Exception {
        assertThat(walk("TITLE", null)).isEqualTo(films(Tables.FILM.TITLE.asc(), Tables.FILM.FILM_ID.asc()));
        assertThat(walk("LENGTH_DESC", null))
            .isEqualTo(films(Tables.FILM.LENGTH.desc().nullsLast(), Tables.FILM.FILM_ID.desc()));
        assertThat(walk("primaryKey", null)).isEqualTo(films(Tables.FILM.FILM_ID.asc()));
    }

    @Test
    void aDefaultOverColumnsInTheirOwnDirectionsIsCompletedInTheLastOnesDirection() throws Exception {
        assertThat(walk("filmsByRate", null)).isEqualTo(
            films(Tables.FILM.RENTAL_RATE.desc(), Tables.FILM.TITLE.asc(), Tables.FILM.FILM_ID.asc()));
    }

    @Test
    void aWalkBackwardFromTheLastRowReadsTheRowsBeforeItInTheSameOrder() throws Exception {
        var forward = walk("TITLE", null);
        String last = null;
        for (String cursor = null; ; cursor = last) {
            var page = film("TITLE", null, cursor, false);
            if (page.ids().isEmpty()) break;
            last = page.last();
        }
        assertThat(walkBack("TITLE", null, last)).isEqualTo(forward.subList(0, forward.size() - 1));
    }

    @Test
    void theRequestsDirectionReversesTheWholeOrder() throws Exception {
        assertThat(walk("TITLE", "DESC")).isEqualTo(films(Tables.FILM.TITLE.desc(), Tables.FILM.FILM_ID.desc()));
        assertThat(walk("TITLE", "ASC")).isEqualTo(walk("TITLE", null));
    }

    @Test
    void theRequestsDirectionTurnsAKeyWrittenDescendingAscendingWithItsNullRowsStillLast() throws Exception {
        assertThat(walk("LENGTH_DESC", "DESC"))
            .isEqualTo(films(Tables.FILM.LENGTH.asc().nullsLast(), Tables.FILM.FILM_ID.asc()));
        assertThat(walk("LENGTH_DESC", "ASC")).isEqualTo(walk("LENGTH_DESC", null));
    }

    @Test
    void noCursorReadsTheFirstPage() throws Exception {
        assertThat(film("TITLE", null, null, false).ids())
            .isEqualTo(films(Tables.FILM.TITLE.asc(), Tables.FILM.FILM_ID.asc()).subList(0, 2));
    }

    @Test
    void aKeyDownAPathSortsItsRowsWithNoRelatedRowLast() throws Exception {
        var expected = TestDatabase.dsl().select(Tables.FILM.FILM_ID).from(Tables.FILM)
            .leftJoin(Tables.LANGUAGE).on(Tables.LANGUAGE.LANGUAGE_ID.eq(Tables.FILM.ORIGINAL_LANGUAGE_ID))
            .orderBy(Tables.LANGUAGE.NAME.asc().nullsLast(), Tables.FILM.FILM_ID.asc())
            .fetch(Tables.FILM.FILM_ID);
        assertThat(walk("ORIGINAL_LANGUAGE", null)).isEqualTo(expected);
        var reversed = TestDatabase.dsl().select(Tables.FILM.FILM_ID).from(Tables.FILM)
            .leftJoin(Tables.LANGUAGE).on(Tables.LANGUAGE.LANGUAGE_ID.eq(Tables.FILM.ORIGINAL_LANGUAGE_ID))
            .orderBy(Tables.LANGUAGE.NAME.desc().nullsLast(), Tables.FILM.FILM_ID.desc())
            .fetch(Tables.FILM.FILM_ID);
        assertThat(walk("ORIGINAL_LANGUAGE", "DESC")).isEqualTo(reversed);
    }

    @Test
    void aCollatedKeySortsAsItsCollationDoes() throws Exception {
        assertThat(walk("TITLE_C", null))
            .isEqualTo(films(Tables.FILM.TITLE.collate("C").asc(), Tables.FILM.FILM_ID.asc()));
    }

    @Test
    void aKeyTheDatabaseWritesInTheCursorIsSoughtByTheDatabase() throws Exception {
        var t = Tables.CURSOR_SORT_VALUE;
        for (var order : List.of("NUMBERS", "AT_TIME")) {
            var walked = new ArrayList<Integer>();
            String cursor = null;
            while (true) {
                var page = page(sortValues, order, cursor, false, 2);
                walked.addAll(page.ids());
                if (page.ids().size() < 2) break;
                cursor = page.last();
            }
            var column = "NUMBERS".equals(order) ? t.NUMBERS : t.AT_TIME;
            var expected = TestDatabase.dsl().select(t.ROW_ID).from(t).orderBy(column.asc(), t.ROW_ID.asc())
                .fetch(t.ROW_ID);
            assertThat(walked).as(order).isEqualTo(expected);
        }
    }

    @Test
    void twoTablesOfOneNameInTwoSchemasAreEachReadThroughTheirOwnSchemasUnit() throws Exception {
        assertThat(page(events, "multischema_a", 10).ids()).containsExactly(10);
        assertThat(page(events, "multischema_b", 10).ids()).containsExactly(20);
    }

    @Test
    void aCursorOfAnotherOrdersArityIsAClientError() {
        assertThatThrownBy(() -> {
            var rate = film("filmsByRate", null, null, false);
            film("TITLE", null, rate.last(), false);
        }).hasMessageContaining("cursor is not valid");
    }
}
