package no.sikt.graphitron.plan;

import graphql.schema.FieldCoordinates;
import no.sikt.graphitron.command.CarrierDsl;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The store's answers the fetcher generator reads beside each type's fields, gathered once per run.
 * Every root read is the store's, so the relation carries no launcher rows.
 *
 * <p>{@link #carrierDsl} is the run-grain carrier-routing fact (see {@link CarrierDsl}).
 *
 * <p>{@link #connections} is the store's answer for the run's connection fields, the connection
 * type each returns and the positions it fills: every connection producer names the class it builds
 * and the constructor it calls from this one answer, the one the class itself is rendered from.
 *
 * <p>{@link #roots} is each root read the store states whole, keyed by coordinate: its body where
 * {@link no.sikt.graphitron.emit.RootReadEmitter} renders it, and its {@code @orderBy} helper where it
 * states a choice, are rendered from it.
 *
 * <p>{@link #nodeFetchers} is each node fetcher the store states, keyed by coordinate: its root
 * method is rendered from it.
 */
public record LauncherRelation(CarrierDsl carrierDsl,
        no.sikt.graphitron.emit.ConnectionsQuery.FieldConnections connections,
        Map<FieldCoordinates, no.sikt.graphitron.emit.RootQuery.Emitted> roots,
        Map<FieldCoordinates, no.sikt.graphitron.emit.RootQuery.NodeFetcher> nodeFetchers) {

    /** The relation with nothing the store states. */
    public LauncherRelation(CarrierDsl carrierDsl,
            no.sikt.graphitron.emit.ConnectionsQuery.FieldConnections connections) {
        this(carrierDsl, connections, Map.of(), Map.of());
    }

    public LauncherRelation {
        Objects.requireNonNull(carrierDsl, "carrierDsl");
        Objects.requireNonNull(connections, "connections");
        roots = Map.copyOf(roots);
        nodeFetchers = Map.copyOf(nodeFetchers);
    }

    /** The store's node fetcher at {@code parentTypeName.fieldName}, where it states one. */
    public Optional<no.sikt.graphitron.emit.RootQuery.NodeFetcher> nodeFetcherFor(String parentTypeName,
            String fieldName) {
        return Optional.ofNullable(nodeFetchers.get(FieldCoordinates.coordinates(parentTypeName, fieldName)));
    }

    /** The root read at this coordinate whose body the store's root read emitter renders, if it is one. */
    public Optional<no.sikt.graphitron.emit.RootQuery.Emitted> rootReadFor(String parentTypeName, String fieldName) {
        return Optional.ofNullable(roots.get(FieldCoordinates.coordinates(parentTypeName, fieldName)))
            .filter(no.sikt.graphitron.emit.RootReadEmitter::renders);
    }

    /**
     * The roots RootReadEmitter renders, each read off the store whole and launched through no row: its
     * fetcher calls the body that emitter renders, and the units it reads are the store's.
     */
    public List<no.sikt.graphitron.emit.RootQuery.Emitted> rootReads() {
        return roots.values().stream().filter(no.sikt.graphitron.emit.RootReadEmitter::renders).toList();
    }
}
