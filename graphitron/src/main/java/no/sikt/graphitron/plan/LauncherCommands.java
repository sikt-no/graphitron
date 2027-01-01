package no.sikt.graphitron.plan;

import graphql.schema.FieldCoordinates;
import no.sikt.graphitron.command.CarrierDsl;
import no.sikt.graphitron.command.LaunchSource;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.TenantScopes;

import java.util.List;

/**
 * Produces the launcher relation: the store's answers the fetcher generator reads beside each type's
 * fields, gathered once per run. Every root read is the store's, so the relation carries no rows of
 * its own: the roots the store states whole and its node fetchers, the class each connection builds,
 * and whether a producer's own dsl rides the carrier.
 */
public final class LauncherCommands {

    private LauncherCommands() {}

    /**
     * The launcher relation of a run whose graph {@code store} captured. The class a connection
     * builds is the store's answer ({@link no.sikt.graphitron.emit.ConnectionsQuery#byField}), read
     * here once and carried on the relation for the renderers ({@link LauncherRelation#connections()}).
     * {@code null} for a caller with no store, whose relation carries no answer, so rendering a
     * connection over it fails by name.
     */
    public static LauncherRelation produce(GraphitronSchema schema,
            no.sikt.graphitron.model.read.StoreHandle store) {
        return produce(schema, store,
            store == null ? java.util.Map.of() : no.sikt.graphitron.emit.RootQuery.read(store));
    }

    /**
     * {@link #produce(GraphitronSchema, no.sikt.graphitron.model.read.StoreHandle)} over {@code roots}, the run's one
     * {@link no.sikt.graphitron.emit.RootQuery#read} answer, which the frame reader is handed too.
     */
    public static LauncherRelation produce(GraphitronSchema schema,
            no.sikt.graphitron.model.read.StoreHandle store,
            java.util.Map<String, no.sikt.graphitron.emit.RootQuery.Result> roots) {
        var connections = store == null
            ? no.sikt.graphitron.emit.ConnectionsQuery.FieldConnections.empty()
            : no.sikt.graphitron.emit.ConnectionsQuery.byField(store);
        // The producer's own dsl rides the carrier wherever a page may run on a connection other than
        // the request's, which is wherever the connection key has parts: a build with tenant scopes,
        // and one accepting vouchers, whose connections below a vouched entity page on the key it was
        // read on. A connection's count and facets then read on the connection its page ran on.
        var carrierDsl = schema.tenantScopes() instanceof TenantScopes.Configured
                || store != null && no.sikt.graphitron.emit.ConnectionKeyShape.read(store, null).hasParts()
            ? CarrierDsl.ROUTED
            : CarrierDsl.ENV_ACQUIRED;
        // Each root read the store states whole, whose body and @orderBy helper are rendered from it.
        var emittedRoots = new java.util.LinkedHashMap<FieldCoordinates, no.sikt.graphitron.emit.RootQuery.Emitted>();
        // And each node fetcher the store states, whose root method is rendered from it.
        var nodeFetchers = new java.util.LinkedHashMap<FieldCoordinates, no.sikt.graphitron.emit.RootQuery.NodeFetcher>();
        for (var root : roots.values()) {
            if (root instanceof no.sikt.graphitron.emit.RootQuery.Emitted emitted) {
                emittedRoots.put(FieldCoordinates.coordinates(emitted.parentType(), emitted.fieldName()), emitted);
            } else if (root instanceof no.sikt.graphitron.emit.RootQuery.NodeFetcher node) {
                nodeFetchers.put(FieldCoordinates.coordinates(node.parentType(), node.fieldName()), node);
            }
        }
        return new LauncherRelation(carrierDsl, connections, emittedRoots, nodeFetchers);
    }

    /**
     * The relation of a caller with no store: a schema-free emission context (the unit-tier fetcher
     * assemblies that build model records by hand), under {@code carrierDsl}, carrying no store answer.
     */
    public static LauncherRelation produceWithoutSchema(CarrierDsl carrierDsl) {
        return produceWithoutSchema(carrierDsl,
            no.sikt.graphitron.emit.ConnectionsQuery.FieldConnections.empty());
    }

    /**
     * The relation of a nesting-reached type's class, whose fields the schema walk of {@link #produce}
     * never visits, under the run's {@code carrierDsl}: {@code connections} is the run's own store
     * answer for its connection fields, empty for a schema-free assembly, whose connection fields then
     * fail by name when rendered.
     */
    public static LauncherRelation produceWithoutSchema(CarrierDsl carrierDsl,
            no.sikt.graphitron.emit.ConnectionsQuery.FieldConnections connections) {
        return new LauncherRelation(carrierDsl, connections, java.util.Map.of(), java.util.Map.of());
    }

    /**
     * The fold's selection restriction (see
     * {@link LaunchSource.DiscriminatedTable.SelectionRestriction}): the field names whose term
     * lands under an alias no participant qualifies, so their occurrences must stay shared across
     * the participants' arms. Two families: a result-key-aliased field whose stamped
     * {@link no.sikt.graphitron.rewrite.model.AliasOwner} is not the declaring participant's own
     * type, and every nesting field, whose spliced leaves alias without a participant qualifier.
     * Read off the stamped verdict rather than re-derived from the interface declarations, so the
     * restriction's granularity and the alias's granularity cannot drift apart.
     *
     * <p>{@code fieldsOfType} is how the caller reaches a participant's classified fields: the
     * schema's own field view where a schema exists, and the assembly's own field list where it
     * does not. A lookup answering nothing yields no names, so every occurrence is scoped to its
     * participant.
     *
     * <p>Sorted and deduplicated: the set is emitted as a literal, so its order is part of the
     * generated source and has to be a function of the schema alone.
     */
    public static LaunchSource.DiscriminatedTable.SelectionRestriction selectionRestriction(
            List<no.sikt.graphitron.rewrite.model.ParticipantRef> participants,
            java.util.function.Function<String, List<? extends GraphitronField>> fieldsOfType,
            GeneratedUnits units) {
        var shared = new java.util.TreeSet<String>();
        for (var participant : participants) {
            if (!(participant instanceof no.sikt.graphitron.rewrite.model.ParticipantRef.TableBound tb)) {
                continue;
            }
            for (var field : fieldsOfType.apply(tb.typeName())) {
                boolean participantQualified = field instanceof no.sikt.graphitron.rewrite.model.ResultKeyAliasedField rk
                    && rk.aliasOwner().ownedBy(tb.typeName());
                if (field instanceof no.sikt.graphitron.rewrite.model.ChildField.NestingField
                        || field instanceof no.sikt.graphitron.rewrite.model.ResultKeyAliasedField
                            && !participantQualified) {
                    shared.add(field.name());
                }
            }
        }
        return new LaunchSource.DiscriminatedTable.SelectionRestriction(
            units.selectionOccurrences(), List.copyOf(shared));
    }
}
