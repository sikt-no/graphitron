package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * The connection a frame runs its body on, mapped once from the connection the store states for its
 * producer, by what the frame's body is: the request's own where the store states none by design,
 * else the routed, inherited or unscoped key. A body kind is how the frame calls its body and what it
 * can run on, not what produces it: a read is a statement graphitron writes and a routine called as one
 * alike. Each body kind admits the outcomes it can run on, and an outcome it cannot is a generator bug,
 * never a guessed connection; an outcome the store gains later fails to compile here rather than
 * falling into a known arm.
 */
public final class FrameConnections {

    private FrameConnections() {}

    /**
     * The generated classes a routed fetcher calls into: the connection carrier, the key it is acquired
     * and handed down by, the client error a call naming no tenant is refused with, the node id
     * encoder a tenant inside an id is decoded by, and for a child its parent entity's voucher routes,
     * the carrier's vouched-for set, the entity dispatch admitting the voucher into one and the name of
     * its admission for a type. Named only where the store states a routed call.
     */
    public record Routing(ClassName ownedConnections, ClassName connectionKey, ClassName clientException,
                          ClassName nodeIdEncoder, ClassName vouchedSet, ClassName entityDispatch,
                          Function<String, String> admitVoucher) {
        public Routing {
            Objects.requireNonNull(ownedConnections, "ownedConnections");
            Objects.requireNonNull(connectionKey, "connectionKey");
            Objects.requireNonNull(clientException, "clientException");
            Objects.requireNonNull(nodeIdEncoder, "nodeIdEncoder");
            Objects.requireNonNull(vouchedSet, "vouchedSet");
            Objects.requireNonNull(entityDispatch, "entityDispatch");
            Objects.requireNonNull(admitVoucher, "admitVoucher");
        }
    }

    /**
     * The connection {@code frame}'s body runs on, off {@code row}, the connection the store states for
     * its producer: a service's any of the four, the request's own where the store states it none by
     * design ({@code unkeyed}) and a generator bug where it states none otherwise, the store refusing
     * such a service; a routine write's the request's own or the key with an empty tenant part, since it
     * mints no tenant slot and inherits no key; a read's, and an insert's like it, the request's own, the
     * empty tenant part or the routed key.
     *
     * @param tenantType the Java type the graph's tenant columns agree on, where a routed key is built
     */
    public static FrameEmitter.Connection of(FrameQuery.Row frame, Optional<ConnectionQuery.Row> row,
                                             boolean unkeyed, Optional<String> tenantType, Routing routing,
                                             String fieldCoordinate) {
        return of(frame, row, unkeyed, tenantType, routing, fieldCoordinate, Optional.empty());
    }

    /**
     * {@link #of}, where a read under an object answers {@code childEmpty} for a parent whose row names
     * no tenant, as a child routed by a parent column that may be null does, taking no connection.
     */
    public static FrameEmitter.Connection of(FrameQuery.Row frame, Optional<ConnectionQuery.Row> row,
                                             boolean unkeyed, Optional<String> tenantType, Routing routing,
                                             String fieldCoordinate, Optional<CodeBlock> childEmpty) {
        return switch (frame.bodyKind()) {
            case SERVICE -> service(frame, row, unkeyed, tenantType, routing, fieldCoordinate);
            case ROUTINE_WRITE -> routineWrite(row, fieldCoordinate, routing);
            case READ, WRITE -> read(frame, row, tenantType, routing, fieldCoordinate, childEmpty);
        };
    }

