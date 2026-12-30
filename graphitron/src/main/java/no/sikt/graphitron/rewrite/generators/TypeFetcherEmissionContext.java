package no.sikt.graphitron.rewrite.generators;

import com.palantir.javapoet.CodeBlock;

import java.util.EnumSet;

/**
 * Per-class emission scratchpad for {@link TypeFetcherGenerator}. One instance lives for the
 * duration of a single {@code generateTypeSpec} call and accumulates the set of helpers any
 * emitted method body has requested. Class assembly drains the set at the end of
 * {@code generateTypeSpec} and emits the corresponding helper methods.
 *
 * <p>The carrier replaces a previous post-scan over emitted method bodies that string-grepped for
 * {@code graphitronContext(env)}. The bug class that motivated the carrier ; an emitter writes a
 * {@code graphitronContext(env)} call but the gating predicate doesn't enumerate that field
 * variant ; becomes structurally impossible: the call only exists as the return value of
 * {@link #graphitronContextCall()}, which records the dependency on the way out.
 */
final class TypeFetcherEmissionContext {

    /** Helpers a {@code *Fetchers} class may emit at assembly time. */
    enum HelperKind {
        /** {@code private static GraphitronContext graphitronContext(DataFetchingEnvironment env)}. */
        GRAPHITRON_CONTEXT,
        /** {@code static Field<?> outboxJsonValue(Object value)}, see {@code OutboxEmitter.jsonValueHelper()}. */
        OUTBOX_JSON_VALUE,
        /**
         * {@code private static String occurrence$(DataFetchingEnvironment env, Set<String> coordinates)},
         * see {@link no.sikt.graphitron.emit.OccurrenceDispatch#helper()}.
         */
        OCCURRENCE,
        /**
         * {@code private static List<Record> handed$(Object source)}, see
         * {@link no.sikt.graphitron.emit.HandedChildEmitter#handedHelper}.
         */
        HANDED
    }

    private final EnumSet<HelperKind> requested = EnumSet.noneOf(HelperKind.class);
    private final String parentTypeName;
    private final no.sikt.graphitron.rewrite.GraphitronSchema graphitronSchema;

    private final no.sikt.graphitron.render.ArgPathHelperRegistry argPathHelpers =
        new no.sikt.graphitron.render.ArgPathHelperRegistry();

    // This class's node-id decode-helper collector, installed by TypeFetcherGenerator from the same
    // collectInto bracket the filter sites register through. Held here rather than threaded so a
    // @nodeId argument's slot and a filter decoding the same node type land on one helper body; null
    // in contexts that never opened the bracket, which the slot emitter turns into a throw rather
    // than a call to a helper nothing drains.
    private no.sikt.graphitron.render.CompositeDecodeHelperRegistry nodeIdDecodeHelpers;

    // The store's error channels, for the catch arms naming their outcome type's dispatch table.
    private no.sikt.graphitron.emit.ErrorChannelRelation errorChannels =
        no.sikt.graphitron.emit.ErrorChannelRelation.empty();

    // The store's @outbox rows, for the DML sites that write a message beside their write. Empty by
    // default so out-of-band and unit contexts behave as they did.
    private no.sikt.graphitron.emit.OutboxQuery.Rows outboxes =
        no.sikt.graphitron.emit.OutboxQuery.Rows.empty();

    // The store's answer for the run's connection fields, the class each connection producer on this
    // class builds and what its constructor takes. Empty by default, so a context with no store
    // renders no connection: one rendered over it fails by name rather than guessing a class.
    private no.sikt.graphitron.emit.ConnectionsQuery.FieldConnections connections =
        no.sikt.graphitron.emit.ConnectionsQuery.FieldConnections.empty();

    // The build's connection key, for TenantDslEmitter.readsHandedDownKey alone, and gone with it.
    // No parts by default, so a context with no store keeps the request's own connection.
    private no.sikt.graphitron.emit.ConnectionKeyShape connectionKeyShape =
        no.sikt.graphitron.emit.ConnectionKeyShape.none();

