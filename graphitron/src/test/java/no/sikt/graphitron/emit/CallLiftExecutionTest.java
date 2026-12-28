package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeSpec;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.emit.stub.FillRuntime;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.Record;
import org.jooq.Record1;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A service call's body with its lift composed in, emitted from the store's rows for the
 * {@code scenarios/service-lift} fact document and run against PostgreSQL: at a root the records the
 * service hands back are re-read by their keys through the child load's batch, one or a list in the
 * service's order; under an object every parent's records are re-read in one statement and each parent's rows come back under its key,
 * one row per parent or a list per parent.
 */
@ExecutionTier
class CallLiftExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "calllift";
    private static final FillEmitter.Runtime RUNTIME = new FillEmitter.Runtime(
        key -> CodeBlock.of("$T.contextArgument(env, $S)", FillRuntime.class, key),
        coordinate -> CodeBlock.of("$T.sessionHandle(dsl, $S)", FillRuntime.class, coordinate),
        (member, coordinate) -> CodeBlock.of("$T.sessionMember_$L(dsl, $S)", FillRuntime.class, member, coordinate));
    private static final CallEmitter.FrameKey FILM_KEY = new CallEmitter.FrameKey(
        ParameterizedTypeName.get(ClassName.get(Record1.class), ClassName.get(Integer.class)),
        ClassName.get(Tables.class), "FILM");

    private static EmittedCodeHarness harness;
    private static Map<String, Method> bodies;

    /** The method name a coordinate's lift and body are emitted under. */
    private static String name(String coordinate) {
        return coordinate.replace("Query.", "").replace(".", "");
    }

    @BeforeAll
    static void emit() throws Exception {
        record Read(List<ChildLoadQuery.Load> lifts, List<CallQuery.Row> calls, List<FillQuery.Row> fills,
                    Set<String> roots) {}
        var read = FACTS.read("scenarios/service-lift", graph -> {
            var calls = CallQuery.read(graph.handle());
            return new Read(ChildLoadQuery.lifts(graph.handle(), calls.stream().map(CallQuery.Row::coordinate).toList()),
                calls, FillQuery.read(graph.handle()), FrameQuery.read(graph.handle()).stream()
                    .filter(FrameQuery.Row::root).map(FrameQuery.Row::coordinate).collect(Collectors.toSet()));
        });
        var lifts = read.lifts();
        var calls = read.calls();
        var fills = read.fills();
        var liftHost = ClassName.get(PACKAGE, "Lifts");
        var selection = ClassName.get(PACKAGE, "SelectionOccurrences");
        var names = HandedLoadHarness.names(PACKAGE);
        var liftType = TypeSpec.classBuilder(liftHost).addModifiers(Modifier.PUBLIC);
        var bodyType = TypeSpec.classBuilder("Bodies").addModifiers(Modifier.PUBLIC);
        var units = new HashMap<String, TypeSpec>();
        for (var lift : lifts) {
            var type = lift.page().returnType();
            // A call on a root hands back its records alone; one under an object, a batch's.
            boolean root = read.roots().contains(lift.coordinate());
            units.putIfAbsent(PACKAGE + "." + type, LiftEmitterPipelineTest.projectionStub(type));
            var reread = ChildLoadEmitter.reread(lift, names, name(lift.coordinate()),
                ChildLoadEmitter.Handed.of(root, lift.list()));
            liftType.addMethod(reread.body());
            reread.helpers().forEach(liftType::addMethod);
            var call = calls.stream().filter(c -> c.coordinate().equals(lift.coordinate())).findFirst().orElseThrow();
            var filled = fills.stream().filter(f -> f.coordinate().equals(lift.coordinate())).findFirst().orElseThrow();
            var result = CallEmitter.body(call, filled, Map.of(), RUNTIME, "call" + name(lift.coordinate()),
                root ? Optional.empty() : Optional.of(FILM_KEY),
                Optional.of(new CallEmitter.Lift(liftHost, name(lift.coordinate()), lift.list())));
            assertThat(result).as(lift.coordinate()).isInstanceOf(CallEmitter.Result.Emitted.class);
            var emitted = (CallEmitter.Result.Emitted) result;
            bodyType.addMethod(emitted.body());
            emitted.helpers().forEach(bodyType::addMethod);
        }
        units.put(liftHost.canonicalName(), liftType.build());
        units.put(PACKAGE + ".Bodies", bodyType.build());
        units.put(selection.canonicalName(), LiftEmitterPipelineTest.selectionStub());
        harness = EmittedCodeHarness.compileStrictly(units);
        bodies = harness.methods(PACKAGE + ".Bodies");
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    private static DataFetchingEnvironment env(Map<String, Object> arguments) {
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment().arguments(arguments).build();
    }

    private static Object root(String body, Map<String, Object> arguments) throws Throwable {
        try {
            return bodies.get(body).invoke(null, env(arguments), TestDatabase.dsl());
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static Set<Record1<Integer>> films(int... ids) {
        var out = new LinkedHashSet<Record1<Integer>>();
        for (int id : ids) out.add(DSL.using(SQLDialect.POSTGRES).newRecord(Tables.FILM.FILM_ID).values(id));
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<Record1<Integer>, Object> batch(String body, Set<Record1<Integer>> keys) throws Throwable {
        try {
            return (Map<Record1<Integer>, Object>) bodies.get(body).invoke(null, keys, env(Map.of()), TestDatabase.dsl());
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static Object valueFor(Map<Record1<Integer>, Object> answered, int id) {
        for (var entry : answered.entrySet()) {
            if (entry.getKey().value1() == id) return entry.getValue();
        }
        return "missing";
    }

    @Test
    void aRootListIsLiftedInTheServicesOrder() throws Throwable {
        @SuppressWarnings("unchecked")
        var rows = (List<Record>) root("callfilmsByIds", Map.of("ids", List.of(3, 1, 2)));
        assertThat(rows).extracting(r -> r.get(Tables.FILM.FILM_ID.getName())).containsExactly(3, 1, 2);
    }

    /** Carries a case's answer out of the transaction it rolls back. */
    private static final class RolledBack extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final transient Object answered;

        RolledBack(Object answered) {
            super(null, null, false, false);
            this.answered = answered;
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRecordWhoseRowIsGoneIsNullInItsPlaceInARootList() throws Throwable {
        Object answered = null;
        try {
            TestDatabase.dsl().transaction(configuration -> {
                var plain = DSL.using(configuration);
                int gone = plain.insertInto(Tables.FILM, Tables.FILM.TITLE, Tables.FILM.LANGUAGE_ID).values("gone", 1)
                    .returning(Tables.FILM.FILM_ID).fetchOne(Tables.FILM.FILM_ID);
                // The service reads the three films and hands them back; the row of the middle one is
                // deleted between that read and the lift, on the case's own configuration.
                var deleted = new java.util.concurrent.atomic.AtomicBoolean();
                org.jooq.ExecuteListener deleting = new org.jooq.ExecuteListener() {
                    @Override
                    public void end(org.jooq.ExecuteContext ctx) {
                        if (deleted.compareAndSet(false, true)) {
                            plain.deleteFrom(Tables.FILM).where(Tables.FILM.FILM_ID.eq(gone)).execute();
                        }
                    }
                };
                var tx = DSL.using(configuration.derive(new org.jooq.impl.DefaultExecuteListenerProvider(deleting)));
                try {
                    throw new RolledBack(bodies.get("callfilmsByIds").invoke(null, env(Map.of("ids", List.of(3, gone, 1))), tx));
                } catch (InvocationTargetException e) {
                    throw new RuntimeException(e.getCause());
                }
            });
            throw new AssertionError("the transaction was not rolled back");
        } catch (RuntimeException e) {
            for (Throwable t = e; t != null && answered == null; t = t.getCause()) {
                if (t instanceof RolledBack rolledBack) answered = rolledBack.answered;
            }
            if (answered == null) throw e;
        }
        assertThat((List<Record>) answered).as("null where the gone row was, in the service's order")
            .extracting(r -> r == null ? null : r.get(Tables.FILM.FILM_ID.getName()))
            .containsExactly(3, null, 1);
    }

    @Test
    void aRootRecordIsLiftedToItsRow() throws Throwable {
        var row = (Record) root("callfilmById", Map.of("id", 1));
        assertThat(row.get(Tables.FILM.FILM_ID.getName())).isEqualTo(1);
    }

    @Test
    void oneRecordPerParentIsLiftedInOneBatchAndHandedBackByKey() throws Throwable {
        var answered = batch("callFilmlanguageByService", films(1, 2));
        assertThat(((Record) valueFor(answered, 1)).get(Tables.LANGUAGE.LANGUAGE_ID.getName()))
            .isEqualTo(TestDatabase.dsl().select(Tables.FILM.LANGUAGE_ID).from(Tables.FILM)
                .where(Tables.FILM.FILM_ID.eq(1)).fetchOne(Tables.FILM.LANGUAGE_ID));
        assertThat(valueFor(answered, 2)).isInstanceOf(Record.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aListPerParentIsLiftedAndHandedBackToItsParent() throws Throwable {
        var answered = batch("callFilmcastMembers", films(1, 2));
        var cast = TestDatabase.dsl().select(Tables.FILM_ACTOR.ACTOR_ID).from(Tables.FILM_ACTOR)
            .where(Tables.FILM_ACTOR.FILM_ID.eq(1)).orderBy(Tables.FILM_ACTOR.ACTOR_ID).fetch(Tables.FILM_ACTOR.ACTOR_ID);
        assertThat((List<Record>) valueFor(answered, 1))
            .extracting(r -> r.get(Tables.FILM_ACTOR.ACTOR_ID.getName())).containsExactlyElementsOf(cast);
        assertThat(valueFor(answered, 2)).isInstanceOf(List.class);
    }
}