    /**
     * A read's, a statement graphitron writes or a routine called as one: the request's own where the
     * store states none, as in a graph with no tenant column, the key with an empty tenant part for a
     * read of global tables, and the routed key for one of a tenant's. A read under an object, a child
     * connection the store loads, inherits the key its parent handed down, or is routed by what it is
     * reached from: the tenant its parent's row names, or the voucher its parent entity was handed; one
     * marked {@code @tenantFanOut} runs once on each tenant's key the request may see. A root inherits
     * no key, so an inherited one there is drift.
     */
    private static FrameEmitter.Connection read(FrameQuery.Row frame, Optional<ConnectionQuery.Row> stated,
                                                Optional<String> tenantType, Routing routing,
                                                String fieldCoordinate, Optional<CodeBlock> childEmpty) {
        if (stated.isEmpty()) {
            return new FrameEmitter.Connection.Request();
        }
        var row = stated.get();
        return switch (row.outcome()) {
            case UNSCOPED -> new FrameEmitter.Connection.Unscoped(routing.ownedConnections(), routing.connectionKey());
            case ROUTED -> frame.root()
                ? routed(frame, row, tenantType, routing, fieldCoordinate)
                : childRouted(frame, row, tenantType, routing, fieldCoordinate, childEmpty);
            case INHERIT -> {
                if (frame.root()) {
                    throw new IllegalStateException("Graphitron generator bug: the store states INHERIT"
                        + " for the read " + fieldCoordinate + " at a root, which has no parent to inherit a key from");
                }
                yield new FrameEmitter.Connection.Inherited(routing.ownedConnections());
            }
            // Run once per tenant the request may see, narrowed to those its slots name; a fanned
            // root is not run by a frame yet.
            case SCATTER -> {
                if (frame.root()) {
                    throw new IllegalStateException("Graphitron generator bug: the store states SCATTER"
                        + " for the root read " + fieldCoordinate + ", which no frame runs; a fanned root is held back");
                }
                yield new FrameEmitter.Connection.Scattered(routing.ownedConnections(),
                    row.slots().stream().map(slot -> slotRead(slot, routing, "first")).toList());
            }
        };
    }

    private static FrameEmitter.Connection service(FrameQuery.Row frame, Optional<ConnectionQuery.Row> stated,
                                                   boolean unkeyed, Optional<String> tenantType, Routing routing,
                                                   String fieldCoordinate) {
        if (stated.isEmpty()) {
            if (!unkeyed) {
                throw new IllegalStateException("Graphitron generator bug: @service " + fieldCoordinate
                    + " has no stored connection in a graph whose connection key has a part, so nothing"
                    + " says which connection it runs on; the store refuses such a service, so reaching"
                    + " it is a generator bug");
            }
            return new FrameEmitter.Connection.Request();
        }
        var row = stated.get();
        return switch (row.outcome()) {
            case INHERIT -> new FrameEmitter.Connection.Inherited(routing.ownedConnections());
            case UNSCOPED -> new FrameEmitter.Connection.Unscoped(routing.ownedConnections(), routing.connectionKey());
            case ROUTED -> routed(frame, row, tenantType, routing, fieldCoordinate);
            case SCATTER -> throw new IllegalStateException("Graphitron generator bug: the store states SCATTER"
                + " for @service " + fieldCoordinate + ", which it states only for a statement graphitron writes");
        };
    }

    /** The routed key: the tenant read off the stored slots, and what a call naming none gets. */
    private static FrameEmitter.Connection routed(FrameQuery.Row frame, ConnectionQuery.Row row,
                                                  Optional<String> tenantType, Routing routing,
                                                  String fieldCoordinate) {
        return new FrameEmitter.Connection.Routed(
            ClassName.bestGuess(tenantType.orElseThrow(() -> new IllegalStateException(frame.coordinate()
                + " is routed, but the graph's tenant columns agree on no one type, which the store refuses"))),
            routing.ownedConnections(), routing.connectionKey(),
            row.slots().stream().map(slot -> slotRead(slot, routing, "env")).toList(),
            noTenant(row, fieldCoordinate, routing));
    }