    // The store's record accessors, for the VALIDATION pre-step's per-column check on a jOOQ record.
    // Empty by default, so a context with no store checks no record column.
    private no.sikt.graphitron.emit.RecordAccessorQuery.Rows recordAccessors =
        no.sikt.graphitron.emit.RecordAccessorQuery.Rows.empty();

    TypeFetcherEmissionContext(String parentTypeName,
            no.sikt.graphitron.rewrite.GraphitronSchema graphitronSchema) {
        this.parentTypeName = parentTypeName;
        this.graphitronSchema = graphitronSchema;
    }

    /**
     * Convenience no-arg overload for callers that emit out-of-band (helpers, inline
     * subqueries, etc.) and are not tied to one parent type. The parent-type name accessor
     * returns {@code null} for such contexts.
     */
    TypeFetcherEmissionContext() {
        this(null, null);
    }

    /**
     * Returns the literal {@code graphitronContext(env)} call expression and records that the
     * class needs the {@code graphitronContext} helper. Format-string callers should
     * interpolate the returned {@link CodeBlock} via {@code $L}.
     */
    CodeBlock graphitronContextCall() {
        requested.add(HelperKind.GRAPHITRON_CONTEXT);
        return CodeBlock.of("graphitronContext(env)");
    }

    boolean isRequested(HelperKind kind) {
        return requested.contains(kind);
    }

    /** The SDL parent type name (the type whose fields are being emitted as fetchers). */
    String parentTypeName() {
        return parentTypeName;
    }

    /**
     * This class's nested-argument descent registry: a {@code @routine} binding authored as a
     * dot-path registers its walk here and the helper drains onto the {@code <Type>Fetchers}
     * class at assembly. Carried on the emission context rather than threaded as a parameter
     * because the routine call sites are spread across the fetcher, launcher and companion
     * emitters, all of which already hold the context.
     */
    no.sikt.graphitron.render.ArgPathHelperRegistry argPathHelpers() {
        return argPathHelpers;
    }

    /** Installs the store's {@code @outbox} rows for this class's emission. */
    void setOutboxes(no.sikt.graphitron.emit.OutboxQuery.Rows outboxes) {
        this.outboxes = outboxes;
    }

    /**
     * What the store states this class's field {@code fieldName} writes around its write: its
     * {@code @outbox} row and its begin message, each empty where it has none, read together so no
     * caller takes the one without the other. Either present obliges the caller to register the
     * companion methods it renders ({@link #addCompanionMethod}) and place the calls.
     */
    no.sikt.graphitron.emit.OutboxQuery.FieldOutbox outboxFor(String fieldName) {
        return outboxes.at(parentTypeName, fieldName);
    }

    /**
     * Records that this class's companion methods name the {@code outboxJsonValue} helper, which
     * class assembly then emits once.
     */
    void requestOutboxJsonValue() {
        requested.add(HelperKind.OUTBOX_JSON_VALUE);
    }

    /**
     * Records that a fetcher of this class dispatches on the occurrence its execution path names, which
     * class assembly then emits the helper for once.
     */
    void requestOccurrence() {
        requested.add(HelperKind.OCCURRENCE);
    }

    /**
     * Records that a fetcher of this class reads the records its parent was handed, which class
     * assembly then emits the helper for once.
     */
    void requestHanded() {
        requested.add(HelperKind.HANDED);
    }

    /** Installs the store's record accessors for this class's emission. */
    private no.sikt.graphitron.emit.ServiceEmission services = no.sikt.graphitron.emit.ServiceEmission.none();


    /** The {@code @service} fetchers the store emits, which take the place of the classified model's. */
    void setServices(no.sikt.graphitron.emit.ServiceEmission services) {
        this.services = services;
    }

    no.sikt.graphitron.emit.ServiceEmission services() {
        return services;
    }

