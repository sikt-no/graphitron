package no.sikt.graphitron.emit;

import com.palantir.javapoet.TypeSpec;
import graphql.Scalars;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.ResultPath;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLObjectType;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.SelectionOccurrencesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.jooq.Record;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The fetchers {@link NestingFetchers} renders for a nesting type reached from two units and twice
 * within one, read from the {@code scenarios/nesting-field-occurrences} fact document and compiled
 * beside the units whose absence flags they read. {@code Premises.site} is one field read at
 * {@code Customer.home.site}, {@code Customer.work.site} and {@code Store.home.site}: its fetcher is
 * called with the execution path of each, on a row stating each occurrence's absence apart, and answers
 * null exactly where the occurrence the path selects is absent. {@code Premises.loose} states no absence
 * at any occurrence and answers the row at each.
 */
@UnitTier
class NestingFetchersTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "nestingfetchers";

    private static NestingFetchers nestings;
    private static EmittedCodeHarness harness;
    private static Method site;
    private static Method loose;
    /** Each occurrence's absence alias, by its coordinate, read off the class of the unit projecting it. */
    private static final Map<String, String> ABSENT = new LinkedHashMap<>();

    @BeforeAll
    static void emit() throws Exception {
        var units = FACTS.read("scenarios/nesting-field-occurrences", graph -> ProjectionQuery.read(graph.handle()));
        var emitted = ProjectionEmitter.emitAll(units, PACKAGE);
        nestings = NestingFetchers.of(units, type -> true, ConstructEmission.none());
        var compiled = new HashMap<String, TypeSpec>();
        for (String type : new String[] {"Customer", "Store"}) {
            if (!(emitted.get(type) instanceof ProjectionEmitter.Result.Emitted unit)) {
                throw new IllegalStateException(type + " is not emitted: " + emitted.get(type));
            }
            compiled.put(PACKAGE + ".types." + type, unit.unit());
        }
        var premises = TypeSpec.classBuilder("PremisesFetchers").addModifiers(Modifier.PUBLIC)
            .addMethods(NestingFetchers.render(PACKAGE, nestings.field("Premises.site").orElseThrow()))
            .addMethods(NestingFetchers.render(PACKAGE, nestings.field("Premises.loose").orElseThrow()))
            .addMethod(OccurrenceDispatch.helper())
            .build();
        compiled.put(PACKAGE + ".fetchers.PremisesFetchers", premises);
        for (TypeSpec spec : SelectionOccurrencesClassGenerator.generate(PACKAGE)) {
            compiled.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            compiled.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        for (TypeSpec spec : TableAliasesClassGenerator.generate(PACKAGE)) {
            compiled.put(PACKAGE + ".util." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compileStrictly(compiled);
        var fetchers = harness.load(PACKAGE + ".fetchers.PremisesFetchers");
        site = fetchers.getMethod("site", DataFetchingEnvironment.class);
        loose = fetchers.getMethod("loose", DataFetchingEnvironment.class);
        var customer = harness.load(PACKAGE + ".types.Customer");
        var store = harness.load(PACKAGE + ".types.Store");
        ABSENT.put("Customer.home.site", (String) customer.getField("ABSENT$home$site").get(null));
        ABSENT.put("Customer.work.site", (String) customer.getField("ABSENT$work$site").get(null));
        ABSENT.put("Store.home.site", (String) store.getField("ABSENT$home$site").get(null));
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @Test
    @DisplayName("a field of a nesting type is one fetcher, dispatching where it is read at several occurrences")
    void oneFetcherPerField() {
        assertThat(nestings.fields()).extracting(f -> f.typeName() + "." + f.fieldName() + " " + f.occurrences().size())
            .containsExactly("Customer.home 1", "Customer.work 1", "Premises.loose 3", "Premises.site 3", "Staff.site 1", "Store.home 1");
        assertThat(nestings.field("Premises.site").orElseThrow().occurrences())
            .extracting(NestingFetchers.Occurrence::coordinate, NestingFetchers.Occurrence::absent)
            .containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple("Customer.home.site", true),
                org.assertj.core.groups.Tuple.tuple("Customer.work.site", true),
                org.assertj.core.groups.Tuple.tuple("Store.home.site", true));
        assertThat(nestings.field("Premises.loose").orElseThrow().occurrences())
            .extracting(NestingFetchers.Occurrence::absent).containsOnly(false);
    }

    @Test
    @DisplayName("each occurrence reads its own absence: twice within one unit, on one row")
    void twiceWithinOneUnit() {
        var homeAbsent = row(Map.of("Customer.home.site", true, "Customer.work.site", false));
        assertThat(fetch(site, customer("home"), homeAbsent)).isNull();
        assertThat(fetch(site, customer("work"), homeAbsent)).isSameAs(homeAbsent);
        var workAbsent = row(Map.of("Customer.home.site", false, "Customer.work.site", true));
        assertThat(fetch(site, customer("home"), workAbsent)).isSameAs(workAbsent);
        assertThat(fetch(site, customer("work"), workAbsent)).isNull();
    }

    @Test
    @DisplayName("each occurrence reads its own absence: from a second unit")
    void fromASecondUnit() {
        var absent = row(Map.of("Store.home.site", true));
        assertThat(fetch(site, store(), absent)).isNull();
        var present = row(Map.of("Store.home.site", false));
        assertThat(fetch(site, store(), present)).isSameAs(present);
    }

    @Test
    @DisplayName("an occurrence with no stated absence answers the row, at every occurrence")
    void noStatedAbsence() {
        var row = row(Map.of("Customer.home.site", true, "Customer.work.site", true));
        assertThat(fetch(loose, customer("home"), row)).isSameAs(row);
        assertThat(fetch(loose, customer("work"), row)).isSameAs(row);
        var storeRow = row(Map.of("Store.home.site", true));
        assertThat(fetch(loose, store(), storeRow)).isSameAs(storeRow);
    }

    /** A row stating each named occurrence's absence under the alias its unit projects it by. */
    private static Record row(Map<String, Boolean> absent) {
        var fields = absent.keySet().stream().map(c -> DSL.field(DSL.name(ABSENT.get(c)), Boolean.class)).toList();
        var record = DSL.using(SQLDialect.POSTGRES).newRecord(fields.toArray(org.jooq.Field[]::new));
        for (var field : fields) {
            var coordinate = ABSENT.entrySet().stream().filter(e -> e.getValue().equals(field.getName()))
                .findFirst().orElseThrow().getKey();
            record.set(field, absent.get(coordinate));
        }
        return record;
    }

    /** The path {@code Query.customers[].<nesting>.<field>}, the field read last. */
    private static String[][] customer(String nesting) {
        return new String[][] {{"Query", "customers"}, null, {"Customer", nesting}, {"Premises", null}};
    }

    /** The path {@code Query.stores[].home.<field>}. */
    private static String[][] store() {
        return new String[][] {{"Query", "stores"}, null, {"Store", "home"}, {"Premises", null}};
    }

    /**
     * Calls {@code fetcher} on {@code source} with the execution path {@code steps}, each a type and the
     * field selected on it, a null step a list position, the last step's field the fetcher's own.
     */
    private static Object fetch(Method fetcher, String[][] steps, Object source) {
        var info = ExecutionStepInfo.newExecutionStepInfo().type(type("Query")).path(ResultPath.rootPath()).build();
        var path = ResultPath.rootPath();
        String lastOn = null;
        for (var step : steps) {
            if (step == null) {
                path = path.segment(0);
                info = ExecutionStepInfo.newExecutionStepInfo().type(Scalars.GraphQLString).parentInfo(info)
                    .fieldContainer(type(lastOn)).path(path).fieldDefinition(info.getFieldDefinition()).build();
                continue;
            }
            String field = step[1] == null ? fetcher.getName() : step[1];
            lastOn = step[0];
            path = path.segment(field);
            info = ExecutionStepInfo.newExecutionStepInfo().type(Scalars.GraphQLString).parentInfo(info)
                .fieldContainer(type(step[0])).path(path)
                .fieldDefinition(GraphQLFieldDefinition.newFieldDefinition().name(field).type(Scalars.GraphQLString)
                    .build())
                .build();
        }
        var env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment().executionStepInfo(info).source(source)
            .build();
        try {
            return fetcher.invoke(null, env);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new RuntimeException(e.getCause());
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    private static GraphQLObjectType type(String name) {
        return GraphQLObjectType.newObject().name(name)
            .field(GraphQLFieldDefinition.newFieldDefinition().name("id").type(Scalars.GraphQLString)).build();
    }
}
