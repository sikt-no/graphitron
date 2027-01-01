package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingFieldSelectionSet;
import graphql.schema.SelectedField;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.OrderByResultClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.PageInfoClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.SelectionOccurrencesClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A projection unit emitted from the store's facts, compiled and run against PostgreSQL: each
 * response key is read the way its field's reader reads it, a column and a node id's key column by
 * the column's identity, so the values a fetcher would hand back are the film row's.
 */
@ExecutionTier
class ProjectionEmitterExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "projections";
    private static final no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film FILM = Tables.FILM;

    private static Map<String, ProjectionQuery.Unit> units;
    private static EmittedCodeHarness harness;
    private static Method project;
    private static Method projectCategory;
    private static final String CHOOSING = "choosing";
    private static EmittedCodeHarness choosingHarness;
    private static Method projectChoosingCategory;
    private static Method projectAddress;
    private static final String LOOKING = "looking";
    private static EmittedCodeHarness lookingHarness;
    private static Method projectLookingAddress;
    private static final String HANDED = "handed";
    private static EmittedCodeHarness handedHarness;
    private static Method projectInventory;
    private static final String GATED = "gated";
    private static EmittedCodeHarness gatedHarness;
    private static Method projectFanAlpha;
    private static final String STEPPED = "stepped";
    private static EmittedCodeHarness steppedHarness;
    private static Method projectSteppedCustomer;
    private static Method projectSteppedFilm;
    private static Method projectSteppedFanAlpha;
    private static final String PIVOTED = "pivoted";
    private static EmittedCodeHarness pivotedHarness;
    private static final String NARROWED = "narrowed";
    private static EmittedCodeHarness narrowedHarness;
    private static Method projectNarrowedStore;
    private static Method projectNarrowedFilm;
    private static final String KEYED = "keyed";
    private static EmittedCodeHarness keyedHarness;
    private static Method projectKeyedFilm;
    private static final String CALLED = "called";
    private static EmittedCodeHarness calledHarness;
    private static Method projectCallingActor;
    private static Method projectCallingFilm;
    private static final String SESSION = "session";
    private static EmittedCodeHarness sessionHarness;
    private static Method projectSessionRental;
    private static final String CARRIED = "carried";
    private static EmittedCodeHarness carriedHarness;
    private static Method projectCarriedCustomer;
    private static final String OVERLAPPING = "overlapping";
    private static final String CONVERTED = "converted";
    private static final no.sikt.graphitron.rewrite.test.jooq.nodeidfixture.tables.Bar BAR =
        no.sikt.graphitron.rewrite.test.jooq.nodeidfixture.Tables.BAR;
    private static EmittedCodeHarness overlappingHarness;
    private static Method projectBar;

    @BeforeAll
    static void emit() throws Exception {
        var scenario = read("scenarios/projection-unit", PACKAGE);
        units = scenario.units();
        harness = compile(PACKAGE, ProjectionEmitter.emitAll(units, PACKAGE), scenario, "Film", "Category",
            "City", "AddressRow");
        project = harness.load(PACKAGE + ".types.Film").getMethod("$project", Map.class, FILM.getClass(),
            DataFetchingEnvironment.class, org.jooq.Condition.class);
        projectCategory = harness.load(PACKAGE + ".types.Category").getMethod("$project", Map.class,
            Tables.CATEGORY.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        projectAddress = harness.load(PACKAGE + ".types.AddressRow").getMethod("$project", Map.class,
            Tables.ADDRESS.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);

        // A choice on an inline list and a lookup on a single child are refused until the store's
        // units replace the generated ones, so their schemas are defect documents', read and emitted
        // beside the scenario's.
        var choosing = read("defects/inline-list-choice", CHOOSING);
        choosingHarness = compile(CHOOSING, ProjectionEmitter.emitAll(choosing.units(), CHOOSING), choosing,
            "Film", "Category");
        projectChoosingCategory = choosingHarness.load(CHOOSING + ".types.Category").getMethod("$project", Map.class,
            Tables.CATEGORY.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        var looking = read("defects/lookup-key-refusals", LOOKING);
        lookingHarness = compile(LOOKING, ProjectionEmitter.emitAll(looking.units(), LOOKING), looking,
            "City", "AddressRow");
        projectLookingAddress = lookingHarness.load(LOOKING + ".types.AddressRow").getMethod("$project", Map.class,
            Tables.ADDRESS.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        // An @externalField handing an object rather than a scalar, in a scenario of its own.
        var handed = read("scenarios/result-external-field", HANDED);
        handedHarness = compile(HANDED, ProjectionEmitter.emitAll(handed.units(), HANDED), handed, "Inventory");
        projectInventory = handedHarness.load(HANDED + ".types.Inventory").getMethod("$project", Map.class,
            Tables.INVENTORY.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        // A participant of a single-table discriminated interface, whose unit takes the row gate.
        var fans = read("scenarios/discriminated-service-lift", GATED);
        gatedHarness = compile(GATED, ProjectionEmitter.emitAll(fans.units(), GATED), fans, "FanAlpha",
            "FanDetail", "FanTarget");
        projectFanAlpha = gatedHarness.load(GATED + ".types.FanAlpha").getMethod("$project", Map.class,
            Tables.FAN_BASE.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        // Paths stepping by a condition method, alone, beside a key's pairs, and on a later step.
        var stepped = read("scenarios/projection-condition-step", STEPPED);
        steppedHarness = compile(STEPPED, ProjectionEmitter.emitAll(stepped.units(), STEPPED), stepped,
            "Customer", "Address", "Film", "Actor", "FanAlpha", "FanTarget");
        projectSteppedCustomer = steppedHarness.load(STEPPED + ".types.Customer").getMethod("$project", Map.class,
            Tables.CUSTOMER.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        projectSteppedFilm = steppedHarness.load(STEPPED + ".types.Film").getMethod("$project", Map.class,
            FILM.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        projectSteppedFanAlpha = steppedHarness.load(STEPPED + ".types.FanAlpha").getMethod("$project", Map.class,
            Tables.FAN_BASE.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        // Pivots over each kind of column a token picks by and a slot reads.
        var pivoted = read("scenarios/pivot-read", PIVOTED);
        pivotedHarness = compile(PIVOTED, ProjectionEmitter.emitAll(pivoted.units(), PIVOTED), pivoted,
            "Film", "FilmActor", "Address", "Language", "Org");
        // Child reads narrowed by a list's first, by a filter its condition method compares, and a
        // single child by an argument @condition.
        var narrowed = read("scenarios/inline-read-narrowing", NARROWED);
        narrowedHarness = compile(NARROWED, ProjectionEmitter.emitAll(narrowed.units(), NARROWED), narrowed,
            "Store", "Customer", "Film", "Language");
        projectNarrowedStore = narrowedHarness.load(NARROWED + ".types.Store").getMethod("$project", Map.class,
            Tables.STORE.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        projectNarrowedFilm = narrowedHarness.load(NARROWED + ".types.Film").getMethod("$project", Map.class,
            FILM.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        // Lists looked up by keys: a scalar, a scalar beside a filter, an input object's fields, a node id.
        var keyed = read("scenarios/inline-list-lookup-key", KEYED);
        keyedHarness = compile(KEYED, ProjectionEmitter.emitAll(keyed.units(), KEYED), keyed, "Film", "Actor",
            "FilmActor");
        projectKeyedFilm = keyedHarness.load(KEYED + ".types.Film").getMethod("$project", Map.class,
            FILM.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        // Lists down paths calling a table-valued routine, one of a type whose rows are its result.
        var called = read("scenarios/inline-routine-step", CALLED);
        calledHarness = compile(CALLED, ProjectionEmitter.emitAll(called.units(), CALLED), called, "ActorFilm",
            "Actor", "Film");
        projectCallingActor = calledHarness.load(CALLED + ".types.Actor").getMethod("$project", Map.class,
            Tables.ACTOR.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        projectCallingFilm = calledHarness.load(CALLED + ".types.Film").getMethod("$project", Map.class,
            FILM.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        // A list under a nesting field whose condition reads the session: the unit takes the statement's dsl.
        var session = read("scenarios/condition-nested-session", SESSION);
        sessionHarness = compile(SESSION, ProjectionEmitter.emitAll(session.units(), SESSION), session, "Rental",
            "Customer");
        projectSessionRental = sessionHarness.load(SESSION + ".types.Rental").getMethod("$project", Map.class,
            Tables.RENTAL.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class, DSLContext.class);
        // A node id down one foreign key onto the node's key, carried back to the row's own column.
        var carried = read("scenarios/projection-node-id-carried", CARRIED);
        carriedHarness = compile(CARRIED, ProjectionEmitter.emitAll(carried.units(), CARRIED), carried, "Customer");
        projectCarriedCustomer = carriedHarness.load(CARRIED + ".types.Customer").getMethod("$project", Map.class,
            Tables.CUSTOMER.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        // A child list narrowed by an [ID!] argument whose column converts: the unit renders and compiles.
        var converted = read("scenarios/column-conversion", CONVERTED);
        compile(CONVERTED, ProjectionEmitter.emitAll(converted.units(), CONVERTED), converted, "Store",
            "Customer");
        // A composite node id beside a field reading one of the key columns it packs.
        var overlapping = read("scenarios/node-id-key-column-beside-field", OVERLAPPING);
        overlappingHarness = compile(OVERLAPPING, ProjectionEmitter.emitAll(overlapping.units(), OVERLAPPING),
            overlapping, "Bar");
        projectBar = overlappingHarness.load(OVERLAPPING + ".types.Bar").getMethod("$project", Map.class,
            BAR.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
    }

    /**
     * A fact document's units, the orders whose methods an inline list calls, the condition units a
     * child read inline filters by, rendered into {@code pkg}, and the nodes whose ids a lookup decodes.
     */
    private record Read(Map<String, ProjectionQuery.Unit> units, List<OrderMethodQuery.Order> orders,
                        List<no.sikt.graphitron.render.ConditionUnitRenderer.Unit> conditions,
                        List<NodeIdEncoderQuery.Node> nodes, List<NodeIdEncoderQuery.Container> containers,
                        List<NodeIdEncoderQuery.ConstructedNode> constructed) {}

    private static Read read(String document, String pkg) {
        return FACTS.read(document, graph -> new Read(ProjectionQuery.read(graph.handle()),
            OrderMethodQuery.read(graph.handle()),
            no.sikt.graphitron.render.ConditionUnitRenderer.render(graph.handle(), pkg),
            NodeIdEncoderQuery.read(graph.handle()), NodeIdEncoderQuery.readContainers(graph.handle()),
            NodeIdEncoderQuery.readConstructed(graph.handle())));
    }

    /**
     * The emitted units of {@code types} compiled into {@code pkg} beside the selection adapters they
     * read, and the order methods an inline list orders by with the carriers they return.
     */
    private static EmittedCodeHarness compile(String pkg, Map<String, ProjectionEmitter.Result> emitted,
                                              Read read, String... types) {
        var orders = read.orders();
        var compiled = new HashMap<String, TypeSpec>();
        for (var unit : read.conditions()) {
            compiled.put(unit.name().canonicalName(), unit.spec());
        }
        for (var spec : no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator.generate(read.nodes(),
                List.of(), read.containers(), read.constructed(), pkg, List.of())) {
            compiled.put(pkg + ".util." + spec.name(), spec);
        }
        String util = pkg + ".util";
        for (var unit : OrderMethodEmitter.units(orders, pkg, util)) {
            compiled.put(unit.name().canonicalName(), unit.spec());
        }
        int arity = orders.stream().mapToInt(OrderMethodEmitter::arity).max().orElse(1);
        compiled.put(util + "." + OrderedEmitter.CLASS_NAME,
            OrderedEmitter.render(arity, ClassName.get(util, ConnectionHelperClassGenerator.CLASS_NAME)));
        for (var spec : ConnectionHelperClassGenerator.generate(pkg, false, OptionalInt.empty())) {
            compiled.put(util + "." + spec.name(), spec);
        }
        for (var spec : PageInfoClassGenerator.generate()) {
            compiled.put(util + "." + spec.name(), spec);
        }
        for (var spec : OrderByResultClassGenerator.generate()) {
            compiled.put(util + "." + spec.name(), spec);
        }
        compiled.put(pkg + ".schema.GraphitronContext", TypeSpec.classBuilder("GraphitronContext")
            .addModifiers(Modifier.PUBLIC)
            .addMethod(MethodSpec.methodBuilder("getDslContext").addModifiers(Modifier.PUBLIC)
                .returns(DSLContext.class).addParameter(DataFetchingEnvironment.class, "env")
                .addStatement("return null").build())
            .build());
        for (var type : types) {
            if (!(emitted.get(type) instanceof ProjectionEmitter.Result.Emitted unit)) {
                throw new IllegalStateException(type + " is not emitted: " + emitted.get(type));
            }
            compiled.put(pkg + ".types." + type, unit.unit());
        }
        for (TypeSpec spec : SelectionOccurrencesClassGenerator.generate(pkg)) {
            compiled.put(pkg + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator.generate()) {
            compiled.put(pkg + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            compiled.put(pkg + ".schema." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator.generate(pkg)) {
            compiled.put(pkg + ".util." + spec.name(), spec);
        }
        compiled.put(pkg + ".schema.OwnedConnections", ownedConnections());
        return EmittedCodeHarness.compileStrictly(compiled);
    }

    /**
     * The connection owner's session member a condition reads, {@code principal}, answering what a test
     * sets on its {@code principal} field, so a test states which customer the session is; with no
     * connection handed to it, it answers none.
     */
    private static TypeSpec ownedConnections() {
        return TypeSpec.classBuilder("OwnedConnections").addModifiers(Modifier.PUBLIC)
            .addField(com.palantir.javapoet.FieldSpec.builder(String.class, "principal", Modifier.PUBLIC,
                Modifier.STATIC).build())
            .addMethod(MethodSpec.methodBuilder(no.sikt.graphitron.command.SessionAccessors.memberMethod("principal"))
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(String.class)
                .addParameter(DSLContext.class, "dsl")
                .addParameter(String.class, "fieldCoordinate")
                .addStatement("return dsl == null ? null : principal").build())
            .build();
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
        if (choosingHarness != null) choosingHarness.close();
        if (lookingHarness != null) lookingHarness.close();
        if (calledHarness != null) calledHarness.close();
        if (handedHarness != null) handedHarness.close();
        if (gatedHarness != null) gatedHarness.close();
        if (steppedHarness != null) steppedHarness.close();
        if (pivotedHarness != null) pivotedHarness.close();
        if (narrowedHarness != null) narrowedHarness.close();
        if (keyedHarness != null) keyedHarness.close();
        if (sessionHarness != null) sessionHarness.close();
        if (carriedHarness != null) carriedHarness.close();
        if (overlappingHarness != null) overlappingHarness.close();
    }

    @Test
    @DisplayName("a node id with no path written, its one foreign key inferred, is read off the row's own column too")
    void anInferredNodeIdCarriedBackToTheRow() throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectCarriedCustomer.invoke(null, grouped(field("addressNodeIdInferred")),
            Tables.CUSTOMER, null, org.jooq.impl.DSL.noCondition());
        assertThat(fields).as("the projected fields").containsExactly(Tables.CUSTOMER.ADDRESS_ID);
    }

    @Test
    @DisplayName("a node id down a foreign key onto its node's key is read off the row's own column, as its reader reads it")
    void aNodeIdCarriedBackToTheRow() throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectCarriedCustomer.invoke(null, grouped(field("addressNodeId")),
            Tables.CUSTOMER, null, org.jooq.impl.DSL.noCondition());
        // The column itself, no subselect named for the field: the reader packs the key off the row by
        // the column's identity, as it does a same-row node id's.
        assertThat(fields).as("the projected fields").containsExactly(Tables.CUSTOMER.ADDRESS_ID);
        var row = TestDatabase.dsl().select(fields).from(Tables.CUSTOMER)
            .where(Tables.CUSTOMER.CUSTOMER_ID.eq(1)).fetchOne();
        var expected = TestDatabase.dsl().select(Tables.ADDRESS.ADDRESS_ID).from(Tables.ADDRESS)
            .join(Tables.CUSTOMER).on(Tables.CUSTOMER.ADDRESS_ID.eq(Tables.ADDRESS.ADDRESS_ID))
            .where(Tables.CUSTOMER.CUSTOMER_ID.eq(1)).fetchOne(Tables.ADDRESS.ADDRESS_ID);
        assertThat(row.get(Tables.CUSTOMER.ADDRESS_ID)).as("addressNodeId's key, the address's own").isEqualTo(expected);
    }

    @Test
    @DisplayName("a participant's unit reads what its type owns for the rows its gate admits, and what its interface owns for every row")
    void aParticipantsOwnReadsAreGatedByTheRow() throws Exception {
        var alpha = Tables.FAN_BASE.FAN_KIND.eq("ALPHA");
        var betaNote = TestDatabase.dsl().select(Tables.FAN_DETAIL.NOTE).from(Tables.FAN_DETAIL)
            .where(Tables.FAN_DETAIL.FAN_BASE_ID.eq(2)).limit(1).fetchOne(Tables.FAN_DETAIL.NOTE);
        assertThat(fanRow(org.jooq.impl.DSL.noCondition(), 2, field("note")).get("__rk_FanAlpha$note"))
            .as("ungated, FanAlpha's note is read for a BETA row too").isEqualTo(betaNote);
        var gated = fanRow(alpha, 2, field("note"), field("details", field("note")));
        assertThat(gated.get("__rk_FanAlpha$note")).as("gated, it is not read for one").isNull();
        assertThat((org.jooq.Result<?>) gated.get("__rk_FanItem$details"))
            .as("the interface's details are one read serving every participant's rows, so the gate leaves them")
            .hasSize(2);
        assertThat(fanRow(alpha, 1, field("note")).get("__rk_FanAlpha$note"))
            .as("and an ALPHA row reads its own note").isNotNull();
    }

    @Test
    @DisplayName("a step a condition method joins alone reads the row the method reaches, as an object and as a scalar")
    void aStepJoinedByAConditionMethod() throws Exception {
        var district = TestDatabase.dsl().select(Tables.ADDRESS.DISTRICT).from(Tables.ADDRESS).join(Tables.CUSTOMER)
            .on(Tables.CUSTOMER.ADDRESS_ID.eq(Tables.ADDRESS.ADDRESS_ID)).where(Tables.CUSTOMER.CUSTOMER_ID.eq(1))
            .fetchOne(Tables.ADDRESS.DISTRICT);
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectSteppedCustomer.invoke(null,
            grouped(field("district"), field("address", field("district"))), Tables.CUSTOMER, null,
            org.jooq.impl.DSL.noCondition());
        var row = TestDatabase.dsl().select(fields).from(Tables.CUSTOMER).where(Tables.CUSTOMER.CUSTOMER_ID.eq(1))
            .fetchOne();
        assertThat(row.get("__rk_district")).as("the scalar").isEqualTo(district);
        var address = (org.jooq.Result<?>) row.get("__rk_address");
        assertThat(address).as("the object, one row").hasSize(1);
        assertThat(address.get(0).get("district", String.class)).isEqualTo(district);
    }

    @Test
    @DisplayName("a method on a later step joins from the step before it, and one first reads the key after it")
    void aConditionMethodOnEitherStep() throws Exception {
        var fa = Tables.FILM_ACTOR;
        var a = Tables.ACTOR;
        // A film with one actor, so both reads have one row to read, whichever comes first.
        int film = TestDatabase.dsl().select(fa.FILM_ID).from(fa).groupBy(fa.FILM_ID)
            .having(org.jooq.impl.DSL.count().eq(1)).orderBy(fa.FILM_ID).limit(1).fetchOne(fa.FILM_ID);
        var name = TestDatabase.dsl().select(a.FIRST_NAME).from(a).join(fa).on(fa.ACTOR_ID.eq(a.ACTOR_ID))
            .where(fa.FILM_ID.eq(film)).fetchOne(a.FIRST_NAME);
        var row = steppedFilm(film, field("soleActorFirstName"), field("castLead", field("firstName")));
        assertThat(row.get("__rk_soleActorFirstName")).as("method, then key").isEqualTo(name);
        var lead = (org.jooq.Result<?>) row.get("__rk_castLead");
        assertThat(lead).as("key, then method").hasSize(1);
        assertThat(lead.get(0).get("first_name", String.class)).isEqualTo(name);
    }

    @Test
    @DisplayName("a list whose step a method filters beside its key reads the rows both admit, in its order")
    void aListFilteredBesideItsKey() throws Exception {
        var fa = Tables.FILM_ACTOR;
        var a = Tables.ACTOR;
        // A film ED CHASE plays in, so the filter has a row to drop.
        int film = TestDatabase.dsl().select(fa.FILM_ID).from(fa).join(a).on(a.ACTOR_ID.eq(fa.ACTOR_ID))
            .where(a.FIRST_NAME.eq("ED")).orderBy(fa.FILM_ID).limit(1).fetchOne(fa.FILM_ID);
        var cast = TestDatabase.dsl().select(a.FIRST_NAME).from(a).join(fa).on(fa.ACTOR_ID.eq(a.ACTOR_ID))
            .where(fa.FILM_ID.eq(film), a.FIRST_NAME.ne("ED")).orderBy(a.ACTOR_ID).fetch(a.FIRST_NAME);
        var row = steppedFilm(film, field("castExceptEd", field("firstName")));
        assertThat(((org.jooq.Result<?>) row.get("__rk_castExceptEd")).map(r -> r.get("first_name", String.class)))
            .isEqualTo(cast).doesNotContain("ED");
    }

    @Test
    @DisplayName("a participant's own condition step runs for its rows alone under the gate, and would raise for another's")
    void aParticipantsConditionStepIsGated() throws Exception {
        var alpha = Tables.FAN_BASE.FAN_KIND.eq("ALPHA");
        var label = TestDatabase.dsl().select(Tables.FAN_TARGET.TARGET_LABEL).from(Tables.FAN_TARGET)
            .join(Tables.FAN_BASE).on(Tables.FAN_BASE.ALPHA_TARGET_ID.eq(Tables.FAN_TARGET.FAN_TARGET_ID))
            .where(Tables.FAN_BASE.FAN_BASE_ID.eq(1)).fetchOne(Tables.FAN_TARGET.TARGET_LABEL);
        var own = (org.jooq.Result<?>) probed(alpha, 1).get("__rk_FanAlpha$probedTarget");
        assertThat(own).as("an ALPHA row reads its target").hasSize(1);
        assertThat(own.get(0).get("target_label", String.class)).isEqualTo(label);
        assertThat((org.jooq.Result<?>) probed(alpha, 2).get("__rk_FanAlpha$probedTarget"))
            .as("gated, a BETA row reads none and the probe never runs").isEmpty();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> probed(org.jooq.impl.DSL.noCondition(), 2))
            .as("ungated, the probe raises for the BETA row, so the gate is what keeps it out")
            .hasStackTraceContaining("fan_kind_probe");
    }

    @Test
    @DisplayName("a pivot is one row beside its parent, each slot the value its token's row holds, null where none does")
    void aPivotReadsItsSlots() throws Exception {
        assertThat(slots(pivoted("Film", FILM, FILM.FILM_ID.eq(1), field("titles", field("nn"), field("nb"))), "titles"))
            .as("a slot is named as its reader reads it")
            .isEqualTo(Map.of("nn", "AKADEMIET DINOSAUR (nynorsk)", "bokmaal", "AKADEMIET DINOSAUR"));
        var untranslated = new HashMap<String, Object>();
        untranslated.put("nn", null);
        untranslated.put("bokmaal", null);
        assertThat(slots(pivoted("Film", FILM, FILM.FILM_ID.eq(2), field("titles", field("nn"), field("nb"))), "titles"))
            .as("a film with no translation still has its row").isEqualTo(untranslated);
    }

    @Test
    @DisplayName("a pivot reads the slots selected, one selected under two names once, and one row where none is")
    void aPivotReadsTheSlotsSelected() throws Exception {
        assertThat(slots(pivoted("Film", FILM, FILM.FILM_ID.eq(1),
            field("titles", field("nb"), aliased("again", "nb"), field("__typename"))), "titles"))
            .isEqualTo(Map.of("bokmaal", "AKADEMIET DINOSAUR"));
        assertThat((org.jooq.Result<?>) pivoted("Film", FILM, FILM.FILM_ID.eq(1), field("titles", field("__typename")))
            .get("__rk_titles")).as("no slot, but the object").hasSize(1);
        assertThat((org.jooq.Result<?>) pivoted("Film", FILM, FILM.FILM_ID.eq(2), field("titles", field("__typename")))
            .get("__rk_titles")).as("nor any row to read, but the object").hasSize(1);
        var twice = pivoted("Film", FILM, FILM.FILM_ID.eq(1), aliased("a", "titles", field("nn")),
            aliased("b", "titles", field("nb")));
        assertThat(slots(twice, "a")).containsOnlyKeys("nn");
        assertThat(slots(twice, "b")).containsOnlyKeys("bokmaal");
    }

    @Test
    @DisplayName("a pivot over a key of two columns reads the rows of both")
    void aPivotOverACompositeKey() throws Exception {
        var note = Tables.FILM_ACTOR_NOTE;
        var expected = TestDatabase.dsl().select(note.NOTE_TXT).from(note)
            .where(note.ACTOR_ID.eq(1), note.FILM_ID.eq(1), note.LANG_CODE.eq("nob")).fetchOne(note.NOTE_TXT);
        var fa = Tables.FILM_ACTOR;
        assertThat(expected).isNotNull();
        assertThat(slots(pivoted("FilmActor", fa, fa.ACTOR_ID.eq(1).and(fa.FILM_ID.eq(1)), field("notes", field("nb"))),
            "notes")).containsEntry("bokmaal", expected);
        assertThat(slots(pivoted("FilmActor", fa, fa.ACTOR_ID.eq(2).and(fa.FILM_ID.eq(1)), field("notes", field("nb"))),
            "notes")).as("the same film's other actor has none").containsEntry("bokmaal", null);
    }

    @Test
    @DisplayName("a token is compared as its column's type: a number, a boolean and a database enum")
    void aTokenIsConvertedToItsColumnsType() throws Exception {
        var c = Tables.CUSTOMER;
        var customers = TestDatabase.dsl().select(c.ADDRESS_ID, c.STORE_ID, c.FIRST_NAME, c.ACTIVEBOOL).from(c)
            .where(c.ADDRESS_ID.le(20)).fetch();
        assertThat(customers.intoSet(c.STORE_ID)).as("customers of both stores").contains(1, 2);
        for (var at : customers.intoGroups(c.ADDRESS_ID).entrySet()) {
            var row = pivoted("Address", Tables.ADDRESS, Tables.ADDRESS.ADDRESS_ID.eq(at.getKey()),
                field("names", field("first"), field("second")), field("active", field("first"), field("second")),
                field("byActive", field("yes"), field("no")));
            for (int store = 1; store <= 2; store++) {
                int in = store;
                String slot = store == 1 ? "first" : "second";
                var own = at.getValue().stream().filter(r -> r.get(c.STORE_ID) == in).toList();
                assertThat(slots(row, "names").get(slot)).as("by a number").isEqualTo(own.stream()
                    .map(r -> r.get(c.FIRST_NAME)).max(String::compareTo).orElse(null));
                assertThat(slots(row, "active").get(slot)).as("a boolean value").isEqualTo(own.stream()
                    .map(r -> r.get(c.ACTIVEBOOL)).reduce(Boolean::logicalOr).orElse(null));
            }
            for (boolean active : new boolean[]{true, false}) {
                assertThat(slots(row, "byActive").get(active ? "yes" : "no")).as("by a boolean").isEqualTo(
                    at.getValue().stream().filter(r -> r.get(c.ACTIVEBOOL) == active).map(r -> r.get(c.FIRST_NAME))
                        .max(String::compareTo).orElse(null));
            }
        }
        var rated = TestDatabase.dsl().select(FILM.LANGUAGE_ID, FILM.RATING, org.jooq.impl.DSL.max(FILM.TITLE)).from(FILM)
            .where(FILM.RATING.in(no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating.PG,
                no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating.NC_17))
            .groupBy(FILM.LANGUAGE_ID, FILM.RATING).fetch();
        assertThat(rated.intoSet(FILM.RATING)).as("a rating spelled as no constant of its class among them").hasSize(2);
        for (var film : rated) {
            assertThat(slots(pivoted("Language", Tables.LANGUAGE, Tables.LANGUAGE.LANGUAGE_ID.eq(film.value1()),
                field("lastTitles", field("pg"), field("adult"))), "lastTitles")).as("by an enum")
                .containsEntry("PG".equals(film.value2().getLiteral()) ? "pg" : "adult", film.value3());
        }
    }

    @Test
    @DisplayName("a split pivot is read by its own query, so the unit renders none for it")
    void aSplitPivotIsNotRendered() throws Exception {
        var row = pivoted("Film", FILM, FILM.FILM_ID.eq(1), field("titles", field("nn")), field("titlesSplit", field("nn")));
        assertThat(java.util.Arrays.stream(row.fields()).filter(f -> f.getType() == org.jooq.Result.class))
            .extracting(Field::getName).containsExactly("__rk_titles");
    }

    @Test
    @DisplayName("a column a converter binds to text is compared as the number the database holds")
    void aPivotOverAConvertedColumn() throws Exception {
        var org = Tables.CONVERTER_ORG;
        var campuses = slots(pivoted("Org", org, org.ORG_NAME.eq("UiT"), field("campuses", field("uit"), field("ntnu"))),
            "campuses");
        assertThat(campuses).containsEntry("uit", "Tromsø").containsEntry("ntnu", null);
    }

    @Test
    @DisplayName("a boolean a converter reads off another type is folded as the type the database holds")
    void aConvertedBooleanIsNoDatabaseBoolean() {
        assertThat(PivotAggregate.of("t", "V", "java.lang.Boolean", "java.lang.Boolean", "O", "a", "s").toString())
            .contains("DSL.boolOr(");
        assertThat(PivotAggregate.of("t", "V", "java.lang.Boolean", "java.lang.String", "O", "a", "s").toString())
            .contains("DSL.max(");
    }

    /** The one row of {@code table} at {@code where} as {@code type}'s unit projects {@code selected}. */
    private static Record pivoted(String type, org.jooq.Table<?> table, org.jooq.Condition where,
                                  SelectedField... selected) throws Exception {
        var unit = pivotedHarness.load(PIVOTED + ".types." + type).getMethod("$project", Map.class, table.getClass(),
            DataFetchingEnvironment.class, org.jooq.Condition.class);
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) unit.invoke(null, grouped(selected), table, null, org.jooq.impl.DSL.noCondition());
        return TestDatabase.dsl().select(fields).from(table).where(where).fetchOne();
    }

    /** The one row of the pivot under {@code resultKey}, by name. */
    private static Map<String, Object> slots(Record row, String resultKey) {
        var pivot = (org.jooq.Result<?>) row.get("__rk_" + resultKey);
        assertThat(pivot).hasSize(1);
        return pivot.get(0).intoMap();
    }

    private static Record probed(org.jooq.Condition rowGate, int id) throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectSteppedFanAlpha.invoke(null,
            grouped(field("probedTarget", field("targetLabel"))), Tables.FAN_BASE, null, rowGate);
        return TestDatabase.dsl().select(fields).from(Tables.FAN_BASE).where(Tables.FAN_BASE.FAN_BASE_ID.eq(id))
            .fetchOne();
    }

    private static Record steppedFilm(int id, SelectedField... selected) throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectSteppedFilm.invoke(null, grouped(selected), FILM, null,
            org.jooq.impl.DSL.noCondition());
        return TestDatabase.dsl().select(fields).from(FILM).where(FILM.FILM_ID.eq(id)).fetchOne();
    }

    /** The fan_base row {@code id} as {@code FanAlpha}'s unit projects {@code selected} under {@code rowGate}. */
    private static Record fanRow(org.jooq.Condition rowGate, int id, SelectedField... selected) throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectFanAlpha.invoke(null, grouped(selected), Tables.FAN_BASE, null, rowGate);
        return TestDatabase.dsl().select(fields).from(Tables.FAN_BASE).where(Tables.FAN_BASE.FAN_BASE_ID.eq(id))
            .fetchOne();
    }

    @Test
    @DisplayName("a non-null single child is the one row its path reaches, projected by its type's own unit")
    void aNonNullSingleChild() throws Exception {
        var city = TestDatabase.dsl().select(Tables.CITY.CITY_).from(Tables.CITY).join(Tables.ADDRESS)
            .on(Tables.ADDRESS.CITY_ID.eq(Tables.CITY.CITY_ID)).where(Tables.ADDRESS.ADDRESS_ID.eq(1))
            .fetchOne(Tables.CITY.CITY_);
        assertThat(addressCity(projectAddress, field("city", field("name")), "__rk_city")).isEqualTo(city);
    }

    @Test
    @DisplayName("a single child looked up by its key is the row among those its path reaches that the key names")
    void aSingleChildLookedUpByItsKey() throws Exception {
        var sameCountry = TestDatabase.dsl().select(Tables.CITY.CITY_ID, Tables.CITY.CITY_).from(Tables.CITY)
            .where(Tables.CITY.COUNTRY_ID.eq(TestDatabase.dsl().select(Tables.CITY.COUNTRY_ID).from(Tables.CITY)
                .join(Tables.ADDRESS).on(Tables.ADDRESS.CITY_ID.eq(Tables.CITY.CITY_ID))
                .where(Tables.ADDRESS.ADDRESS_ID.eq(1))))
            .orderBy(Tables.CITY.CITY_ID.desc()).limit(1).fetchOne();
        assertThat(addressCity(projectLookingAddress, argued("neighbour", Map.of("city_id", sameCountry.value1()),
            field("name")), "__rk_neighbour")).isEqualTo(sameCountry.value2());
    }

    @Test
    @DisplayName("a single child whose key matches no row reads none, which its reader reads as null")
    void aSingleChildMatchingNoRowIsNull() throws Exception {
        assertThat(addressCity(projectLookingAddress, argued("neighbour", Map.of("city_id", -1), field("name")),
            "__rk_neighbour")).isNull();
    }

    @Test
    @DisplayName("a nullable single child is rendered as a non-null one is, null exactly where no row is read")
    void aNullableSingleChildIsRendered() {
        var film = FACTS.read("defects/lookup-key-refusals", graph -> ProjectionQuery.read(graph.handle()).get("Film"));
        var result = ProjectionEmitter.emit(film, PACKAGE);
        assertThat(result).isInstanceOf(ProjectionEmitter.Result.Emitted.class);
        // Capped at two rows, not one: a path that reaches a second row hands its reader both, and the
        // reader fails rather than answering the first.
        assertThat(((ProjectionEmitter.Result.Emitted) result).unit().toString())
            .contains(".limit(2)").doesNotContain(".limit(1)");
    }

    @Test
    @DisplayName("a list read inline with a first reads at most that many rows, in its order, and every row without one")
    void aListsFirstLimitsIt() throws Exception {
        var all = TestDatabase.dsl().select(Tables.CUSTOMER.FIRST_NAME).from(Tables.CUSTOMER)
            .where(Tables.CUSTOMER.STORE_ID.eq(1)).orderBy(Tables.CUSTOMER.CUSTOMER_ID).fetch(Tables.CUSTOMER.FIRST_NAME);
        assertThat(all).hasSizeGreaterThan(2);
        assertThat(customerNames(storeRow(argued("customersFirstN", Map.of("first", 2), field("firstName")))
            .get("__rk_customersFirstN"))).isEqualTo(all.subList(0, 2));
        assertThat(customerNames(storeRow(argued("customersFirstN", Map.of(), field("firstName")))
            .get("__rk_customersFirstN"))).isEqualTo(all);
    }

    @Test
    @DisplayName("a list read inline keeps the rows its condition method keeps, called with the field's own arguments")
    void aListsConditionFiltersIt() throws Exception {
        var c = Tables.CUSTOMER;
        var name = TestDatabase.dsl().select(c.FIRST_NAME).from(c).where(c.STORE_ID.eq(1)).orderBy(c.CUSTOMER_ID)
            .limit(1).fetchOne(c.FIRST_NAME);
        var named = TestDatabase.dsl().select(c.FIRST_NAME).from(c).where(c.STORE_ID.eq(1), c.FIRST_NAME.eq(name))
            .orderBy(c.CUSTOMER_ID).fetch(c.FIRST_NAME);
        assertThat(named).as("the filter keeps some rows, not every one").isNotEmpty()
            .hasSizeLessThan(TestDatabase.dsl().fetchCount(c, c.STORE_ID.eq(1)));
        assertThat(customerNames(storeRow(argued("customersNamed", Map.of("firstName", name), field("firstName")))
            .get("__rk_customersNamed"))).isEqualTo(named);
    }

    @Test
    @DisplayName("a single child read inline is null where its argument condition keeps no row")
    void aSingleChildsConditionFiltersIt() throws Exception {
        var language = TestDatabase.dsl().select(Tables.LANGUAGE.NAME).from(FILM).join(Tables.LANGUAGE)
            .on(Tables.LANGUAGE.LANGUAGE_ID.eq(FILM.LANGUAGE_ID)).where(FILM.FILM_ID.eq(1)).fetchOne(Tables.LANGUAGE.NAME)
            .trim();
        assertThat(languageNames(argued("languageFiltered", Map.of("name", language.substring(0, 2)), field("name"))))
            .containsExactly(language);
        assertThat(languageNames(argued("languageFiltered", Map.of("name", "~"), field("name")))).isEmpty();
    }

    @Test
    @DisplayName("a list looked up by keys answers one slot per key in key order, null where a key matched no row")
    void aKeyedListAnswersOneSlotPerKey() throws Exception {
        var actors = filmActors(1);
        assertThat(keyedIds(argued("actors", Map.of("actor_id", List.of(actors.get(1), -1, actors.get(0))),
            field("id")), "__rk_actors")).containsExactly(actors.get(1), null, actors.get(0));
        assertThat(keyedIds(argued("actors", Map.of("actor_id", List.of()), field("id")), "__rk_actors"))
            .isEmpty();
    }

    @Test
    @DisplayName("a list looked up by keys beside a filter keeps a key's row only where the filter keeps it")
    void aKeyedListIsFilteredToo() throws Exception {
        var actors = filmActors(1);
        var a = Tables.ACTOR;
        var name = TestDatabase.dsl().select(a.FIRST_NAME).from(a).where(a.ACTOR_ID.eq(actors.get(0))).fetchOne(a.FIRST_NAME);
        var second = TestDatabase.dsl().select(a.FIRST_NAME).from(a).where(a.ACTOR_ID.eq(actors.get(1))).fetchOne(a.FIRST_NAME);
        assertThat(second).isNotEqualTo(name);
        assertThat(keyedIds(argued("actorsNamed", Map.of("actor_id", List.of(actors.get(0), actors.get(1)),
            "first_name", name), field("id")), "__rk_actorsNamed")).containsExactly(actors.get(0), null);
    }

    @Test
    @DisplayName("a list looked up by an input object's fields and by node ids reads the rows they key")
    void aKeyedListByInputObjectAndNodeId() throws Exception {
        var actors = filmActors(1);
        @SuppressWarnings("unchecked")
        var cast = (List<Record>) keyedFilm(argued("cast", Map.of("key", List.of(Map.of("filmId", 1, "actorId",
            actors.get(0)), Map.of("filmId", 2, "actorId", actors.get(0)))), field("actorId"))).get("__rk_cast");
        assertThat(cast).hasSize(2);
        assertThat(cast.get(0).get("actor_id", Integer.class)).isEqualTo(actors.get(0));
        assertThat(cast.get(1)).as("film 2's cast is not read under film 1").isNull();
        var id = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(("Actor:" + actors.get(1))
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(keyedIds(argued("actorsById", Map.of("id", List.of(id)), field("id")), "__rk_actorsById"))
            .containsExactly(actors.get(1));
    }

    @Test
    @DisplayName("a unit whose child read's condition reads the session takes the statement's dsl and hands it on")
    void aSessionConditionReadsTheStatementsConnection() throws Exception {
        var c = Tables.CUSTOMER;
        var r = Tables.RENTAL;
        var customer = TestDatabase.dsl().select(c.CUSTOMER_ID, c.FIRST_NAME).from(c).orderBy(c.CUSTOMER_ID).limit(1)
            .fetchOne();
        var principal = sessionHarness.load(SESSION + ".schema.OwnedConnections").getField("principal");
        var shelf = field("shelf", argued("customers", Map.of(), field("firstName")));
        var read = new java.util.ArrayList<List<String>>();
        // A rental of the customer's, rolled back with the case.
        try {
            TestDatabase.dsl().transaction(configuration -> {
                var dsl = org.jooq.impl.DSL.using(configuration);
                int rental = dsl.insertInto(r, r.RENTAL_DATE, r.INVENTORY_ID, r.CUSTOMER_ID, r.STAFF_ID)
                    .values(java.time.LocalDateTime.now(), 1, customer.value1(), 1).returning(r.RENTAL_ID)
                    .fetchOne(r.RENTAL_ID);
                principal.set(null, customer.value2().toLowerCase());
                read.add(rentalCustomers(dsl, rental, shelf));
                principal.set(null, "~");
                read.add(rentalCustomers(dsl, rental, shelf));
                throw new RolledBack();
            });
        } catch (RolledBack expected) {
            // The rental is gone with the transaction.
        }
        assertThat(read).containsExactly(List.of(customer.value2()), List.of());
    }

    /** Thrown to roll a case's transaction back once it has read what it reads. */
    private static final class RolledBack extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    @Test
    @DisplayName("a list of a routine's rows is its result per parent row, called with the field's own argument")
    void aListOfARoutinesRows() throws Exception {
        assertThat(called(1, 0)).hasSizeGreaterThan(called(1, 60).size());
        for (int actor : List.of(1, 2)) {
            for (int length : List.of(0, 60)) {
                assertThat(titles(calling(actor, argued("films", Map.of("minLength", length), field("title"))),
                    "__rk_films")).isEqualTo(called(actor, length));
                assertThat(titles(calling(actor, argued("filmsNested", Map.of("lengths", Map.of("least", length)),
                    field("title"))), "__rk_filmsNested")).isEqualTo(called(actor, length));
            }
        }
        // An argument left out reaches the routine as null, for which this one answers no row.
        assertThat(titles(calling(1, argued("filmsNested", Map.of("lengths", Map.of()), field("title"))),
            "__rk_filmsNested")).isEqualTo(called(1, null));
    }

    @Test
    @DisplayName("two selections of one routine's list under aliases each keep their own argument")
    void aRoutinesListSelectedTwice() throws Exception {
        var row = calling(1, selected("all", "films", Map.of("minLength", 0), field("title")),
            selected("long", "films", Map.of("minLength", 60), field("title")));
        assertThat(titles(row, "__rk_all")).isEqualTo(called(1, 0));
        assertThat(titles(row, "__rk_long")).isEqualTo(called(1, 60));
    }

    @Test
    @DisplayName("a type read off a routine's result reads on to a table from it")
    void aRoutinesRowReadsOnToATable() throws Exception {
        var row = calling(1, argued("films", Map.of("minLength", 0), field("filmId"), field("film", field("title"))));
        assertThat(((org.jooq.Result<?>) row.get("__rk_films")).map(film ->
            ((org.jooq.Result<?>) film.get("__rk_film")).get(0).get("title", String.class))).isEqualTo(called(1, 0));
    }

    @Test
    @DisplayName("a nesting field of a routine's rows is found by its own coordinate, whichever field reaches them")
    void aNestingFieldOfARoutinesRows() {
        var nestings = FACTS.read("scenarios/inline-routine-step-nesting", graph -> {
            return NestingFetchers.of(ProjectionQuery.read(graph.handle()), ConstructEmission.read(graph.handle()));
        });
        assertThat(nestings.fields()).extracting(field -> field.typeName() + "." + field.fieldName())
            .containsExactlyInAnyOrder("Actor.name", "ActorFilm.naming");
    }

    @Test
    @DisplayName("a routine between two tables is called per row of the first, nested in itself as well")
    void aRoutineBetweenTwoTables() throws Exception {
        var nested = argued("castRecentFilms", Map.of("minLength", 0), field("title"));
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectCallingFilm.invoke(null, grouped(argued("castRecentFilms",
            Map.of("minLength", 60), field("title"), nested)), FILM, null, org.jooq.impl.DSL.noCondition());
        var row = TestDatabase.dsl().select(fields).from(FILM).where(FILM.FILM_ID.eq(2)).fetchOne();
        assertThat(titles(row, "__rk_castRecentFilms")).isNotEmpty().isEqualTo(castFilms("ACE GOLDFINGER", 60));
        for (var film : (org.jooq.Result<?>) row.get("__rk_castRecentFilms")) {
            assertThat(titles(film, "__rk_castRecentFilms")).isEqualTo(castFilms(film.get("title", String.class), 0));
        }
    }

    /** The titles {@code films_for_actor} answers, in film order. */
    private static List<String> called(int actor, Integer length) {
        return TestDatabase.dsl().fetch("select title from films_for_actor(?, ?::integer) order by film_id", actor,
            length).map(row -> row.get(0, String.class));
    }

    /** The films the routine answers for each of {@code title}'s cast, by film. */
    private static List<String> castFilms(String title, int length) {
        return TestDatabase.dsl().fetch("select f.title from film o join film_actor a on a.film_id = o.film_id"
            + " cross join lateral films_for_actor(a.actor_id, ?) c join film f on f.film_id = c.film_id"
            + " where o.title = ? order by f.film_id", length, title).map(row -> row.get(0, String.class));
    }

    /** {@code actor}'s row as the calling scenario's Actor unit reads {@code children}. */
    private static Record calling(int actor, SelectedField... children) throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectCallingActor.invoke(null, grouped(children), Tables.ACTOR, null,
            org.jooq.impl.DSL.noCondition());
        return TestDatabase.dsl().select(fields).from(Tables.ACTOR).where(Tables.ACTOR.ACTOR_ID.eq(actor)).fetchOne();
    }

    private static List<String> titles(Record row, String alias) {
        return ((org.jooq.Result<?>) row.get(alias)).map(film -> film.get("title", String.class));
    }

    /** Store 1's row as the narrowed scenario's Store unit reads {@code child}. */
    private static Record storeRow(SelectedField child) throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectNarrowedStore.invoke(null, grouped(child), Tables.STORE, null,
            org.jooq.impl.DSL.noCondition());
        return TestDatabase.dsl().select(fields).from(Tables.STORE).where(Tables.STORE.STORE_ID.eq(1)).fetchOne();
    }

    /** The first names of a multiset of customer rows, in its order. */
    private static List<String> customerNames(Object rows) {
        return ((org.jooq.Result<?>) rows).map(row -> row.get("first_name", String.class));
    }

    /** The language names film 1's {@code child} reads under the narrowed scenario's Film unit. */
    private static List<String> languageNames(SelectedField child) throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectNarrowedFilm.invoke(null, grouped(child), FILM, null,
            org.jooq.impl.DSL.noCondition());
        var row = TestDatabase.dsl().select(fields).from(FILM).where(FILM.FILM_ID.eq(1)).fetchOne();
        return ((org.jooq.Result<?>) row.get("__rk_" + child.getResultKey()))
            .map(language -> language.get("name", String.class).trim());
    }

    /** The actors of {@code filmId}, by actor id. */
    private static List<Integer> filmActors(int filmId) {
        var fa = Tables.FILM_ACTOR;
        var actors = TestDatabase.dsl().select(fa.ACTOR_ID).from(fa).where(fa.FILM_ID.eq(filmId)).orderBy(fa.ACTOR_ID)
            .fetch(fa.ACTOR_ID);
        assertThat(actors).hasSizeGreaterThan(1);
        return actors;
    }

    /** Film 1's row as the keyed scenario's Film unit reads {@code child}. */
    private static Record keyedFilm(SelectedField child) throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectKeyedFilm.invoke(null, grouped(child), FILM, null,
            org.jooq.impl.DSL.noCondition());
        return TestDatabase.dsl().select(fields).from(FILM).where(FILM.FILM_ID.eq(1)).fetchOne();
    }

    /** The actor id in each slot of the keyed list film 1's {@code child} reads under {@code alias}, null for an empty slot. */
    private static List<Integer> keyedIds(SelectedField child, String alias) throws Exception {
        @SuppressWarnings("unchecked")
        var slots = (List<Record>) keyedFilm(child).get(alias);
        return slots.stream().map(slot -> slot == null ? null : slot.get("actor_id", Integer.class)).toList();
    }

    /**
     * The first names of the customers {@code rentalId}'s {@code shelf} reads under the session scenario's
     * Rental unit, on {@code dsl}, which the unit hands its condition.
     */
    private static List<String> rentalCustomers(DSLContext dsl, int rentalId, SelectedField shelf) throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectSessionRental.invoke(null, grouped(shelf), Tables.RENTAL, null,
            org.jooq.impl.DSL.noCondition(), dsl);
        var row = dsl.select(fields).from(Tables.RENTAL).where(Tables.RENTAL.RENTAL_ID.eq(rentalId)).fetchOne();
        return customerNames(row.get("__rk_shelf/customers"));
    }

    /** The name of the city address 1's single child selected under {@code alias} reads, or null. */
    private static String addressCity(Method project, SelectedField child, String alias) throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) project.invoke(null, grouped(child), Tables.ADDRESS, null, org.jooq.impl.DSL.noCondition());
        var row = TestDatabase.dsl().select(fields).from(Tables.ADDRESS).where(Tables.ADDRESS.ADDRESS_ID.eq(1))
            .fetchOne();
        var rows = (org.jooq.Result<?>) row.get(alias);
        return rows.isEmpty() ? null : rows.get(0).get("city", String.class);
    }

    @Test
    @DisplayName("a film's title, node id key and nested facts are read off its row by their readers")
    void columnsNodeIdAndANestingField() throws Exception {
        var row = film(1, grouped(
            field("id"),
            field("title"),
            field("facts", field("length"), field("releaseYear"))));
        var expected = TestDatabase.dsl().selectFrom(FILM).where(FILM.FILM_ID.eq(1)).fetchOne();
        assertThat(row.get(FILM.FILM_ID)).as("id's key column").isEqualTo(1);
        assertThat(row.get(FILM.TITLE)).as("title").isEqualTo(expected.getTitle());
        assertThat(row.get(FILM.LENGTH)).as("facts.length").isEqualTo(expected.getLength());
        assertThat(row.get(FILM.RELEASE_YEAR)).as("facts.releaseYear").isEqualTo(expected.getReleaseYear());
    }

    @Test
    @DisplayName("a column down a path is read by the name its reader composes, within a nesting field's key below it")
    void aColumnDownAPath() throws Exception {
        var row = film(1, grouped(
            field("languageName"),
            aliased("spoken", "languageName"),
            field("facts", field("languageName"))));
        var language = TestDatabase.dsl().select(Tables.LANGUAGE.NAME).from(Tables.LANGUAGE)
            .join(FILM).on(FILM.LANGUAGE_ID.eq(Tables.LANGUAGE.LANGUAGE_ID)).where(FILM.FILM_ID.eq(1))
            .fetchOne(Tables.LANGUAGE.NAME);
        assertThat(row.get("__rk_languageName")).as("languageName").isEqualTo(language);
        assertThat(row.get("__rk_spoken")).as("languageName aliased spoken").isEqualTo(language);
        assertThat(row.get("__rk_facts/languageName")).as("facts.languageName").isEqualTo(language);
    }

    @Test
    @DisplayName("a split's keys are read off the film row by the parent table's fields, as its loader reads them")
    void aSplitsKeys() throws Exception {
        var row = film(1, grouped(field("languageSplit"), field("actors")));
        var expected = TestDatabase.dsl().selectFrom(FILM).where(FILM.FILM_ID.eq(1)).fetchOne();
        assertThat(row.get(FILM.LANGUAGE_ID)).as("languageSplit's key, the language's id the film holds")
            .isEqualTo(expected.getLanguageId());
        assertThat(row.get(FILM.FILM_ID)).as("actors' key, the film's own").isEqualTo(1);
    }

    @Test
    @DisplayName("a discriminated participant names an interface's field for the interface and its own for itself")
    void aliasOwners() {
        var owners = FACTS.read("scenarios/projection-unit", graph -> {
            var read = ProjectionQuery.read(graph.handle());
            var byCoordinate = new java.util.TreeMap<String, String>();
            for (var type : List.of("FilmItem", "ShortItem", "Film")) {
                for (var arm : read.get(type).arms()) byCoordinate.put(arm.coordinate(), String.valueOf(arm.aliasOwner()));
            }
            return byCoordinate;
        });
        assertThat(owners)
            .containsEntry("FilmItem.filmDescription", "Item")
            .containsEntry("ShortItem.filmDescription", "Item")
            .containsEntry("FilmItem.filmReleaseYear", "FilmItem")
            .containsEntry("Film.languageName", "null");
    }

    @Test
    @DisplayName("a participant owns the name of a field it declares itself, never one its interface declares or one beneath a nesting field")
    void participantOwnership() {
        var owned = FACTS.read("scenarios/discriminated-service-lift", graph -> {
            var byCoordinate = new java.util.TreeMap<String, Boolean>();
            for (var arm : ProjectionQuery.read(graph.handle()).get("FanAlpha").arms()) {
                byCoordinate.put(arm.coordinate(), arm.participantOwned());
                for (var nested : arm.nested()) byCoordinate.put(nested.coordinate(), nested.participantOwned());
            }
            return byCoordinate;
        });
        assertThat(owned)
            .containsEntry("FanAlpha.note", true)
            .containsEntry("FanAlpha.target", true)
            .containsEntry("FanAlpha.details", false)
            .containsEntry("FanAlpha.alphaPlacement.target", false);
    }

    @Test
    @DisplayName("a field selected under two response keys projects its column once")
    void aliasedTwice() throws Exception {
        // Film.facts holds an @externalField, so it is never absent and projects no flag beside the title.
        var fields = fields(grouped(field("title"), aliased("again", "title")));
        assertThat(fields).containsExactly(FILM.TITLE);
    }

    @Test
    @DisplayName("a column a composite node id packs and a field beside it reads is projected once when both are selected")
    void aNodeIdKeyColumnReadBesideIt() throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectBar.invoke(null, grouped(field("id"), field("firstKey")), BAR, null,
            org.jooq.impl.DSL.noCondition());
        assertThat(fields).containsExactly(BAR.ID_1, BAR.ID_2);
        @SuppressWarnings("unchecked")
        var fieldOnly = (List<Field<?>>) projectBar.invoke(null, grouped(field("firstKey")), BAR, null,
            org.jooq.impl.DSL.noCondition());
        assertThat(fieldOnly).as("the field's own arm reads the column").containsExactly(BAR.ID_1);
        assertThat(TestDatabase.dsl().select(fields).from(BAR).fetch().fields())
            .as("the statement selects id_1 once, so its reader finds one column by the name")
            .filteredOn(f -> f.getName().equals("id_1")).hasSize(1);
    }

    @Test
    @DisplayName("a selection projecting no column still selects one, the row-present sentinel")
    void nothingSelected() throws Exception {
        // Category, whose unit has no nesting occurrence whose absence it projects whatever is selected.
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectCategory.invoke(null, grouped(field("__typename")), Tables.CATEGORY, null, org.jooq.impl.DSL.noCondition());
        assertThat(fields).hasSize(1);
        assertThat(fields.get(0).getName()).isEqualTo("__row_present__");
    }

    @Test
    @DisplayName("a nullable nesting field is rendered, present wherever its parent is")
    void aNullableNestingFieldIsRendered() {
        assertThat(ProjectionEmitter.emit(units.get("Language"), PACKAGE))
            .isInstanceOf(ProjectionEmitter.Result.Emitted.class);
    }

    @Test
    @DisplayName("a node's nullable nesting field named like a daterange column is rendered, never absent, its bounds' expressions unprovable")
    void aNodesNestingFieldNamedLikeARange() {
        var region = FACTS.read("scenarios/node-nesting-field-named-like-a-range",
            graph -> ProjectionQuery.read(graph.handle()).get("Region"));
        assertThat(ProjectionEmitter.emit(region, PACKAGE)).isInstanceOf(ProjectionEmitter.Result.Emitted.class);
        var validPeriod = region.arms().stream().filter(ProjectionQuery.Arm::nesting).findFirst().orElseThrow();
        assertThat(validPeriod.absence()).as("Region.validPeriod's stated absence").isNull();
    }

    @Test
    @DisplayName("an @externalField is its method called on the unit's row, within a non-null nesting field's key below it too")
    void anExpressionOnTheRowAndBelowANestingField() throws Exception {
        var row = film(1, expressions());
        var expected = TestDatabase.dsl().select(FILM.LANGUAGE_ID.eq(1), org.jooq.impl.DSL.lower(FILM.TITLE)).from(FILM)
            .where(FILM.FILM_ID.eq(1)).fetchOne();
        assertThat(row.get("__rk_isEnglish")).as("isEnglish").isEqualTo(expected.value1());
        assertThat(row.get("__rk_english")).as("isEnglish aliased english").isEqualTo(expected.value1());
        assertThat(row.get("__rk_facts/lowerTitle")).as("facts.lowerTitle").isEqualTo(expected.value2());
    }

    @Test
    @DisplayName("an @externalField's unit selects each expression as the walk's unit does for the same selection")
    void expressionsAsTheWalkSelectsThem() throws Exception {
        var walk = no.sikt.graphitron.generated.facts.projection_unit.types.Film.$project(expressions(), FILM, null,
            org.jooq.impl.DSL.noCondition());
        // The store's unit also projects Film.facts's absence whatever the selection, which the walk's
        // unit does not; that flag aside, the two select the same terms under the same names.
        var store = fields(expressions()).stream()
            .filter(f -> !f.getName().startsWith(ProjectionEmitter.ABSENCE_PREFIX)).toList();
        assertThat(rendered(store)).isEqualTo(rendered(walk));
    }

    @Test
    @DisplayName("an @externalField handing an object puts the value its method computes on the row, as the walk's unit does")
    void anExpressionHandingAnObject() throws Exception {
        var selection = grouped(field("filmRef", field("filmId")), field("filmCardData", field("film")));
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectInventory.invoke(null, selection, Tables.INVENTORY, null, org.jooq.impl.DSL.noCondition());
        var walk = no.sikt.graphitron.generated.facts.result_external_field.types.Inventory.$project(selection,
            Tables.INVENTORY, null, org.jooq.impl.DSL.noCondition());
        assertThat(rendered(fields)).as("what the walk's unit selects").isEqualTo(rendered(walk));
        var row = TestDatabase.dsl().select(fields).from(Tables.INVENTORY).where(Tables.INVENTORY.INVENTORY_ID.eq(1))
            .fetchOne();
        var filmId = TestDatabase.dsl().select(Tables.INVENTORY.FILM_ID).from(Tables.INVENTORY)
            .where(Tables.INVENTORY.INVENTORY_ID.eq(1)).fetchOne(Tables.INVENTORY.FILM_ID);
        assertThat(row.get("__rk_filmRef", no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord.class)
            .getFilmId()).as("filmRef's film").isEqualTo(filmId);
        assertThat(row.get("__rk_filmCardData", no.sikt.graphitron.rewrite.test.services.FilmCardData.class)
            .film().getFilmId()).as("filmCardData's film").isEqualTo(filmId);
    }

    /** Film's expressions, one selected twice under two keys, and one beneath the non-null nesting field facts. */
    private static Map<String, List<SelectedField>> expressions() {
        return grouped(field("isEnglish"), aliased("english", "isEnglish"), field("facts", field("lowerTitle")));
    }

    /** What a list of fields selects, as one statement renders it, so two units' selections compare as SQL. */
    private static String rendered(List<Field<?>> fields) {
        return org.jooq.impl.DSL.using(org.jooq.SQLDialect.POSTGRES).render(org.jooq.impl.DSL.select(fields));
    }

    @Test
    @DisplayName("a list read inline is its films in the order written, completed with the row key, each projected by Film's own unit")
    void anInlineListInItsWrittenOrder() throws Exception {
        assertThat(categoryFilms(projectCategory, field("films", field("title")), "__rk_films"))
            .isEqualTo(inCategory().orderBy(FILM.TITLE, FILM.FILM_ID).fetch(FILM.TITLE));
    }

    @Test
    @DisplayName("a client's choice orders an inline list: its written directions asked ASC, each key turned asked DESC, by primary key where it picks none")
    void anInlineListInTheOrderAClientPicks() throws Exception {
        assertThat(categoryFilms(projectChoosingCategory, argued("filmsChosen", Map.of("order",
                Map.of("field", "LENGTH", "direction", "DESC")), field("title")), "__rk_filmsChosen"))
            .as("LENGTH, DESC").isEqualTo(inCategory().orderBy(FILM.LENGTH.desc(), FILM.FILM_ID.desc()).fetch(FILM.TITLE));
        assertThat(categoryFilms(projectChoosingCategory, argued("filmsChosen", Map.of("order",
                Map.of("field", "TITLE", "direction", "ASC")), field("title")), "__rk_filmsChosen"))
            .as("TITLE, written DESC, asked ASC, then the row key the same way")
            .isEqualTo(inCategory().orderBy(FILM.TITLE.desc(), FILM.FILM_ID.desc()).fetch(FILM.TITLE));
        assertThat(categoryFilms(projectChoosingCategory, argued("filmsChosen", Map.of("order",
                Map.of("field", "TITLE", "direction", "DESC")), field("title")), "__rk_filmsChosen"))
            .as("TITLE, written DESC, asked DESC, turned ascending with the row key")
            .isEqualTo(inCategory().orderBy(FILM.TITLE.asc(), FILM.FILM_ID.asc()).fetch(FILM.TITLE));
        assertThat(categoryFilms(projectChoosingCategory, field("filmsChosen", field("title")), "__rk_filmsChosen"))
            .as("nothing picked").isEqualTo(inCategory().orderBy(FILM.FILM_ID).fetch(FILM.TITLE));
        assertThat(categoryFilms(projectChoosingCategory, argued("filmsChosen", Map.of("order",
                Map.of("field", "NAME_C", "direction", "DESC")), field("title")), "__rk_filmsChosen"))
            .as("NAME_C, collated C, DESC")
            .isEqualTo(inCategory().orderBy(FILM.TITLE.collate("C").desc(), FILM.FILM_ID.desc()).fetch(FILM.TITLE));
    }

    @Test
    @DisplayName("a list read inline in the order of a column down a path, missing values last, then the row key")
    void anInlineListOrderedDownAPath() throws Exception {
        var original = Tables.LANGUAGE.as("original");
        var expected = TestDatabase.dsl().select(FILM.TITLE).from(FILM)
            .join(Tables.FILM_CATEGORY).on(Tables.FILM_CATEGORY.FILM_ID.eq(FILM.FILM_ID))
            .leftJoin(original).on(original.LANGUAGE_ID.eq(FILM.ORIGINAL_LANGUAGE_ID))
            .where(Tables.FILM_CATEGORY.CATEGORY_ID.eq(1))
            .orderBy(original.NAME.asc().nullsLast(), FILM.FILM_ID).fetch(FILM.TITLE);
        assertThat(categoryFilms(projectCategory, field("filmsByOriginalLanguage", field("title")),
            "__rk_filmsByOriginalLanguage")).isEqualTo(expected);
    }

    @Test
    @DisplayName("a list nested in a list of its own type is read in its order at each level, each level's path key over its own rows")
    void aListNestedInAListOfItsOwnType() throws Exception {
        var original = Tables.LANGUAGE.as("original");
        var outer = TestDatabase.dsl().select(FILM.FILM_ID, FILM.TITLE).from(FILM)
            .join(Tables.FILM_CATEGORY).on(Tables.FILM_CATEGORY.FILM_ID.eq(FILM.FILM_ID))
            .leftJoin(original).on(original.LANGUAGE_ID.eq(FILM.ORIGINAL_LANGUAGE_ID))
            .where(Tables.FILM_CATEGORY.CATEGORY_ID.eq(1))
            .orderBy(original.NAME.asc().nullsLast(), FILM.FILM_ID).fetch();
        var expected = new LinkedHashMap<String, List<String>>();
        var mine = Tables.FILM_CATEGORY.as("mine");
        var theirs = Tables.FILM_CATEGORY.as("theirs");
        for (var film : outer) {
            expected.put(film.value2(), TestDatabase.dsl().select(FILM.TITLE).from(mine)
                .join(theirs).on(theirs.CATEGORY_ID.eq(mine.CATEGORY_ID))
                .join(FILM).on(FILM.FILM_ID.eq(theirs.FILM_ID))
                .leftJoin(original).on(original.LANGUAGE_ID.eq(FILM.ORIGINAL_LANGUAGE_ID))
                .where(mine.FILM_ID.eq(film.value1()))
                .orderBy(original.NAME.asc().nullsLast(), FILM.FILM_ID).fetch(FILM.TITLE));
        }

        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) projectCategory.invoke(null, grouped(field("filmsByOriginalLanguage",
            field("title"), field("siblingsByOriginalLanguage", field("title")))), Tables.CATEGORY, null, org.jooq.impl.DSL.noCondition());
        var row = TestDatabase.dsl().select(fields).from(Tables.CATEGORY)
            .where(Tables.CATEGORY.CATEGORY_ID.eq(1)).fetchOne();
        var read = new LinkedHashMap<String, List<String>>();
        for (var film : (org.jooq.Result<?>) row.get("__rk_filmsByOriginalLanguage")) {
            read.put(film.get("title", String.class), ((org.jooq.Result<?>) film.get("__rk_siblingsByOriginalLanguage"))
                .map(sibling -> sibling.get("title", String.class)));
        }
        assertThat(read).containsExactlyEntriesOf(expected);
    }

    /** Category 1's films, joined as the inline lists read them. */
    private static org.jooq.SelectConditionStep<org.jooq.Record1<String>> inCategory() {
        return TestDatabase.dsl().select(FILM.TITLE).from(FILM)
            .join(Tables.FILM_CATEGORY).on(Tables.FILM_CATEGORY.FILM_ID.eq(FILM.FILM_ID))
            .where(Tables.FILM_CATEGORY.CATEGORY_ID.eq(1));
    }

    /** The titles of category 1's films the inline list selected under {@code alias} reads, in its order. */
    private static List<String> categoryFilms(Method project, SelectedField list, String alias) throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) project.invoke(null, grouped(list), Tables.CATEGORY, null, org.jooq.impl.DSL.noCondition());
        var row = TestDatabase.dsl().select(fields).from(Tables.CATEGORY)
            .where(Tables.CATEGORY.CATEGORY_ID.eq(1)).fetchOne();
        return ((org.jooq.Result<?>) row.get(alias)).map(film -> film.get("title", String.class));
    }

    @SuppressWarnings("unchecked")
    private static List<Field<?>> fields(Map<String, List<SelectedField>> grouped) throws Exception {
        return (List<Field<?>>) project.invoke(null, grouped, FILM, null, org.jooq.impl.DSL.noCondition());
    }

    private static Record film(int id, Map<String, List<SelectedField>> grouped) throws Exception {
        return TestDatabase.dsl().select(fields(grouped)).from(FILM).where(FILM.FILM_ID.eq(id)).fetchOne();
    }

    private static Map<String, List<SelectedField>> grouped(SelectedField... fields) {
        var grouped = new LinkedHashMap<String, List<SelectedField>>();
        for (var f : fields) grouped.computeIfAbsent(f.getResultKey(), k -> new java.util.ArrayList<>()).add(f);
        return grouped;
    }

    private static SelectedField field(String name, SelectedField... children) {
        return aliased(name, name, children);
    }

    /** A selected field under {@code resultKey}, with its immediate children, as the selection adapters read one. */
    private static SelectedField aliased(String resultKey, String name, SelectedField... children) {
        return selected(resultKey, name, Map.of(), children);
    }

    /** A selected field with the arguments a client passed. */
    private static SelectedField argued(String name, Map<String, Object> arguments, SelectedField... children) {
        return selected(name, name, arguments, children);
    }

    private static SelectedField selected(String resultKey, String name, Map<String, Object> arguments,
                                          SelectedField... children) {
        var selectionSet = (DataFetchingFieldSelectionSet) Proxy.newProxyInstance(
            ProjectionEmitterExecutionTest.class.getClassLoader(), new Class<?>[] {DataFetchingFieldSelectionSet.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getImmediateFields" -> List.of(children);
                default -> throw new UnsupportedOperationException(method.getName());
            });
        return (SelectedField) Proxy.newProxyInstance(ProjectionEmitterExecutionTest.class.getClassLoader(),
            new Class<?>[] {SelectedField.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getName" -> name;
                case "getResultKey" -> resultKey;
                case "getSelectionSet" -> selectionSet;
                case "getArguments" -> arguments;
                case "toString" -> resultKey + ":" + name;
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }
}