    /**
     * A routed child's, by what the store states it is routed by: the voucher its parent entity was
     * handed, or its {@code PARENT_ROW} slot, the place in the key the parent is batched by of the
     * column of its parent's row naming the tenant. A routed child stating neither is drift.
     */
    private static FrameEmitter.Connection childRouted(FrameQuery.Row frame, ConnectionQuery.Row row,
                                                       Optional<String> tenantType, Routing routing,
                                                       String fieldCoordinate, Optional<CodeBlock> childEmpty) {
        if (row.vouched()) {
            return new FrameEmitter.Connection.VoucherRouted(routing.ownedConnections(),
                com.palantir.javapoet.ParameterizedTypeName.get(routing.vouchedSet(),
                    ConnectionKeyShape.rowClassName(routing.connectionKey(), frame.declaringType())),
                routing.entityDispatch(), routing.admitVoucher().apply(frame.declaringType()));
        }
        int position = row.parentKeyPosition().orElseThrow(() -> new IllegalStateException("Graphitron generator"
            + " bug: the store routes the read " + fieldCoordinate + " under an object by neither a voucher nor a"
            + " slot of its parent's row"));
        int keyWidth = frame.parent().orElseThrow().key().size();
        if (position >= keyWidth) {
            throw new IllegalStateException("Graphitron generator bug: the store reads the tenant of " + fieldCoordinate
                + " at position " + position + " of the key its parent is batched by, which has " + keyWidth
                + " columns");
        }
        var tenant = ClassName.bestGuess(tenantType.orElseThrow(() -> new IllegalStateException(frame.coordinate()
            + " is routed, but the graph's tenant columns agree on no one type, which the store refuses")));
        var whenEmpty = row.whenEmpty().orElseThrow(() -> new IllegalStateException(row.coordinate()
            + " is routed with no tenant part"));
        Optional<CodeBlock> empty = switch (whenEmpty) {
            case UNREACHABLE -> Optional.empty();
            case EMPTY -> Optional.of(childEmpty.orElseThrow(() -> new IllegalStateException(
                "Graphitron generator bug: " + fieldCoordinate + " answers a parent naming no tenant empty, and"
                    + " its emitter states no empty answer")));
            case REFUSE -> throw new IllegalStateException("Graphitron generator bug: the store refuses a call"
                + " naming no tenant for " + fieldCoordinate + ", which reads its tenant off its parent's row");
        };
        return new FrameEmitter.Connection.ParentRowRouted(tenant, routing.ownedConnections(),
            routing.connectionKey(), position, empty);
    }

    /**
     * A routine write's: the request's own where the store states none, as in a graph with no tenant
     * column, and else the key with an empty tenant part, the default source. A routine write mints no
     * tenant slot, so the store routes none, and a root inherits no key; either is drift, refused
     * rather than run on a guessed connection.
     */
    private static FrameEmitter.Connection routineWrite(Optional<ConnectionQuery.Row> row, String fieldCoordinate,
                                                        Routing routing) {
        if (row.isEmpty()) {
            return new FrameEmitter.Connection.Request();
        }
        return switch (row.get().outcome()) {
            case UNSCOPED -> new FrameEmitter.Connection.Unscoped(routing.ownedConnections(), routing.connectionKey());
            case ROUTED, INHERIT, SCATTER -> throw new IllegalStateException(
                "Graphitron generator bug (routine-write connection): the store states "
                + row.get().outcome() + " for the routine write " + fieldCoordinate + ", which mints no"
                + " tenant slot and inherits no key; it runs on the request's connection or the"
                + " default source");
        };
    }

    /** What a routed call whose values name no tenant gets, as its tenant part states it. */
    private static FrameEmitter.NoTenant noTenant(ConnectionQuery.Row row, String fieldCoordinate, Routing routing) {
        return switch (row.whenEmpty().orElseThrow(() -> new IllegalStateException(row.coordinate()
            + " is routed with no tenant part"))) {
            case UNREACHABLE -> new FrameEmitter.NoTenant.Unreachable();
            case EMPTY -> new FrameEmitter.NoTenant.Empty(emptyValue(row));
            case REFUSE -> new FrameEmitter.NoTenant.Refuse(routing.clientException(),
                noTenantMessage(fieldCoordinate, row.slots().stream()
                    .map(slot -> slot.names().getFirst()).distinct().toList()));
        };
    }

