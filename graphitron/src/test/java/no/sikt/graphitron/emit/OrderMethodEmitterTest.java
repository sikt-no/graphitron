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
import org.jooq.Field;
import org.jooq.SortField;
import org.jooq.impl.QOM;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link OrderMethodEmitter}'s {@code <Table>Orders} units and {@link OrderedEmitter}'s carrier, emitted
 * from the store's orders, compiled as a consumer compiles them and run against PostgreSQL. Each order's
 * carrier pages a select over its table as a connection's page does, through the connection helper's
 * page request, its own {@code page} and its cursor fields, and the rows that come back are checked
 * against the same order written out by hand: walked forward a page at a time and back again, with no
 * cursor, in the request's direction, across a key's {@code NULL} rows, down a path beside selected
 * columns of its names, collated, over a column the database writes in a cursor, over two tables of one
 * name in two schemas through units of their own, from a cursor written before the page read its
 * carrier, and refused for a cursor of another order's arity. Each order's cursor fields are the
 * table's own columns bare and a path key's value under an alias, as its method decides them. Read
 * over the {@code scenarios/order-methods} fact document.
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
    private static Method besideNamesakes;
    private static Method cursorFields;
    private static Method pageSelect;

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
        besideNamesakes = cls.getMethod("filmsBesideNamesakes", DSLContext.class, String.class, boolean.class,
            int.class);
        cursorFields = cls.getMethod("cursorFields", String.class);
        pageSelect = cls.getMethod("pageSelect", String.class);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @Test
    void aKeylessTablesKeyIsReadInTheColumnsTheStoreStates() {
        // role_assignment has no primary key; RoleHolder.rolesUnordered reads it in #tableKey, its every
        // sortable column, and RoleHolder.rolesOrdered in its @defaultOrder.
        var orders = FACTS.read("defects/ordering-refusals", graph -> OrderMethodQuery.read(graph.handle()));
        var keyless = orders.stream().filter(order -> order.table().tableName().equals("role_assignment")).toList();
        assertThat(keyless).extracting(OrderMethodQuery.Order::choice)
            .contains("#tableKey", "RoleHolder.rolesOrdered");
        assertThat(keyless).filteredOn(order -> order.choice().equals("#tableKey")).singleElement()
            .satisfies(order -> assertThat(order.keys()).extracting(key -> key.column().sqlName())
                .containsExactly("holder_id", "role_code", "role_name"));
    }

    /**
     * The calls a connection's page makes, written as a consumer would: the page the connection helper
     * requests over the order's sort fields, its cursor fields and the selection, and the order's own
     * {@code page}, which reverses it for a backward page, decodes the cursor into fields of the order's
     * own types and seeks with jOOQ's typed seek. A page is the ids it read, in the order's direction,
     * and the cursors of its first and last rows, written as the connection writes them.
     */
    private static final String PROBES = """
        package ordermethods;

        import java.util.ArrayList;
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
                return page(dsl, FILM, FILM.FILM_ID, filmOrder(order, dir), List.of(), cursor, backward, size);
            }

            /**
             * A page by the original language's name beside two selected columns, one named as the key's leaf
             * column and one named as jOOQ names the key's value, a scalar subquery.
             */
            public static Object[] filmsBesideNamesakes(DSLContext dsl, String cursor, boolean backward, int size) {
                var order = FilmOrders.filmSort$ORIGINAL_LANGUAGE(FILM);
                String valueName = order.s1().$field().getName();
                List<Field<?>> also = List.of(FILM.TITLE.as("name"), FILM.DESCRIPTION.as(valueName));
                return page(dsl, FILM, FILM.FILM_ID, order, also, cursor, backward, size);
            }

            /** The cursor fields of a film order or a sort-value order, as the order's method returns them. */
            public static List<Field<?>> cursorFields(String order) {
                return anyOrder(order).cursorFields();
            }

            /** The fields a page of {@code order} selects beside a selection of nothing else. */
            public static List<Field<?>> pageSelect(String order) {
                var page = anyOrder(order);
                return ConnectionHelper.pageRequest(2, null, null, null, 2, page.sortFields(), page.cursorFields(),
                    List.of()).selectFields();
            }

            private static Ordered.Page anyOrder(String order) {
                return switch (order) {
                    case "NUMBERS" -> CursorSortValueOrders.sortValueSort$NUMBERS(CURSOR_SORT_VALUE);
                    case "AT_TIME" -> CursorSortValueOrders.sortValueSort$AT_TIME(CURSOR_SORT_VALUE);
                    default -> filmOrder(order, null);
                };
            }

            private static Ordered.Page filmOrder(String order, String dir) {
                return switch (order) {
                    case "tableKey" -> FilmOrders.tableKey(FILM);
                    case "TITLE" -> dir == null ? FilmOrders.filmSort$TITLE(FILM)
                        : FilmOrders.filmSort$TITLE(FILM, SortOrder.valueOf(dir));
                    case "LENGTH_DESC" -> dir == null ? FilmOrders.filmSort$LENGTH_DESC(FILM)
                        : FilmOrders.filmSort$LENGTH_DESC(FILM, SortOrder.valueOf(dir));
                    case "ORIGINAL_LANGUAGE" -> dir == null ? FilmOrders.filmSort$ORIGINAL_LANGUAGE(FILM)
                        : FilmOrders.filmSort$ORIGINAL_LANGUAGE(FILM, SortOrder.valueOf(dir));
                    case "TITLE_C" -> FilmOrders.filmSort$TITLE_C(FILM);
                    case "filmsByRate" -> FilmOrders.query$filmsByRate(FILM);
                    default -> throw new IllegalArgumentException(order);
                };
            }

            public static Object[] sortValues(DSLContext dsl, String order, String cursor, boolean backward, int size) {
                var t = CURSOR_SORT_VALUE;
                Ordered.Page sorted = switch (order) {
                    case "NUMBERS" -> CursorSortValueOrders.sortValueSort$NUMBERS(t);
                    case "AT_TIME" -> CursorSortValueOrders.sortValueSort$AT_TIME(t);
                    default -> throw new IllegalArgumentException(order);
                };
                return page(dsl, t, t.ROW_ID, sorted, List.of(), cursor, backward, size);
            }

            public static Object[] events(DSLContext dsl, String schema, int size) {
                var b = no.sikt.graphitron.rewrite.test.jooq.multischema_b.Tables.EVENT;
                return switch (schema) {
                    case "multischema_a" -> page(dsl, EVENT, EVENT.EVENT_ID,
                        ordermethods.orders.multischema_a.EventOrders.tableKey(EVENT), List.of(), null, false, size);
                    case "multischema_b" -> page(dsl, b, b.EVENT_ID,
                        ordermethods.orders.multischema_b.EventOrders.tableKey(b), List.of(), null, false, size);
                    default -> throw new IllegalArgumentException(schema);
                };
            }

            static Object[] page(DSLContext dsl, Table<?> table, Field<Integer> id, Ordered.Page order,
                                 List<Field<?>> also, String cursor, boolean backward, int size) {
                var selection = new ArrayList<Field<?>>();
                selection.add(id);
                selection.addAll(also);
                var page = ConnectionHelper.pageRequest(backward ? null : size, backward ? size : null,
                    backward ? null : cursor, backward ? cursor : null, size, order.sortFields(), order.cursorFields(),
                    selection);
                List<Record> rows = order.page(dsl.select(page.selectFields()).from(table), page.backward(),
                    page.backward() ? page.before() : page.after()).limit(page.limit()).fetch();
                var read = ConnectionHelper.trim(rows, page.pageSize(), page.backward());
                var ids = new ArrayList<Integer>();
                for (var row : read) ids.add(row.get(id));
                var cursorOf = ConnectionHelper.cursorOf(page.extraFields());
                String first = read.isEmpty() ? null : cursorOf.apply(read.get(0));
                String last = read.isEmpty() ? null : cursorOf.apply(read.get(read.size() - 1));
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

    /** More pages than any walk over the fixture's rows reads, so a walk that does not end fails. */
    private static final int MAX_PAGES = 20;

    /** A page of two rows of one order, after a cursor or, backward, before it. */
    @FunctionalInterface
    private interface Pager {
        Page read(String cursor, boolean backward) throws Exception;
    }

    private static Pager film(String order, String dir) {
        return (cursor, backward) -> film(order, dir, cursor, backward);
    }

    /** Every row, two to a page from no cursor to the last, each page after the one before's last row. */
    private static List<Integer> walk(Pager pager) throws Exception {
        var out = new ArrayList<Integer>();
        String cursor = null;
        for (int pages = 0; pages < MAX_PAGES; pages++) {
            var page = pager.read(cursor, false);
            out.addAll(page.ids());
            if (page.ids().size() < 2) return out;
            cursor = page.last();
        }
        throw new AssertionError("a forward walk read " + MAX_PAGES + " pages without ending: " + out);
    }

    private static List<Integer> walk(String order, String dir) throws Exception {
        return walk(film(order, dir));
    }

    /** Every row before {@code fromLast}, two to a page backward, each page before the one after's first row. */
    private static List<Integer> walkBack(Pager pager, String fromLast) throws Exception {
        var out = new ArrayList<Integer>();
        String cursor = fromLast;
        for (int pages = 0; pages < MAX_PAGES; pages++) {
            var page = pager.read(cursor, true);
            out.addAll(0, page.ids());
            if (page.ids().size() < 2) return out;
            cursor = page.first();
        }
        throw new AssertionError("a backward walk read " + MAX_PAGES + " pages without ending: " + out);
    }

    /** The cursor of the last row, read off the last page a forward walk reaches. */
    private static String lastCursor(Pager pager) throws Exception {
        String last = null;
        String cursor = null;
        for (int pages = 0; pages < MAX_PAGES; pages++, cursor = last) {
            var page = pager.read(cursor, false);
            if (page.ids().isEmpty()) return last;
            last = page.last();
        }
        throw new AssertionError("a forward walk read " + MAX_PAGES + " pages without reaching an empty one");
    }

    /** A walk backward from the last row reads every row before it, in the forward walk's order. */
    private static void walksBackAsForward(Pager pager) throws Exception {
        var forward = walk(pager);
        assertThat(walkBack(pager, lastCursor(pager))).isEqualTo(forward.subList(0, forward.size() - 1));
    }

    /**
     * A cursor as the connection helper has always written it, and as the root's page wrote it before
     * the page read its order's carrier: a JSON array of the order's values, a string as a JSON string,
     * a {@code NULL} as {@code null}, a number bare, in URL-safe Base64 without padding.
     */
    private static String writtenTheOldWay(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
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
        assertThat(walk("tableKey", null)).isEqualTo(films(Tables.FILM.FILM_ID.asc()));
    }

    @Test
    void aDefaultOverColumnsInTheirOwnDirectionsIsCompletedInTheLastOnesDirection() throws Exception {
        assertThat(walk("filmsByRate", null)).isEqualTo(
            films(Tables.FILM.RENTAL_RATE.desc(), Tables.FILM.TITLE.asc(), Tables.FILM.FILM_ID.asc()));
    }

    @Test
    void aWalkBackwardFromTheLastRowReadsTheRowsBeforeItInTheSameOrder() throws Exception {
        walksBackAsForward(film("TITLE", null));
        walksBackAsForward(film("filmsByRate", null));
        walksBackAsForward(film("TITLE_C", null));
    }

    /**
     * Film 4 has no original language, so its key is {@code NULL}, last in either direction: a walk
     * forward crosses from the named languages onto it, and a walk back from it crosses off it.
     */
    @Test
    void aKeyThatMayBeNullIsWalkedAcrossItsNullRowsBothWaysWithThemLastInEitherDirection() throws Exception {
        assertThat(walk("ORIGINAL_LANGUAGE", null)).isEqualTo(List.of(5, 2, 3, 1, 4));
        assertThat(walk("ORIGINAL_LANGUAGE", "DESC")).isEqualTo(List.of(1, 3, 2, 5, 4));
        walksBackAsForward(film("ORIGINAL_LANGUAGE", null));
        walksBackAsForward(film("ORIGINAL_LANGUAGE", "DESC"));
        walksBackAsForward(film("ORIGINAL_LANGUAGE", "ASC"));
    }

    @Test
    void aKeyWrittenDescendingIsWalkedBackUnderEitherRequestedDirection() throws Exception {
        walksBackAsForward(film("LENGTH_DESC", "ASC"));
        walksBackAsForward(film("LENGTH_DESC", "DESC"));
    }

    /**
     * The page selects the title under the name of the key's leaf column and the description under the
     * name jOOQ gives the key's value, a scalar subquery; the key's cursor value is still its own, so the
     * walk keeps the key's order both ways.
     */
    @Test
    void aKeyDownAPathKeepsItsCursorValueBesideSelectedColumnsOfItsNames() throws Exception {
        Pager beside = (cursor, backward) -> page(besideNamesakes, cursor, backward, 2);
        assertThat(walk(beside)).isEqualTo(walk("ORIGINAL_LANGUAGE", null)).isEqualTo(List.of(5, 2, 3, 1, 4));
        walksBackAsForward(beside);
    }

    /**
     * A cursor written before the page read its order's carrier, spelled out by hand, reads the page the
     * same cursor always read, and the carrier writes the very same cursor for the row: a column's value,
     * a collated column's, a value down a path, its {@code NULL}, and a {@code char(20)}'s padded text.
     */
    @Test
    void aCursorWrittenTheOldWayPagesToTheSamePlaceAndIsTheOneWrittenNow() throws Exception {
        var academy = writtenTheOldWay("[\"ACADEMY DINOSAUR\",1]");
        assertThat(film("TITLE", null, academy, false).ids()).containsExactly(2, 3);
        assertThat(film("TITLE_C", null, academy, false).ids()).containsExactly(2, 3);
        assertThat(film("TITLE", null, null, false).first()).isEqualTo(academy);
        assertThat(film("TITLE_C", null, null, false).first()).isEqualTo(academy);
        assertThat(film("tableKey", null, writtenTheOldWay("[3]"), false).ids()).containsExactly(4, 5);

        var noLanguage = writtenTheOldWay("[null,4]");
        assertThat(film("ORIGINAL_LANGUAGE", null, noLanguage, true).ids()).containsExactly(3, 1);
        assertThat(film("ORIGINAL_LANGUAGE", null, film("ORIGINAL_LANGUAGE", null, null, false).last(), false).last())
            .isEqualTo(writtenTheOldWay("[\"Japanese            \",1]"));
        assertThat(film("ORIGINAL_LANGUAGE", null, writtenTheOldWay("[\"Japanese            \",1]"), false).ids())
            .containsExactly(4);
        assertThat(film("ORIGINAL_LANGUAGE", null, writtenTheOldWay("[\"Japanese            \",1]"), false).first())
            .isEqualTo(noLanguage);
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
            Pager pager = (cursor, backward) -> page(sortValues, order, cursor, backward, 2);
            var walked = walk(pager);
            walksBackAsForward(pager);
            var column = "NUMBERS".equals(order) ? t.NUMBERS : t.AT_TIME;
            var expected = TestDatabase.dsl().select(t.ROW_ID).from(t).orderBy(column.asc(), t.ROW_ID.asc())
                .fetch(t.ROW_ID);
            assertThat(walked).as(order).isEqualTo(expected);
        }
    }

    @Test
    void twoTablesOfOneNameInTwoSchemasAreEachReadThroughTheirOwnSchemasUnit() throws Exception {
        assertThat(page(events, "multischema_a", 10).ids()).containsExactly(10, 11);
        assertThat(page(events, "multischema_b", 10).ids()).containsExactly(20);
    }

    @SuppressWarnings("unchecked")
    private static List<Field<?>> fields(Method probe, String order) throws Exception {
        try {
            return (List<Field<?>>) probe.invoke(null, order);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof Exception cause ? cause : e;
        }
    }

    /**
     * The order method decides each position's cursor column from the store: a key on the table's own
     * column and the completion are the column itself, so the page selects each under its own name, the
     * select-list alias a computed column rendered by name in {@code ORDER BY} needs; a key down a path is
     * its subquery under the path keys' alias.
     */
    @Test
    void anOwnColumnIsItsOwnCursorFieldAndAPathKeyIsAliased() throws Exception {
        assertThat(fields(cursorFields, "TITLE"))
            .containsExactly(Tables.FILM.TITLE, Tables.FILM.FILM_ID)
            .extracting(Field::getName).containsExactly("title", "film_id");
        assertThat(fields(cursorFields, "TITLE_C")).as("a collated key's cursor field is the column alone")
            .containsExactly(Tables.FILM.TITLE, Tables.FILM.FILM_ID);

        var language = fields(cursorFields, "ORIGINAL_LANGUAGE");
        assertThat(language).hasSize(2);
        assertThat(language.get(0)).isInstanceOf(QOM.FieldAlias.class)
            .extracting(Field::getName).isEqualTo(OrderMethodEmitter.cursorAlias(0));
        assertThat(((QOM.FieldAlias<?>) language.get(0)).$aliased()).isInstanceOf(QOM.ScalarSubquery.class);
        assertThat(language.get(1)).isEqualTo(Tables.FILM.FILM_ID);
        assertThat(language.get(1).getName()).isEqualTo("film_id");
    }

    /**
     * The connection helper's positional alias is the one cursor alias left for text the database writes:
     * at such a position the carrier hands over its sort field bare, and the page selects the database's
     * text under the helper's alias beside it. A position Java writes selects no such text.
     */
    @Test
    void onlyTextTheDatabaseWritesIsSelectedUnderThePositionalAlias() throws Exception {
        var t = Tables.CURSOR_SORT_VALUE;
        assertThat(fields(cursorFields, "NUMBERS")).containsExactly(t.NUMBERS, t.ROW_ID);
        assertThat(fields(pageSelect, "NUMBERS")).extracting(Field::getName)
            .containsExactly(ConnectionHelperClassGenerator.CURSOR_TEXT_PREFIX + "0", "row_id");
        assertThat(fields(pageSelect, "TITLE")).extracting(Field::getName).containsExactly("title", "film_id")
            .noneMatch(name -> name.startsWith(ConnectionHelperClassGenerator.CURSOR_TEXT_PREFIX));
    }

    @Test
    void aCursorOfAnotherOrdersArityIsAClientError() {
        assertThatThrownBy(() -> {
            var rate = film("filmsByRate", null, null, false);
            film("TITLE", null, rate.last(), false);
        }).hasMessageContaining("cursor is not valid");
    }
}