    /** The fields read off the object their parent holds, which the store renders; none until set. */
    private no.sikt.graphitron.emit.HeldReadQuery.Rows heldReads = no.sikt.graphitron.emit.HeldReadQuery.Rows.none();

    void setHeldReads(no.sikt.graphitron.emit.HeldReadQuery.Rows heldReads) {
        this.heldReads = heldReads;
    }

    no.sikt.graphitron.emit.HeldReadQuery.Rows heldReads() {
        return heldReads;
    }

    // The child connections, lists and records the store loads, read off the store by the run's
    // generate site. None by default, so a context with no store renders no child load.
    private no.sikt.graphitron.emit.ChildLoadQuery.Loads childLoads =
        no.sikt.graphitron.emit.ChildLoadQuery.Loads.none();

    // The projection units of the types whose projection reads the session, as the store states them,
    // read off the store by the run's generate site. None by default, so a context with no store hands
    // no unit the statement's connection.
    private java.util.Set<no.sikt.graphitron.command.UnitRef> sessionUnits = java.util.Set.of();

    /** Installs the projection units the store states read the session, for this class's emission. */
    void setSessionUnits(java.util.Set<no.sikt.graphitron.command.UnitRef> sessionUnits) {
        this.sessionUnits = java.util.Set.copyOf(sessionUnits);
    }

    /**
     * The projection units of the types the store states read the session
     * ({@link no.sikt.graphitron.emit.ProjectionSessionQuery}): a launcher's call to one hands it the
     * statement's {@code dsl}.
     */
    java.util.Set<no.sikt.graphitron.command.UnitRef> sessionUnits() {
        return sessionUnits;
    }

    /** Installs the child loads the store states for this class's emission. */
    void setChildLoads(no.sikt.graphitron.emit.ChildLoadQuery.Loads childLoads) {
        this.childLoads = java.util.Objects.requireNonNull(childLoads, "childLoads");
    }

    /**
     * The child loads the store states: a field at a coordinate with a load is launched through no row,
     * its fetcher the frame around the keyed page {@link no.sikt.graphitron.emit.ChildLoadEmitter}
     * renders, one per occurrence where the field is read at several.
     */
    no.sikt.graphitron.emit.ChildLoadQuery.Loads childLoads() {
        return childLoads;
    }

    /** The units the store emits in place of the walk's. */
    private no.sikt.graphitron.emit.ProjectionFlip projectionFlip = no.sikt.graphitron.emit.ProjectionFlip.none();

    void setProjectionFlip(no.sikt.graphitron.emit.ProjectionFlip projectionFlip) {
        this.projectionFlip = projectionFlip;
    }

    no.sikt.graphitron.emit.ProjectionFlip projectionFlip() {
        return projectionFlip;
    }

    private no.sikt.graphitron.emit.NestingFetchers nestingFetchers = no.sikt.graphitron.emit.NestingFetchers.none();

    void setNestingFetchers(no.sikt.graphitron.emit.NestingFetchers nestingFetchers) {
        this.nestingFetchers = nestingFetchers;
    }

    /** The nesting fields of the units the store emits, whose fetchers the store renders. */
    no.sikt.graphitron.emit.NestingFetchers nestingFetchers() {
        return nestingFetchers;
    }

    void setRecordAccessors(no.sikt.graphitron.emit.RecordAccessorQuery.Rows recordAccessors) {
        this.recordAccessors = recordAccessors;
    }

    /** Installs the store's answer for the run's connection fields for this class's emission. */
    void setConnections(no.sikt.graphitron.emit.ConnectionsQuery.FieldConnections connections) {
        this.connections = connections;
    }

    /**
     * The connection the field at the coordinate returns, as the store states it: the class its
     * producer builds and the closures that class's constructor takes.
     */
    no.sikt.graphitron.emit.ConnectionsQuery.FieldConnection connectionAt(String parentTypeName,
            String fieldName) {
        return connections.at(parentTypeName, fieldName);
    }

    /** The store's answer for the run's connection fields, for the renderers this class calls. */
    no.sikt.graphitron.emit.ConnectionsQuery.FieldConnections connections() {
        return connections;
    }

