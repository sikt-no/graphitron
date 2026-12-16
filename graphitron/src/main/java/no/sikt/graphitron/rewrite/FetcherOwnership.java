package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.emit.ServiceEmission;
import no.sikt.graphitron.rewrite.model.GraphitronField;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Which fields of the classified model get a fetcher, the store emitting the services, the query
 * root routine reads and the mutation root writes. A field {@link ServiceEmission#owns the store owns},
 * {@link ServiceEmission#rendersRoutineRead renders a routine read through} or
 * {@link ServiceEmission#rendersWrite renders an insert, an update or a delete through} gets one, whatever the classified model made of it,
 * an {@link GraphitronField.UnclassifiedField} included: the store judged it, and the classified
 * model's refusal there is dropped. A {@link GraphitronField.StoreOwnedField} the store does not own
 * gets none, since nothing in the schema leads to it; one the store states a fetcher for all the
 * same is a generator bug ({@link ServiceEmission#requireOwnedWhereFetched}). Every other classified
 * field keeps its classified fetcher, and an unclassified one gets none.
 *
 * <p>The fetchers classes, their registrations and the nesting reach all ask
 * {@link #hasFetcher}, so a field is wired by every one of them or by none. A field the classified
 * model refused and the store emits is wired, rather than left to graphql-java's default fetcher,
 * which would answer null with no error.
 */
public final class FetcherOwnership {

    /** No store: nothing owned, every classified field keeps its classified fetcher. */
    public static final FetcherOwnership NONE = new FetcherOwnership(coordinate -> false, coordinate -> {},
        java.util.Map.of());

    private final Predicate<String> owns;
    private final Consumer<String> requireOwnedWhereFetched;
    private final java.util.Map<String, java.util.List<String>> payloadFields;

    private FetcherOwnership(Predicate<String> owns, Consumer<String> requireOwnedWhereFetched,
                             java.util.Map<String, java.util.List<String>> payloadFields) {
        this.owns = Objects.requireNonNull(owns, "owns");
        this.requireOwnedWhereFetched = Objects.requireNonNull(requireOwnedWhereFetched, "requireOwnedWhereFetched");
        this.payloadFields = java.util.Map.copyOf(payloadFields);
    }

    /**
     * What {@code services} owns, with the fields a query root routine read renders through, and which
     * fields its store states a fetcher for.
     */
    public static FetcherOwnership of(ServiceEmission services) {
        return of(services, no.sikt.graphitron.emit.ConstructEmission.none());
    }

    /**
     * What {@code services} owns, with the fields a query root routine read renders through and the
     * fields of the types {@code constructs} builds, and which fields its store states a fetcher for.
     */
    public static FetcherOwnership of(ServiceEmission services, no.sikt.graphitron.emit.ConstructEmission constructs) {
        var payloads = new java.util.TreeMap<String, java.util.List<String>>(services.routinePayloads().payloadFields());
        services.inserts().payloadFields().forEach(payloads::putIfAbsent);
        services.deletes().payloadFields().forEach(payloads::putIfAbsent);
        services.updates().payloadFields().forEach(payloads::putIfAbsent);
        constructs.typeFields().forEach(payloads::putIfAbsent);
        return new FetcherOwnership(c -> services.owns(c) || services.rendersRoutineRead(c)
                || services.rendersWrite(c) || constructs.owns(c) || constructs.objectConstructs().containsKey(c),
            services::requireOwnedWhereFetched, payloads);
    }

    /**
     * The types the store renders whole, each with the fields whose fetchers it renders: the payload
     * types a query root routine read returns, each with its re-reading fields, the payload types only
     * inserts, updates or deletes return, and the types a {@code @construct} builds, each with all its fields:
     * each such type gets a fetchers class and a registrations body registering those fields,
     * whatever the classified model made of it.
     */
    public java.util.Map<String, java.util.List<String>> storeRenderedTypes() {
        return payloadFields;
    }

    /** Whether the store owns {@code field}, its fetcher emitted from the store. */
    public boolean owns(GraphitronField field) {
        return owns.test(field.qualifiedName());
    }

    /** Whether {@code field} gets a fetcher and a registration. */
    public boolean hasFetcher(GraphitronField field) {
        if (owns(field)) {
            return true;
        }
        if (field instanceof GraphitronField.StoreOwnedField) {
            requireOwnedWhereFetched.accept(field.qualifiedName());
            return false;
        }
        return !(field instanceof GraphitronField.UnclassifiedField);
    }
}
