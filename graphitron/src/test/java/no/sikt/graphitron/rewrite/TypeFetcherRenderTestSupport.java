package no.sikt.graphitron.rewrite;

import graphql.schema.GraphQLSchema;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.plan.FetchersPlanner;
import no.sikt.graphitron.plan.LauncherCommands;
import no.sikt.graphitron.emit.RoutineWriteQuery;
import no.sikt.graphitron.plan.TypeUnitRelation;
import no.sikt.graphitron.rewrite.generators.TypeFetcherGenerator;

import java.util.List;

/**
 * Plans what a fetchers emission dispatches on and runs the emitter over it: the orchestration a
 * run does, for a fixture that holds no {@link no.sikt.graphitron.plan.EmitPlan}.
 *
 * <p>Here rather than as an overload on the emitter. An emitter executes commands; it does not
 * call four producers to obtain them. As an overload this put the orchestration inside the thing
 * being orchestrated and made the emitter's main sources depend on the plan layer for a path
 * production never takes, production passing the plan's rows to the canonical method instead.
 *
 * <p>The routine-write rows and the error channels are empty because a fixture holding no store
 * cannot read them. A {@code @routine}-writing coordinate, or a producer catching into an outcome,
 * reaching here therefore fails its drift guard by name rather than emitting something plausible;
 * such a fixture wants the store-backed plan. The same holds for a connection field: the class its
 * producer builds is the store's answer, which a fixture with no store has none of, so rendering
 * one fails by name.
 *
 * <p>A root type holding a root table read renders no fetchers class: a root read is the store's,
 * which a fixture with no store has none of, so a fixture that reaches a type through a root field
 * renders the types below it, and one about a root's own fetcher wants
 * {@link TestSchemaHelper#storeBackedFetchers}.
 */
public final class TypeFetcherRenderTestSupport {

    private TypeFetcherRenderTestSupport() {}

    /** The {@code *Fetchers} classes a run emits for {@code schema}, planned then rendered. */
    public static List<TypeSpec> generate(GraphitronSchema schema, GraphQLSchema assembled,
                                          String outputPackage) {
        var typeUnits = new TypeUnitRelation(FetchersPlanner.produce(schema, outputPackage));
        return TypeFetcherGenerator.generate(schema, assembled, outputPackage,
            LauncherCommands.produce(schema, null),
            typeUnits.fetchers().stream().filter(row -> !readsARootTable(schema, row.typeName())).toList(),
            no.sikt.graphitron.emit.ErrorFieldQuery.Rows.none(),
            RoutineWriteQuery.Rows.empty(),
            no.sikt.graphitron.emit.RootFrame.Rows.empty(),
            no.sikt.graphitron.emit.ErrorChannelRelation.empty(),
            no.sikt.graphitron.emit.OutboxQuery.Rows.empty(),
            no.sikt.graphitron.emit.RecordAccessorQuery.Rows.empty(), no.sikt.graphitron.emit.ServiceEmission.none(),
            no.sikt.graphitron.emit.ChildLoadQuery.Loads.none(), java.util.Set.of(),
            no.sikt.graphitron.emit.ConnectionKeyShape.none(), no.sikt.graphitron.emit.ConstructEmission.none(),
            no.sikt.graphitron.emit.NestingFetchers.none(), no.sikt.graphitron.emit.HeldReadQuery.Rows.none());
    }

    private static boolean readsARootTable(GraphitronSchema schema, String typeName) {
        return schema.type(typeName) instanceof no.sikt.graphitron.rewrite.model.GraphitronType.RootType
            && schema.fieldsOf(typeName).stream().anyMatch(f ->
                f instanceof no.sikt.graphitron.rewrite.model.QueryField.QueryTableField
                || f instanceof no.sikt.graphitron.rewrite.model.QueryField.QueryTableInterfaceField);
    }

    /**
     * For a fixture that builds only the model and no assembled schema.
     */
    public static List<TypeSpec> generate(GraphitronSchema schema, String outputPackage) {
        return generate(schema, null, outputPackage);
    }
}