    /** Installs the build's connection key; see {@link TenantDslEmitter#readsHandedDownKey}, which it goes with. */
    void setConnectionKeyShape(no.sikt.graphitron.emit.ConnectionKeyShape connectionKeyShape) {
        this.connectionKeyShape = connectionKeyShape;
    }

    /** The build's connection key; read by {@link TenantDslEmitter#readsHandedDownKey} alone. */
    no.sikt.graphitron.emit.ConnectionKeyShape connectionKeyShape() {
        return connectionKeyShape;
    }

    /**
     * The Bean Validation property each catalog record reads a column through, which decides the
     * columns a VALIDATION pre-step checks on a jOOQ record parameter.
     */
    no.sikt.graphitron.emit.RecordAccessorQuery.Rows recordAccessors() {
        return recordAccessors;
    }

    /** Installs the store's error channels for this class's emission. */
    void setErrorChannels(no.sikt.graphitron.emit.ErrorChannelRelation errorChannels) {
        this.errorChannels = errorChannels;
    }

    /**
     * The {@code ErrorMappings} constant a catch arm on this class's field {@code fieldName} names:
     * the dispatch table of the outcome type the store says that producer catches into. A field
     * the walk gave a channel and the store gave no outcome is drift between the two, refused
     * rather than given a name nothing emits.
     */
    String mappingsConstant(String fieldName) {
        return errorChannels.outcomeOf(parentTypeName, fieldName)
            .map(no.sikt.graphitron.plan.GeneratedUnits::mappingsConstant)
            .orElseThrow(() -> new IllegalStateException("Graphitron generator bug (error channel): '"
                + parentTypeName + "." + fieldName + "' catches into an outcome the classified schema"
                + " states and graphitron_producer_outcome does not; the walk and the store have"
                + " drifted"));
    }

    /**
     * The classified {@link no.sikt.graphitron.rewrite.GraphitronSchema} being generated, or
     * {@code null} for schema-free callers (unit-tier model-only tests). The joined-table
     * interface fetcher reads each participant's classified fields off this to partition
     * base-resident ({@code ColumnBackedReferenceField}) from detail-resident
     * ({@code ColumnBackedField}) fields per "the emitter reads the field variant", and the
     * tenant-routing emitter reads every field's tenant binding off it, nested-type fields
     * included.
     */
    no.sikt.graphitron.rewrite.GraphitronSchema graphitronSchema() {
        return graphitronSchema;
    }

    /**
     * This class's node-id decode-helper collector, or {@code null} in a context that never opened
     * the collect-and-drain bracket (unit-tier and out-of-band emission). Read by the
     * {@code @service} slot emitter, which needs the same collector the filter sites use so one
     * decode body serves both.
     */
    no.sikt.graphitron.render.CompositeDecodeHelperRegistry nodeIdDecodeHelpers() {
        return nodeIdDecodeHelpers;
    }

    /**
     * Install the collector for this class, called by {@link TypeFetcherGenerator} at the top of the
     * bracket that drains it.
     */
    void setNodeIdDecodeHelpers(no.sikt.graphitron.render.CompositeDecodeHelperRegistry registry) {
        this.nodeIdDecodeHelpers = registry;
    }

    // Companion methods a field-body emitter declares alongside the fetcher method it is
    // building. Class assembly drains this list
    // into the TypeSpec after the field loop, mirroring the HelperKind drain: a companion can
    // never be silently dropped because the only way to reference one is through the name the
    // declaring call returned.
    private final java.util.List<com.palantir.javapoet.MethodSpec> companionMethods =
        new java.util.ArrayList<>();

    void addCompanionMethod(com.palantir.javapoet.MethodSpec method) {
        companionMethods.add(method);
    }

    java.util.List<com.palantir.javapoet.MethodSpec> drainCompanionMethods() {
        var out = java.util.List.copyOf(companionMethods);
        companionMethods.clear();
        return out;
    }
}