    /**
     * The client-facing refusal for a call whose lists name no tenant:
     * {@code Mutation.rateFilms names no tenant: its tenant is read from the elements of 'in', which
     * is empty.}
     */
    private static String noTenantMessage(String coordinate, List<String> arguments) {
        var quoted = arguments.stream().map(a -> "'" + a + "'").toList();
        String names = quoted.size() == 1
            ? quoted.getFirst()
            : String.join(", ", quoted.subList(0, quoted.size() - 1)) + " and " + quoted.getLast();
        return coordinate + " names no tenant: its tenant is read from the elements of " + names
            + (quoted.size() == 1 ? ", which is empty." : ", which are empty.");
    }

    /** The producer's empty answer, as the store states it: an empty list, set or result. */
    private static CodeBlock emptyValue(ConnectionQuery.Row row) {
        var empty = row.empty().orElseThrow(() -> new IllegalStateException(row.coordinate()
            + " answers an empty call empty, but its producer states no empty answer"));
        return switch (empty.kind()) {
            case LIST -> CodeBlock.of("$T.of()", List.class);
            case SET -> CodeBlock.of("$T.of()", Set.class);
            case RESULT -> CodeBlock.of("$T.using($T.DEFAULT).newResult($T.$L)",
                ClassName.get("org.jooq.impl", "DSL"), ClassName.get("org.jooq", "SQLDialect"),
                ClassName.bestGuess(empty.tablesClass().orElseThrow()), empty.tableField().orElseThrow());
        };
    }

    /**
     * How one value the tenant is read from is read: the argument, and where it lies under an input
     * object, the path below it, read over every element of a list it crosses; and where it is a node
     * id, the tenant column's value out of each id, decoded strictly: an id that is not one of the
     * node's is the client error a {@code @nodeId} argument raises, never a value naming no tenant.
     * A value that is no id at all, absent or not a string, names none. An id of several node types
     * is decoded leniently instead, each member's slot naming the tenant of an id of its own member
     * and none for any other, the id's own decode answering one that is no member's.
     */
    private static CodeBlock slotRead(ConnectionQuery.Slot slot, Routing routing, String env) {
        var names = slot.names();
        // Read as an Object: inside the fold's varargs a bare generic read is inferred as the array.
        var read = names.size() == 1
            ? CodeBlock.of("$L.<$T>getArgument($S)", env, Object.class, names.getFirst())
            : CodeBlock.of("$T.tenantSlot($L.getArgument($S), $L)", routing.ownedConnections(), env, names.getFirst(),
                CodeBlock.join(names.subList(1, names.size()).stream().map(n -> CodeBlock.of("$S", n)).toList(),
                    ", "));
        if (slot.node().isEmpty()) {
            return read;
        }
        // An expression, since the read sits inside the fold's own statement.
        var node = slot.node().get();
        int value = slot.keyPosition().orElseThrow() + 1;
        if (node.oneOfSeveral()) {
            return CodeBlock.of("$T.mapTenantLeaves($L, id -> $T.ofNullable(id instanceof $T s ? $T.$L(s) : null)"
                    + ".map(key -> (Object) key.value$L()).orElse(null))",
                routing.ownedConnections(), read, Optional.class, String.class, routing.nodeIdEncoder(),
                NodeIdHelperNames.decode(node.typeName()), value);
        }
        return CodeBlock.of("$T.mapTenantLeaves($L, id -> id instanceof $T s ? $T.$L(s).value$L() : null)",
            routing.ownedConnections(), read, String.class, routing.nodeIdEncoder(),
            NodeIdHelperNames.decodeOrThrow(node.typeName()), value);
    }
}
