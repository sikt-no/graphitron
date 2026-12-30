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
        java.util.Map.of(), java.util.Map.of(),
        no.sikt.graphitron.emit.HeldReadQuery.Rows.none());

    private final Predicate<String> owns;
    private final Consumer<String> requireOwnedWhereFetched;
    private final java.util.Map<String, java.util.List<String>> wholeTypes;
    private final java.util.Map<String, java.util.List<String>> storeFields;
    private final no.sikt.graphitron.emit.HeldReadQuery.Rows heldReads;

    private FetcherOwnership(Predicate<String> owns, Consumer<String> requireOwnedWhereFetched,
                             java.util.Map<String, java.util.List<String>> wholeTypes,
                             java.util.Map<String, java.util.List<String>> storeFields,
                             no.sikt.graphitron.emit.HeldReadQuery.Rows heldReads) {
        this.owns = Objects.requireNonNull(owns, "owns");
        this.requireOwnedWhereFetched = Objects.requireNonNull(requireOwnedWhereFetched, "requireOwnedWhereFetched");
        this.wholeTypes = java.util.Map.copyOf(wholeTypes);
        this.storeFields = java.util.Map.copyOf(storeFields);
        this.heldReads = Objects.requireNonNull(heldReads, "heldReads");
    }

    /**
     * What {@code services} owns, with the fields a query root routine read renders through, and which
     * fields its store states a fetcher for.
     */
    public static FetcherOwnership of(ServiceEmission services) {
        return of(services, no.sikt.graphitron.emit.ConstructEmission.none(),
            no.sikt.graphitron.emit.ChildLoadQuery.Loads.none(), no.sikt.graphitron.emit.HeldReadQuery.Rows.none());
    }

    /**
     * What {@code services} owns, with the fields a query root routine read renders through, the
     * fields of the types {@code constructs} builds and the fields the store renders one by one, the
     * children {@code childLoads} loads, the fields {@code heldReads} reads off the object their parent
     * holds and the fields of an object a producer hands its records to
     * that read them without a query, and which fields its store states a fetcher for.
     */
    public static FetcherOwnership of(ServiceEmission services, no.sikt.graphitron.emit.ConstructEmission constructs,
                                      no.sikt.graphitron.emit.ChildLoadQuery.Loads childLoads,
                                      no.sikt.graphitron.emit.HeldReadQuery.Rows heldReads) {
        return of(services, constructs, childLoads, heldReads, no.sikt.graphitron.emit.NestingFetchers.none());
    }

    /**
     * {@link #of(ServiceEmission, no.sikt.graphitron.emit.ConstructEmission, no.sikt.graphitron.emit.ChildLoadQuery.Loads, no.sikt.graphitron.emit.HeldReadQuery.Rows)},
     * with the nesting fields of the units the store emits that are read at several occurrences: each
     * such field's fetcher picks its occurrence by the execution path, so it takes the environment and
     * is registered to the fetcher of its name as a field the store renders one by one is.
     */
    public static FetcherOwnership of(ServiceEmission services, no.sikt.graphitron.emit.ConstructEmission constructs,
                                      no.sikt.graphitron.emit.ChildLoadQuery.Loads childLoads,
                                      no.sikt.graphitron.emit.HeldReadQuery.Rows heldReads,
                                      no.sikt.graphitron.emit.NestingFetchers nestings) {
        return of(services, constructs, childLoads, heldReads, nestings, java.util.Set.of());
    }

    /**
     * {@link #of(ServiceEmission, no.sikt.graphitron.emit.ConstructEmission, no.sikt.graphitron.emit.ChildLoadQuery.Loads, no.sikt.graphitron.emit.HeldReadQuery.Rows, no.sikt.graphitron.emit.NestingFetchers)},
     * with the root fields over participants on tables of their own the store reads whole
     * ({@link no.sikt.graphitron.emit.RootQuery#participantRoots}), each rendered through the root's
     * frame as any root read is.
     */
    public static FetcherOwnership of(ServiceEmission services, no.sikt.graphitron.emit.ConstructEmission constructs,
                                      no.sikt.graphitron.emit.ChildLoadQuery.Loads childLoads,
                                      no.sikt.graphitron.emit.HeldReadQuery.Rows heldReads,
                                      no.sikt.graphitron.emit.NestingFetchers nestings,
                                      java.util.Set<String> participantRoots) {
        var fields = new java.util.TreeMap<String, java.util.TreeSet<String>>();
        nestings.fields().stream().filter(no.sikt.graphitron.emit.NestingFetchers.Field::dispatches).forEach(field ->
            fields.computeIfAbsent(field.typeName(), k -> new java.util.TreeSet<>()).add(field.fieldName()));
        services.handedChildren().fields().forEach((type, names) ->
            fields.computeIfAbsent(type, k -> new java.util.TreeSet<>()).addAll(names));
        heldReads.byType().forEach((type, reads) ->
            fields.computeIfAbsent(type, k -> new java.util.TreeSet<>()).addAll(reads.keySet()));
        childLoads.byOccurrence().values().forEach(load ->
            fields.computeIfAbsent(load.page().parentType(), k -> new java.util.TreeSet<>()).add(load.page().fieldName()));
        var storeFields = new java.util.TreeMap<String, java.util.List<String>>();
        fields.forEach((type, names) -> storeFields.put(type, java.util.List.copyOf(names)));
        var coordinates = new java.util.HashSet<String>();
        storeFields.forEach((type, names) -> names.forEach(name -> coordinates.add(type + "." + name)));
        return new FetcherOwnership(c -> services.owns(c) || services.rendersRoutineRead(c)
                || services.rendersWrite(c) || constructs.owns(c) || constructs.objectConstructs().containsKey(c)
                || coordinates.contains(c) || participantRoots.contains(c),
            services::requireOwnedWhereFetched, constructs.typeFields(), storeFields, heldReads);
    }

    /**
     * The types the store renders whole, each with the fields whose fetchers it renders: the types a
     * {@code @construct} builds, each with all its fields. Each such type gets a fetchers class and a
     * registrations body registering those fields, whatever the classified model made of it.
     */
    public java.util.Map<String, java.util.List<String>> storeRenderedTypes() {
        return wholeTypes;
    }

    /**
     * The fields the store renders one by one, by the type declaring them, in name order: the children
     * it loads, the fields of an object a producer hands its records to that read them without a
     * query, the fields read off the object their parent holds, and the nesting fields of the units it emits read at several occurrences. Each is rendered beside its type's other fields, in its type's fetchers class, and
     * registered to the fetcher of its name there, whatever the classified model made of it; a type
     * the classified model renders no class for gets one carrying these fields alone.
     */
    public java.util.Map<String, java.util.List<String>> storeFields() {
        return storeFields;
    }

    /** Whether the store renders {@code typeName.fieldName}'s fetcher one field at a time ({@link #storeFields}). */
    public boolean rendersField(String typeName, String fieldName) {
        return storeFields.getOrDefault(typeName, java.util.List.of()).contains(fieldName);
    }

    /**
     * Whether the fetcher the store renders for {@code typeName.fieldName} takes its parent's value alone,
     * a field read off what it holds alike wherever it is reached, and is registered as a light fetcher rather than one handed
     * the environment.
     */
    public boolean rendersLight(String typeName, String fieldName) {
        return heldReads.readsAlike(typeName, fieldName);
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
