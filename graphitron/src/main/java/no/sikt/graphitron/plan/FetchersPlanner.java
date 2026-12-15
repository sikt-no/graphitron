package no.sikt.graphitron.plan;

import no.sikt.graphitron.command.TypeUnitCommand;
import no.sikt.graphitron.rewrite.FetcherOwnership;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.NestingReach;
import no.sikt.graphitron.rewrite.model.GraphitronType;

import java.util.ArrayList;
import java.util.List;

/**
 * Plans the fetcher-family compilation units a type gets: its {@code <Type>Fetchers} class, the
 * {@code @error} host beside it.
 *
 * <p>Two arms in one planner because they answer one question, which types host fetchers, and
 * split the answer by what the host is rather than by what decides it.
 */
public final class FetchersPlanner {

    private FetchersPlanner() {}

    /**
     * The fetchers kinds' rows: the variant-classified hosts sorted by name, then the reach
     * fold's nested population in walk order, then the {@code @error} hosts on their own arm. A
     * nested-reached name that also classifies as a fetcher-hosting
     * variant gets exactly the variant row (the merged view); one that classifies as any OTHER
     * variant would key-collide in the relation and fail loudly, where the retired loop
     * silently emitted a same-named second class.
     */

    public static List<TypeUnitCommand> produce(GraphitronSchema schema, String outputPackage) {
        return produce(schema, outputPackage, FetcherOwnership.NONE);
    }

    /**
     * {@link #produce(GraphitronSchema, String)}, a nested type's fields asking {@code ownership}
     * whether they have a fetcher: a field the store owns does, whatever the classified model made of it.
     */
    public static List<TypeUnitCommand> produce(GraphitronSchema schema, String outputPackage,
                                                FetcherOwnership ownership) {
        var units = new GeneratedUnits(outputPackage);
        var rows = new ArrayList<TypeUnitCommand>();
        var hosting = new java.util.HashSet<String>();
        schema.types().entrySet().stream()
            .filter(e -> e.getValue() instanceof GraphitronType.TableType
                      || e.getValue() instanceof GraphitronType.NodeType
                      || e.getValue() instanceof GraphitronType.RootType
                      || e.getValue() instanceof GraphitronType.ResultType)
            .map(java.util.Map.Entry::getKey)
            .sorted()
            .forEach(name -> {
                hosting.add(name);
                rows.add(new TypeUnitCommand.FetchersUnit(name, units.fetchers(name)));
            });
        var reach = schema.nestingReach();
        for (var name : reach.reachedTypeNames()) {
            if (hosting.contains(name)) {
                continue;
            }
            if (NestingReach.ownsFetchers(reach.wiringFor(name), ownership)) {
                hosting.add(name);
                rows.add(new TypeUnitCommand.FetchersUnit(name, units.fetchers(name)));
            }
        }
        // A payload a query root routine read returns hosts its re-reading field's fetcher, which the
        // store renders, whatever the classified model made of the type.
        for (var name : ownership.payloadFields().keySet()) {
            if (hosting.add(name)) {
                rows.add(new TypeUnitCommand.FetchersUnit(name, units.fetchers(name)));
            }
        }
        // A type a construct builds that no nesting field reaches, as one only constant constructs on
        // @error types build, hosts its fields' fetchers, which the store renders off the record.
        for (var name : ownership.constructedTypeFields().keySet()) {
            if (hosting.add(name)) {
                rows.add(new TypeUnitCommand.FetchersUnit(name, units.fetchers(name)));
            }
        }
        // The @error population gets its own arm: its rows carry the ErrorMappings and
        // ErrorRouter refs the emitted message() body names when the type declares a
        // client-message override. The
        // population comes from the model's own name-ordered fold, the same one the mappings
        // emitter mints its per-type dispatch tables over, so the two cannot disagree about which
        // names exist.
        schema.errorTypes().keySet().forEach(name -> rows.add(new TypeUnitCommand.ErrorFetchersUnit(
            name, units.fetchers(name), units.errorMappings(), units.errorRouter())));
        return rows;
    }
}
