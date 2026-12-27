package no.sikt.graphitron.emit;

import no.sikt.graphitron.emit.RoutineWriteQuery.Column;
import no.sikt.graphitron.emit.RoutineWriteQuery.Table;
import no.sikt.graphitron.model.read.StoreHandle;
import org.jooq.Field;
import org.jooq.Records;
import org.jooq.impl.DSL;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.CODE_READ_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_ACCESSOR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_CONSTRUCTED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_KEYCOLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ARGUMENT_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_CONTEXT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_CONTEXT_APPLIED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_CONTEXT_CONTINUATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_PAYLOAD_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_MESSAGE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_ROUTINE_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER_WRITE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ERRORS_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER_OUTCOME;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_MEMBER;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_ROUTINE;
import static no.sikt.graphitron.model.Tables.SQL_ROUTINE_PARAMETER;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.concat;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.when;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;

/**
 * {@link OutboxEmitter}'s query: every {@code @outbox}-carrying coordinate the store admits, a
 * {@code @mutation} write or a mutation field a {@code @service} answers, with every catalog name
 * and member its companion method spells; and, at its own grain, every field's begin message, one
 * per {@code graphitron_outbox_context} row, which a mutation writer without {@code @outbox} has
 * too where the build configures begin messages for every mutation field.
 *
 * <p>One driving statement at the grain of a coordinate, its messages and their leaves nested as
 * correlated {@code MULTISET}s on their own keys, a read of the node key of each node type a leaf
 * encodes, and a second statement, one row per graph, for the configured target. Nothing here decides
 * anything: membership is the write relation's row beside an {@code @outbox} message, a leaf is
 * a key the derivation kept, and the target is the row the derivation resolved. What failed to
 * resolve left no row and is a build error before the generator runs, so every name read here is
 * captured rather than derived and a row is built with no live catalog.
 *
 * <p>Cost: the population is the graph's {@code @outbox} fields, small by construction, and the
 * nested reads are stored rows read on their key once per field.
 */
public final class OutboxQuery {

    private OutboxQuery() {}

    /** The write the messages describe: its verb decides what the outcome can still be read from. */
    public enum WriteKind { INSERT, UPDATE, DELETE }

    /**
     * Where a payload key comes from. {@code ERROR} is the error a failed call was claimed as, on an
     * {@code ERROR} message only: its path is {@code __typename} or a field every member of the
     * field's errors field declares. {@code ERROR_CONSTRUCT} is a field of the error a
     * {@code @construct} of texts builds on every member, read whole as a JSON object, and
     * {@code ERROR_CONSTRUCT_FIELD} one field of that object.
     */
    public enum LeafKind {
        ARGUMENT, RESULT_ROOT, RESULT_NODE_ID, RESULT_COLUMN, RESULT_MEMBER, SCOPE, SESSION, ERROR,
        ERROR_CONSTRUCT, ERROR_CONSTRUCT_FIELD;

        /** Whether the key reads the error a failed call was claimed as. */
        public boolean readsError() {
            return this == ERROR || this == ERROR_CONSTRUCT || this == ERROR_CONSTRUCT_FIELD;
        }
    }

    /**
     * What an {@code ERROR_CONSTRUCT} or {@code ERROR_CONSTRUCT_FIELD} key reads of the claimed error:
     * the error's field holding the record a construct built, the type it builds, and the record's components the key
     * reads, each under the name of the constructed type's field reading it, in the type's field order;
     * one for a key reading one field.
     */
    public record Constructed(String field, String type, List<ConstructedComponent> components) {
        public Constructed {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(type, "type");
            components = List.copyOf(components);
        }
    }

    /** One component of a constructed record a key reads: the field reading it, and its accessor on the record. */
    public record ConstructedComponent(String field, String accessor) {
        public ConstructedComponent {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(accessor, "accessor");
        }
    }

    /** The moment a message is written at: before the call writes, once it committed, or once it rolled back. */
    public enum Outcome { BEGIN, SUCCESS, ERROR }

    /**
     * Where the generated code writes a message on the owned path, as
     * {@code graphitron_outbox_message.written_in} and {@code graphitron_outbox_context.written_in}
     * state it: a begin message first in the field's own transaction, or first in each outermost
     * transaction a service that owns its transactions opens; a success message in the field's own
     * transaction after its write, or after a service that owns its transactions returned, in a
     * transaction of its own; a failure message after the field rolled back. A begin message reads no
     * {@code $result} or {@code $error}, the store keying none on it.
     */
    public enum WrittenIn { BEFORE_WRITE, TRANSACTION_START, FIELD_TRANSACTION, AFTER_SERVICE, AFTER_FIELD }

    /** Whether an entry is the directive's own or the configured common payload's. */
    public enum Origin { COMMON, MESSAGE }

    /** What the payload column takes: the JSON value, or the JSON rendered as text. */
    public enum PayloadKind { JSON, TEXT }

    /**
     * One key of one message's payload. {@code path} is the source without its sigil (null for the
     * outcome as a whole); {@code column} is the written table's column a {@code RESULT_COLUMN}
     * reads, and {@code nodeType} the node type whose id a result leaf encodes, each null for every
     * other kind. {@code accessors} are the methods a key read off a service's returned value calls,
     * outermost first: to the member a {@code RESULT_MEMBER} ends on, or to the record a
     * {@code RESULT_NODE_ID} encodes; empty for every other key, and where the value passes through.
     * {@code keyPosition} is the position in {@code nodeType}'s key of the column an {@code ARGUMENT}
     * or {@code RESULT_NODE_ID} names past a node id: an argument key decodes it, a result key reads
     * that column instead of encoding the id; null where the argument is carried as sent or the id
     * encoded.
     * {@code steps} are, for an {@code ARGUMENT}, the names from the argument down to the occurrence
     * its path lands on, the node id where a key column is named past one; {@code lists} the
     * positions above that landing whose value is a list, each read once per element; and
     * {@code landingIsList} whether the landing's own value is one. The steps and the lists are empty,
     * and the landing no list, for every other kind. {@code constructed} is what an
     * {@code ERROR_CONSTRUCT} or {@code ERROR_CONSTRUCT_FIELD} key reads of the claimed error, null
     * for every other kind.
     */
    public record Leaf(String key, Origin origin, LeafKind kind, String path, Column column,
                       String nodeType, Integer keyPosition, List<Accessor> accessors,
                       List<String> steps, Set<Integer> lists, boolean landingIsList, Constructed constructed) {
        public Leaf(String key, Origin origin, LeafKind kind, String path, Column column,
                    String nodeType, Integer keyPosition, List<Accessor> accessors,
                    List<String> steps, Set<Integer> lists, boolean landingIsList) {
            this(key, origin, kind, path, column, nodeType, keyPosition, accessors, steps, lists, landingIsList,
                null);
        }

        /** The same key, reading {@code constructed} of the claimed error. */
        public Leaf withConstructed(Constructed constructed) {
            return new Leaf(key, origin, kind, path, column, nodeType, keyPosition, accessors, steps, lists,
                landingIsList, constructed);
        }

        public Leaf {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(kind, "kind");
            accessors = List.copyOf(accessors);
            steps = List.copyOf(steps);
            lists = Set.copyOf(lists);
            if (kind == LeafKind.ARGUMENT && steps.isEmpty()) {
                throw new IllegalStateException("the argument key " + key + " states no step its path lands through");
            }
            int last = steps.size() - 1;
            if (lists.stream().anyMatch(i -> i < 0 || i >= last)) {
                throw new IllegalStateException("the argument key " + key + " lists " + lists
                    + ", not all above its landing at " + last);
            }
        }
    }

    /** One step of an argument key's landing, from its argument down: its name, and whether it is a list. */
    private record RawStep(String name, Boolean isList) {}

    /**
     * One method a key read off a service's returned value calls, and what it returns as the store
     * spells a member's yield; {@code slotType} is null for the member a field takes a record's keys
     * through, whose record is read as a jOOQ record.
     */
    public record Accessor(String method, String slotType) {
        public Accessor {
            Objects.requireNonNull(method, "method");
        }
    }

    /**
     * One message: its place among the field's applications, the outcome it is written on, where it
     * is written, the event it carries, and its keys, the common payload's first.
     */
    public record Message(int ordinal, Outcome outcome, WrittenIn writtenIn, String event, List<Leaf> leaves) {
        public Message {
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(writtenIn, "writtenIn");
            Objects.requireNonNull(event, "event");
            leaves = List.copyOf(leaves);
        }
    }

    /**
     * What a companion is rendered for: the field it writes for, where its messages go, the node keys
     * its argument keys decode through, and the messages it writes. A {@link Row} is a field's
     * {@code @outbox} messages, a {@link Begin} its begin message.
     */
    public sealed interface Site permits Row, Begin {
        String typeName();

        String fieldName();

        Destination target();

        java.util.Map<String, NodeKey> nodeKeys();

        List<Message> messages();
    }

    /**
     * The begin message a field's transaction opens with, the field's own {@code on: BEGIN} or the
     * configured one, and where it is written: one per {@code graphitron_outbox_context} row, whether or
     * not the field carries an {@code @outbox}. {@code continuationEvent} is the event of the
     * continuation every later transaction of a service that owns its transactions opens with, carrying
     * the same keys; empty for a begin message written in the field's own transaction.
     * {@code nodeKeys} are the node types an applied begin message's argument keys decode through;
     * empty for a configured one, which reads none.
     */
    public record Begin(String typeName, String fieldName, Destination target, Message message,
                        Optional<String> continuationEvent, java.util.Map<String, NodeKey> nodeKeys)
            implements Site {
        public Begin {
            Objects.requireNonNull(typeName, "typeName");
            Objects.requireNonNull(fieldName, "fieldName");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(message, "message");
            Objects.requireNonNull(continuationEvent, "continuationEvent");
            nodeKeys = java.util.Map.copyOf(nodeKeys);
            if (message.outcome() != Outcome.BEGIN) {
                throw new IllegalStateException("a begin message is written at BEGIN, not " + message.outcome());
            }
            if (continuationEvent.isPresent() != (message.writtenIn() == WrittenIn.TRANSACTION_START)) {
                throw new IllegalStateException("a begin message has a continuation exactly where it is"
                    + " written first in each transaction a service opens; " + message.event() + " is "
                    + message.writtenIn());
            }
        }

        /** The one message a begin companion writes. */
        @Override
        public List<Message> messages() {
            return List.of(message);
        }
    }

    /**
     * What the store states a field writes around its write: its {@code @outbox} messages, and its
     * begin message, each empty where it has none. Read together by coordinate, so a caller that
     * renders a field's transaction cannot take the one without the other.
     */
    public record FieldOutbox(Optional<Row> row, Optional<Begin> begin) {
        private static final FieldOutbox NONE = new FieldOutbox(Optional.empty(), Optional.empty());

        public FieldOutbox {
            Objects.requireNonNull(row, "row");
            Objects.requireNonNull(begin, "begin");
        }

        /** Nothing written around the field's write. */
        public static FieldOutbox none() {
            return NONE;
        }

        /** The same begin message, with {@code row} as the field's {@code @outbox} messages. */
        public FieldOutbox withRow(Optional<Row> row) {
            return new FieldOutbox(row, begin);
        }

        /**
         * Whether a companion is called inside the field's transaction: a begin message before the
         * write, or success messages after it. A failure message is written after the transaction rolled
         * back, so it is none.
         */
        public boolean hasCompanion() {
            return begin.isPresent() || row.filter(r -> !r.successMessages().isEmpty()).isPresent();
        }
    }

    /**
     * The errors field a failed call's error is read from: the type its list holds, and, where that
     * is a union or an interface, the {@code @error} types it admits; a single {@code @error} type
     * admits itself. {@code polymorphic} is whether a type choice is made at run time.
     */
    public record ErrorSource(String containerName, boolean polymorphic, List<String> memberTypes) {
        public ErrorSource {
            Objects.requireNonNull(containerName, "containerName");
            memberTypes = List.copyOf(memberTypes);
        }
    }

    /** Where the messages go: an outbox table, or an outbox routine called once per message. */
    public sealed interface Destination permits Target, RoutineTarget {}

    /**
     * An outbox routine: a procedure or a function that is no table, called through its
     * {@code Configuration}-first method on the generated {@code Routines} class, with one argument
     * per parameter: the event's type and its payload, at the positions their parameters hold.
     * {@code payloadBindingType} is the Java type the payload parameter takes, which decides the
     * JSON value the call is handed.
     */
    public record RoutineTarget(String routinesClassName, String methodName, int parameterCount,
                                int typePosition, int payloadPosition,
                                String payloadBindingType, PayloadKind payloadKind)
            implements Destination {
        public RoutineTarget {
            Objects.requireNonNull(routinesClassName, "routinesClassName");
            Objects.requireNonNull(methodName, "methodName");
            Objects.requireNonNull(payloadBindingType, "payloadBindingType");
            Objects.requireNonNull(payloadKind, "payloadKind");
        }
    }

    /**
     * Where the messages go: the outbox table and the columns its two roles land in, the event's
     * type and its payload. Its other columns are the database's to fill.
     */
    public record Target(Table table, Column typeColumn, Column payloadColumn,
                         PayloadKind payloadKind) implements Destination {
        public Target {
            Objects.requireNonNull(table, "table");
            Objects.requireNonNull(typeColumn, "typeColumn");
            Objects.requireNonNull(payloadColumn, "payloadColumn");
            Objects.requireNonNull(payloadKind, "payloadKind");
        }
    }

    /**
     * What the messages describe: a write of a table, whose rows the messages read back by the key
     * it captured, or a {@code @service} call, whose returned value they read.
     */
    public sealed interface Producer permits Write, Service {}

    /** A {@code @mutation} write: its verb decides what the outcome can still be read from. */
    public record Write(WriteKind kind, Table table) implements Producer {
        public Write {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(table, "table");
        }
    }

    /** A {@code @service} on a mutation field: it writes no one table, and hands back a value. */
    public record Service() implements Producer {}

    /**
     * A node type's table, the type id its ids carry and its key columns, in key order: what its id
     * is encoded from and decoded into. A node a {@code @construct} builds has no table and no key
     * column, its key being its slots: its id decodes through the encoder's {@code decode<Type>}.
     */
    public record NodeKey(Table table, String typeId, List<Column> columns) {
        public NodeKey {
            Objects.requireNonNull(typeId, "typeId");
            columns = List.copyOf(columns);
            if (table == null && !columns.isEmpty()) {
                throw new IllegalStateException("a node key of no table names key columns " + columns);
            }
        }

        /** A node a {@code @construct} builds, its key the slots its record holds. */
        public static NodeKey constructed(String typeId) {
            return new NodeKey(null, typeId, List.of());
        }

        /** Whether the node is one a {@code @construct} builds, which has no table. */
        public boolean isConstructed() {
            return table == null;
        }
    }

    /** Where an {@code @outbox} is written, for a verdict on it. */
    public record Location(String sourceName, int line, int column) {}

    /**
     * One {@code @outbox}-carrying coordinate's success and failure messages. Its begin message, where
     * it has one, is its {@link Begin}, so a field whose only {@code @outbox} is {@code on: BEGIN} has no
     * row.
     *
     * @param nodeKeys the node types whose id the result leaves encode, keyed by name; empty where
     *                 no leaf encodes one
     * @param at       where the field's first {@code @outbox} is written
     */
    public record Row(String typeName, String fieldName, Producer producer, Location at,
                      Destination target, List<Message> messages,
                      java.util.Map<String, NodeKey> nodeKeys, Optional<ErrorSource> errors)
            implements Site {
        public Row {
            Objects.requireNonNull(producer, "producer");
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(errors, "errors");
            messages = List.copyOf(messages);
            nodeKeys = java.util.Map.copyOf(nodeKeys);
            if (messages.isEmpty()) {
                throw new IllegalStateException(typeName + "." + fieldName + " carries no message");
            }
            if (messages.stream().anyMatch(m -> m.outcome() == Outcome.BEGIN)) {
                throw new IllegalStateException(typeName + "." + fieldName
                    + " holds a begin message in its row; a begin message is the field's Begin");
            }
            boolean readsError = messages.stream().flatMap(m -> m.leaves().stream())
                .anyMatch(l -> l.kind().readsError());
            if (readsError && errors.isEmpty()) {
                throw new IllegalStateException(typeName + "." + fieldName
                    + " reads $error but states no errors field to read it from");
            }
        }

        /** The same row without an errors field: what a row reads where its messages name no {@code $error}. */
        public Row(String typeName, String fieldName, Producer producer, Location at, Destination target,
                   List<Message> messages, java.util.Map<String, NodeKey> nodeKeys) {
            this(typeName, fieldName, producer, at, target, messages, nodeKeys, Optional.empty());
        }

        /** The messages written when the call commits, in directive order. */
        public List<Message> successMessages() {
            return messages.stream().filter(m -> m.outcome() == Outcome.SUCCESS).toList();
        }

        /** The messages written after the call rolled back, in directive order. */
        public List<Message> failureMessages() {
            return messages.stream().filter(m -> m.outcome() == Outcome.ERROR).toList();
        }

        /** This row with only the messages of {@code outcome}. */
        public Row only(Outcome outcome) {
            var kept = messages.stream().filter(m -> m.outcome() == outcome).toList();
            return new Row(typeName, fieldName, producer, at, target, kept, nodeKeys,
                outcome == Outcome.ERROR ? errors : Optional.empty());
        }
    }

    /**
     * Every admitted coordinate, in coordinate order, keyed by the coordinate: a second row for one
     * coordinate fails here rather than emitting two methods of one name.
     */
    public record Rows(List<Row> rows, List<Begin> begins) {

        public Rows {
            rows = List.copyOf(rows);
            begins = List.copyOf(begins);
            var seen = new java.util.HashSet<String>();
            for (var r : rows) {
                if (!seen.add(r.typeName() + "." + r.fieldName())) {
                    throw new IllegalArgumentException(
                        "the outbox rows are keyed by coordinate; " + r.typeName() + "."
                        + r.fieldName() + " appears twice");
                }
            }
            var begun = new java.util.HashSet<String>();
            for (var b : begins) {
                if (!begun.add(b.typeName() + "." + b.fieldName())) {
                    throw new IllegalArgumentException(
                        "the begin messages are keyed by coordinate; " + b.typeName() + "."
                        + b.fieldName() + " appears twice");
                }
            }
        }

        /** The rows alone, with no begin message: a build that configures none. */
        public Rows(List<Row> rows) {
            this(rows, List.of());
        }

        /** No rows: a graph with no {@code @outbox}, or a run with no store. */
        public static Rows empty() {
            return new Rows(List.of(), List.of());
        }

        /** The begin message of one coordinate, empty where the field writes none. */
        public Optional<Begin> beginFor(String typeName, String fieldName) {
            return begins.stream()
                .filter(b -> b.typeName().equals(typeName) && b.fieldName().equals(fieldName))
                .findFirst();
        }

        /** What the store states the field at one coordinate writes around its write. */
        public FieldOutbox at(String typeName, String fieldName) {
            return new FieldOutbox(rowFor(typeName, fieldName), beginFor(typeName, fieldName));
        }

        /** The row for one coordinate, empty when the coordinate carries no {@code @outbox}. */
        public Optional<Row> rowFor(String typeName, String fieldName) {
            return rows.stream()
                .filter(r -> r.typeName().equals(typeName) && r.fieldName().equals(fieldName))
                .findFirst();
        }
    }

    /**
     * Reads every {@code @outbox}-carrying coordinate the store admits, writes and services, with its
     * success and failure messages, and every field's begin message at its own grain.
     */
    public static Rows read(StoreHandle store) {
        var target = target(store).or(() -> routineTarget(store));
        if (target.isEmpty()) {
            // No target row is a configuration the build refused before the generator ran; a run
            // that reaches here with outbox applications and none has no store to read them from.
            return Rows.empty();
        }
        var all = new java.util.ArrayList<Raw>();
        var constructs = ConstructEmission.read(store);
        coordinates(store, target.get()).forEach(r -> all.add(withConstructed(r, constructs)));
        services(store, target.get()).forEach(r -> all.add(withConstructed(r, constructs)));
        var byCoordinate = new java.util.HashMap<String, Raw>();
        var rows = new java.util.ArrayList<Row>();
        for (var raw : all) {
            byCoordinate.put(raw.typeName() + "." + raw.fieldName(), raw);
            var kept = raw.messages().stream().filter(m -> m.outcome() != Outcome.BEGIN).toList();
            if (!kept.isEmpty()) {
                rows.add(new Row(raw.typeName(), raw.fieldName(), raw.producer(), raw.at(), raw.target(), kept,
                    raw.nodeKeys(), raw.errors()));
            }
        }
        rows.sort(java.util.Comparator.comparing(Row::typeName).thenComparing(Row::fieldName));
        return new Rows(rows, begins(store, target.get(), byCoordinate));
    }

    /**
     * A coordinate's messages as the store states them, its begin message among them where it writes an
     * {@code on: BEGIN}: what {@link #read} splits into the field's {@link Row} and its {@link Begin}.
     */
    private record Raw(String typeName, String fieldName, Producer producer, Location at, Destination target,
                       List<Message> messages, java.util.Map<String, NodeKey> nodeKeys,
                       Optional<ErrorSource> errors) {}

    /**
     * {@code row} with what each of its keys reading a constructed field of the claimed error reads:
     * the record the construct on the path's first field builds on every member of the errors field,
     * the store having admitted the key only where that is one type, and of it the whole record or the
     * field the path names next.
     */
    private static Raw withConstructed(Raw row, ConstructEmission constructs) {
        if (row.errors().isEmpty()) {
            return row;
        }
        var member = row.errors().get().memberTypes().getFirst();
        var messages = row.messages().stream().map(m -> new Message(m.ordinal(), m.outcome(), m.writtenIn(),
            m.event(), m.leaves().stream().map(l -> {
                if (l.kind() != LeafKind.ERROR_CONSTRUCT && l.kind() != LeafKind.ERROR_CONSTRUCT_FIELD) {
                    return l;
                }
                int dot = l.path().indexOf('.');
                String field = dot < 0 ? l.path() : l.path().substring(0, dot);
                var type = constructs.constructOf(member + "." + field).orElseThrow(() -> new IllegalStateException(
                    "the store keys $error." + l.path() + " on " + row.typeName() + "." + row.fieldName()
                        + " and states no construct on " + member + "." + field));
                var components = type.fields().stream()
                    .filter(read -> dot < 0 || read.field().equals(l.path().substring(dot + 1)))
                    .map(read -> switch (read) {
                        case ConstructEmission.ComponentRead c -> new ConstructedComponent(c.field(),
                            ProjectionEmitter.componentName(type.component(c.slot())));
                        case ConstructEmission.ForeignNodeIdRead id -> throw new IllegalStateException(
                            "the store keys $error." + l.path() + " on " + row.typeName() + "." + row.fieldName()
                                + " over the foreign node id " + type.name() + "." + id.field()
                                + ", which no text fills");
                    })
                    .toList();
                return l.withConstructed(new Constructed(field, type.name(), components));
            }).toList())).toList();
        return new Raw(row.typeName(), row.fieldName(), row.producer(), row.at(), row.target(), messages,
            row.nodeKeys(), row.errors());
    }

    /**
     * Every field's begin message, one per {@code graphitron_outbox_context} row: the field's own
     * {@code on: BEGIN} message, read with its keys like any message off the field's raw messages in
     * {@code byCoordinate}, or the configured one, whose keys are the graph's payload keys, the common
     * payload's first. A configured begin message reads no argument, so it decodes through no node.
     */
    private static List<Begin> begins(StoreHandle store, Destination target, java.util.Map<String, Raw> byCoordinate) {
        var c = GRAPHITRON_OUTBOX_CONTEXT;
        var a = GRAPHITRON_OUTBOX_CONTEXT_APPLIED;
        var n = GRAPHITRON_OUTBOX_CONTEXT_CONTINUATION;
        var k = GRAPHITRON_OUTBOX_PAYLOAD_KEY;
        var configured = store.dsl()
            .select(k.KEY_NAME, k.PAYLOAD, k.FILL, k.SOURCE_PATH)
            .from(k)
            .where(k.GRAPH_NAME.eq(store.graphName()))
            .orderBy(k.PAYLOAD.desc(), k.POSITION)
            .fetch(l -> new Leaf(l.value1(), "COMMON".equals(l.value2()) ? Origin.COMMON : Origin.MESSAGE,
                "SESSION_MEMBER".equals(l.value3()) ? LeafKind.SESSION : LeafKind.SCOPE, l.value4(),
                null, null, null, List.of(), List.of(), Set.of(), false));
        return store.dsl()
            .select(c.COORDINATE, c.EVENT, c.WRITTEN_IN, a.ORDINAL, n.EVENT)
            .from(c)
            .leftJoin(a).on(a.GRAPH_NAME.eq(c.GRAPH_NAME), a.COORDINATE.eq(c.COORDINATE))
            .leftJoin(n).on(n.GRAPH_NAME.eq(c.GRAPH_NAME), n.COORDINATE.eq(c.COORDINATE))
            .where(c.GRAPH_NAME.eq(store.graphName()))
            .orderBy(c.COORDINATE)
            .fetch(r -> {
                String coordinate = r.value1();
                int dot = coordinate.indexOf('.');
                String typeName = coordinate.substring(0, dot);
                String fieldName = coordinate.substring(dot + 1);
                var continuation = Optional.ofNullable(r.value5());
                if (r.value4() != null) {
                    int ordinal = r.value4();
                    var raw = byCoordinate.get(coordinate);
                    var applied = raw == null ? Optional.<Message>empty()
                        : raw.messages().stream().filter(m -> m.ordinal() == ordinal).findFirst();
                    return new Begin(typeName, fieldName, target, applied.orElseThrow(() -> new IllegalStateException(
                        coordinate + " states an applied begin message at ordinal " + ordinal
                            + " and no message row there")), continuation, raw.nodeKeys());
                }
                return new Begin(typeName, fieldName, target,
                    new Message(0, Outcome.BEGIN, WrittenIn.valueOf(r.value3()), r.value2(), configured),
                    continuation, java.util.Map.of());
            });
    }

    private record RawLeaf(String key, String origin, String kind, String path, String columnSql,
                           String columnJava, String columnType, String nodeType, Integer keyPosition,
                           List<RawStep> steps) {}

    /**
     * The steps of {@code l}'s landing where it is an {@code ARGUMENT} key, from its argument down,
     * nested on the landing's own key; none for every other key, whose landing, where it has one,
     * is no argument.
     */
    private static Field<List<RawStep>> landingSteps(no.sikt.graphitron.model.tables.GraphitronOutboxKey l) {
        var st = GRAPHITRON_OCCURRENCE_ARGUMENT_STEP;
        return multiset(
            select(st.NAME, st.IS_LIST)
                .from(st)
                .where(st.GRAPH_NAME.eq(l.GRAPH_NAME), st.COORDINATE.eq(l.LANDING_COORDINATE),
                    l.FILL.eq("ARGUMENT"))
                .orderBy(st.DEPTH))
            .convertFrom(r -> r.map(Records.mapping(RawStep::new)));
    }

    private record RawMessage(int ordinal, String outcome, String writtenIn, String event, List<RawLeaf> leaves) {}

    /** The field's first {@code @outbox}, where a verdict on its messages is reported. */
    private static Location location(StoreHandle store, String coordinate) {
        var o = GRAPHITRON_OUTBOX_MESSAGE;
        return store.dsl()
            .select(o.SOURCE_NAME, o.SOURCE_LINE, o.SOURCE_COLUMN)
            .from(o)
            .where(o.GRAPH_NAME.eq(store.graphName()), o.COORDINATE.eq(coordinate))
            .orderBy(o.ORDINAL)
            .limit(1)
            .fetchOne(r -> new Location(r.value1(), r.value2(), r.value3()));
    }

    /**
     * The mutation fields a {@code @service} answers that carry an {@code @outbox}: what the store
     * admitted, since a placement it refused stopped the build before the generator ran.
     */
    private static List<Raw> services(StoreHandle store, Destination target) {
        var f = GRAPHITRON_FIELD;
        return store.dsl()
            .select(f.TYPE_NAME, f.FIELD_NAME, f.COORDINATE, serviceMessages(f))
            .from(f)
            .where(f.GRAPH_NAME.eq(store.graphName()), exists(serviceMessage(f)))
            .orderBy(f.TYPE_NAME, f.FIELD_NAME)
            .fetch(r -> {
                List<RawMessage> raw = r.value4();
                var messages = raw.stream().map(m -> message(store, r.value3(), m, true)).toList();
                return new Raw(r.value1(), r.value2(), new Service(), location(store, r.value3()), target,
                    messages, nodeKeys(store, raw), errorSource(store, r.value1(), r.value2(), messages));
            });
    }

    /** An {@code @outbox} of {@code f} whose occurrence a {@code @service} answers and no write is. */
    private static org.jooq.Select<?> serviceMessage(no.sikt.graphitron.model.tables.GraphitronField f) {
        var o = GRAPHITRON_OUTBOX_MESSAGE.as("service_message");
        var op = GRAPHITRON_OCCURRENCE_PRODUCER;
        var w = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
        return selectOne()
            .from(o)
            .join(op).on(op.GRAPH_NAME.eq(o.GRAPH_NAME), op.COORDINATE.eq(o.OCCURRENCE_COORDINATE_REF),
                op.KIND.eq("SERVICE"))
            .where(o.GRAPH_NAME.eq(f.GRAPH_NAME), o.COORDINATE.eq(f.COORDINATE),
                DSL.notExists(selectOne().from(w).where(w.GRAPH_NAME.eq(o.GRAPH_NAME),
                    w.COORDINATE.eq(o.OCCURRENCE_COORDINATE_REF))));
    }

    /** A service field's messages in written order, each with its keys; no written table to join. */
    private static Field<List<RawMessage>> serviceMessages(no.sikt.graphitron.model.tables.GraphitronField f) {
        var o = GRAPHITRON_OUTBOX_MESSAGE.as("message");
        var l = GRAPHITRON_OUTBOX_KEY;
        Field<String> kind = when(l.FILL.eq("RESULT"), concat(inline("RESULT_"), l.READS))
            .when(l.FILL.eq("ERROR").and(l.READS.isNotNull()), concat(inline("ERROR_"), l.READS))
            .when(l.FILL.eq("SESSION_MEMBER"), inline("SESSION"))
            .otherwise(l.FILL);
        Field<String> none = DSL.castNull(String.class);
        return multiset(
            select(o.ORDINAL, o.OUTCOME, o.WRITTEN_IN, o.EVENT, multiset(
                    select(l.KEY_NAME, l.ORIGIN, kind, l.SOURCE_PATH, none, none, none, l.NODE_TYPE_NAME,
                            l.KEY_POSITION, landingSteps(l))
                        .from(l)
                        .where(l.GRAPH_NAME.eq(o.GRAPH_NAME), l.COORDINATE.eq(o.COORDINATE),
                            l.ORDINAL.eq(o.ORDINAL))
                        .orderBy(l.ORIGIN, l.POSITION))
                    .convertFrom(rs -> rs.map(Records.mapping(RawLeaf::new))))
                .from(o)
                .where(o.GRAPH_NAME.eq(f.GRAPH_NAME), o.COORDINATE.eq(f.COORDINATE))
                .orderBy(o.ORDINAL))
            .convertFrom(rs -> rs.map(Records.mapping(RawMessage::new)));
    }

    /**
     * The methods a key read off a service's returned value calls, outermost first: each step of its
     * path that reads a member, by the member its value binding names, or for the record a node id is
     * encoded from, by the member its producer's keys are read through. A step the value passes through
     * calls nothing, and a node id's own last step is the encoding, not a call, as is a key column
     * named past it, which names no step.
     */
    private static List<Accessor> accessors(StoreHandle store, String coordinate, int ordinal, String key,
                                            boolean nodeId, boolean keyColumn) {
        var st = GRAPHITRON_ARGMAPPING_STEP;
        var oc = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var v = GRAPHITRON_OCCURRENCE_BINDING_VALUE;
        var ka = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_ACCESSOR;
        var cs = CODE_READ_SLOT;
        var method = DSL.coalesce(v.SLOT_METHOD_NAME, ka.SLOT_METHOD_NAME);
        return store.dsl()
            .selectDistinct(st.CONSUMED, method, cs.SLOT_TYPE)
            .from(st)
            .join(oc).on(oc.GRAPH_NAME.eq(st.GRAPH_NAME), oc.COORDINATE.eq(st.STEP_COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(oc.GRAPH_NAME), f.COORDINATE.eq(oc.ELEMENT_COORDINATE))
            .leftJoin(v).on(v.GRAPH_NAME.eq(st.GRAPH_NAME), v.COORDINATE.eq(st.STEP_COORDINATE))
            .leftJoin(ka).on(ka.GRAPH_NAME.eq(st.GRAPH_NAME), ka.COORDINATE.eq(st.STEP_COORDINATE))
            .leftJoin(cs).on(cs.SOURCE_NAME.eq(v.SLOT_SOURCE_NAME), cs.CLASS_NAME.eq(v.SLOT_CLASS_NAME),
                cs.METHOD_NAME.eq(v.SLOT_METHOD_NAME), cs.DESCRIPTOR.eq(v.SLOT_DESCRIPTOR))
            .where(st.GRAPH_NAME.eq(store.graphName()), st.DIRECTIVE_NAME.eq("outbox"),
                st.COORDINATE.eq(coordinate), st.ORDINAL.eq(ordinal), st.TARGET_KIND.eq("NAME"), st.TARGET_NAME.eq(key),
                nodeId ? st.CONSUMED.lt(keyColumn ? st.SEGMENTS.minus(1) : st.SEGMENTS) : DSL.noCondition())
            .orderBy(st.CONSUMED)
            .fetch(r -> r.value2() == null ? null : new Accessor(r.value2(), r.value3()))
            .stream().filter(Objects::nonNull).toList();
    }

    private static List<Raw> coordinates(StoreHandle store, Destination target) {
        var w = GRAPHITRON_PRODUCER_WRITE;
        var o = GRAPHITRON_OUTBOX_MESSAGE.as("outbox_message");
        var wt = SQL_TABLE.as("written_table");
        var ws = SQL_SCHEMA.as("written_schema");
        return store.dsl()
            .select(w.TYPE_NAME, w.FIELD_NAME, w.KIND, wt.TABLE_NAME, wt.JOOQ_NAME, wt.CLASS_FQN,
                ws.TABLES_CLASS_FQN, messages(w))
            .from(w)
            .join(wt).on(wt.SOURCE_NAME.eq(w.TABLE_SOURCE_NAME), wt.TABLE_SCHEMA.eq(w.TABLE_SCHEMA),
                wt.TABLE_NAME.eq(w.TABLE_NAME))
            .join(ws).on(ws.SOURCE_NAME.eq(wt.SOURCE_NAME), ws.TABLE_SCHEMA.eq(wt.TABLE_SCHEMA))
            .where(w.GRAPH_NAME.eq(store.graphName()),
                exists(selectOne().from(o).where(o.GRAPH_NAME.eq(w.GRAPH_NAME),
                    o.COORDINATE.eq(concat(w.TYPE_NAME, inline("."), w.FIELD_NAME)))))
            .orderBy(w.TYPE_NAME, w.FIELD_NAME)
            .fetch(r -> {
                var table = new Table(r.value4(), r.value5(), r.value6(), r.value7());
                List<RawMessage> raw = r.value8();
                String coordinate = r.value1() + "." + r.value2();
                var messages = raw.stream().map(m -> message(store, coordinate, m, false)).toList();
                return new Raw(r.value1(), r.value2(), new Write(WriteKind.valueOf(r.value3()), table),
                    location(store, coordinate), target, messages, nodeKeys(store, raw),
                    errorSource(store, r.value1(), r.value2(), messages));
            });
    }

    private static Message message(StoreHandle store, String coordinate, RawMessage m, boolean service) {
        return new Message(m.ordinal(), Outcome.valueOf(m.outcome()), WrittenIn.valueOf(m.writtenIn()), m.event(), m.leaves().stream()
            .map(l -> {
                var kind = LeafKind.valueOf(l.kind());
                boolean readsValue = service && (kind == LeafKind.RESULT_MEMBER || kind == LeafKind.RESULT_NODE_ID);
                return new Leaf(l.key(), Origin.valueOf(l.origin()), kind, l.path(),
                    l.columnSql() == null ? null
                        : new Column(l.columnSql(), l.columnJava(), l.columnType()),
                    l.nodeType(),
                    l.keyPosition(),
                    readsValue
                        ? accessors(store, coordinate, m.ordinal(), l.key(), kind == LeafKind.RESULT_NODE_ID,
                            l.keyPosition() != null)
                        : List.of(),
                    l.steps().stream().map(RawStep::name).toList(),
                    java.util.stream.IntStream.range(0, l.steps().size() - 1)
                        .filter(i -> l.steps().get(i).isList()).boxed()
                        .collect(java.util.stream.Collectors.toSet()),
                    !l.steps().isEmpty() && l.steps().getLast().isList());
            })
            .toList());
    }

    /**
     * The errors field of the type {@code typeName.fieldName} returns, which a failed call's
     * {@code $error} keys are read from, or empty where the field has no {@code ERROR} message or
     * returns no type with an errors field. The members are the container's, in their declared
     * order, or the container alone where it is one {@code @error} type.
     */
    private static Optional<ErrorSource> errorSource(StoreHandle store, String typeName, String fieldName,
                                                     List<Message> messages) {
        if (messages.stream().noneMatch(m -> m.outcome() == Outcome.ERROR)) {
            return Optional.empty();
        }
        var po = GRAPHITRON_PRODUCER_OUTCOME;
        var ef = GRAPHITRON_ERRORS_FIELD;
        var container = store.dsl()
            .select(ef.CONTAINER_NAME)
            .from(po)
            .join(ef).on(ef.GRAPH_NAME.eq(po.GRAPH_NAME), ef.TYPE_NAME.eq(po.OUTCOME_TYPE_NAME),
                ef.FIELD_NAME.eq(po.ERRORS_FIELD_NAME))
            .where(po.GRAPH_NAME.eq(store.graphName()), po.TYPE_NAME.eq(typeName), po.FIELD_NAME.eq(fieldName))
            .fetchOptional(ef.CONTAINER_NAME);
        if (container.isEmpty()) {
            return Optional.empty();
        }
        var tm = GRAPHITRON_TYPE_MEMBER;
        var members = store.dsl()
            .select(tm.MEMBER_TYPE_NAME)
            .from(tm)
            .where(tm.GRAPH_NAME.eq(store.graphName()), tm.CONTAINER_NAME.eq(container.get()))
            .orderBy(tm.POSITION, tm.MEMBER_TYPE_NAME)
            .fetch(tm.MEMBER_TYPE_NAME);
        return Optional.of(members.isEmpty()
            ? new ErrorSource(container.get(), false, List.of(container.get()))
            : new ErrorSource(container.get(), true, members));
    }

    /**
     * The table, type id and key columns of every node type a leaf encodes or decodes, the columns in
     * key order.
     */
    private static java.util.Map<String, NodeKey> nodeKeys(StoreHandle store, List<RawMessage> messages) {
        var types = messages.stream()
            .flatMap(m -> m.leaves().stream())
            .map(RawLeaf::nodeType)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
        var out = new java.util.LinkedHashMap<String, NodeKey>();
        var k = GRAPHITRON_NODE_KEYCOLUMN;
        var c = SQL_COLUMN;
        var t = SQL_TABLE.as("node_table");
        var s = SQL_SCHEMA.as("node_schema");
        var n = GRAPHITRON_NODE;
        for (var type : types) {
            var rows = store.dsl()
                .select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE,
                    t.TABLE_NAME, t.JOOQ_NAME, t.CLASS_FQN, s.TABLES_CLASS_FQN, n.TYPE_ID)
                .from(k)
                .join(n).on(n.GRAPH_NAME.eq(k.GRAPH_NAME), n.TYPE_NAME.eq(k.TYPE_NAME))
                .join(c).on(c.SOURCE_NAME.eq(k.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(k.TABLE_SCHEMA),
                    c.TABLE_NAME.eq(k.TABLE_NAME), c.COLUMN_NAME.eq(k.COLUMN_NAME))
                .join(t).on(t.SOURCE_NAME.eq(k.TABLE_SOURCE_NAME), t.TABLE_SCHEMA.eq(k.TABLE_SCHEMA),
                    t.TABLE_NAME.eq(k.TABLE_NAME))
                .join(s).on(s.SOURCE_NAME.eq(t.SOURCE_NAME), s.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
                .where(k.GRAPH_NAME.eq(store.graphName()), k.TYPE_NAME.eq(type))
                .orderBy(k.POSITION)
                .fetch();
            if (rows.isEmpty()) {
                // A node a @construct builds has no key column: its id decodes through its slots.
                var nc = GRAPHITRON_NODE_CONSTRUCTED;
                store.dsl()
                    .select(n.TYPE_ID)
                    .from(nc)
                    .join(n).on(n.GRAPH_NAME.eq(nc.GRAPH_NAME), n.TYPE_NAME.eq(nc.TYPE_NAME))
                    .where(nc.GRAPH_NAME.eq(store.graphName()), nc.TYPE_NAME.eq(type))
                    .fetchOptional(n.TYPE_ID)
                    .ifPresent(typeId -> out.put(type, NodeKey.constructed(typeId)));
                continue;
            }
            var first = rows.getFirst();
            out.put(type, new NodeKey(
                new Table(first.value4(), first.value5(), first.value6(), first.value7()), first.value8(),
                rows.map(r -> new Column(r.value1(), r.value2(), r.value3()))));
        }
        return out;
    }

    /** The field's messages in written order, each with its leaves. */
    private static Field<List<RawMessage>> messages(
            no.sikt.graphitron.model.tables.GraphitronProducerWrite w) {
        // Each message at the field, with the event it is published under.
        var o = GRAPHITRON_OUTBOX_MESSAGE.as("message");
        return multiset(
            select(o.ORDINAL, o.OUTCOME, o.WRITTEN_IN, o.EVENT, leaves(o, w))
                .from(o)
                .where(o.GRAPH_NAME.eq(w.GRAPH_NAME),
                    o.COORDINATE.eq(concat(w.TYPE_NAME, inline("."), w.FIELD_NAME)))
                .orderBy(o.ORDINAL))
            .convertFrom(r -> r.map(Records.mapping(RawMessage::new)));
    }

    /**
     * A message's leaves, the common payload's first and each in its written order. A
     * {@code RESULT_COLUMN} reads a column of the written table, so its catalog name comes off a
     * join to it.
     */
    private static Field<List<RawLeaf>> leaves(
            no.sikt.graphitron.model.tables.GraphitronOutboxMessage o,
            no.sikt.graphitron.model.tables.GraphitronProducerWrite w) {
        var l = GRAPHITRON_OUTBOX_KEY;
        var rc = SQL_COLUMN.as("result_column");
        // What fills the key, in the emitter's terms: a result key by what it reads of the result.
        Field<String> kind = when(l.FILL.eq("RESULT"), concat(inline("RESULT_"), l.READS))
            .when(l.FILL.eq("ERROR").and(l.READS.isNotNull()), concat(inline("ERROR_"), l.READS))
            .when(l.FILL.eq("SESSION_MEMBER"), inline("SESSION"))
            .otherwise(l.FILL);
        return multiset(
            select(l.KEY_NAME, l.ORIGIN, kind, l.SOURCE_PATH, rc.COLUMN_NAME, rc.JOOQ_NAME,
                    rc.BINDING_TYPE, l.NODE_TYPE_NAME, l.KEY_POSITION, landingSteps(l))
                .from(l)
                .leftJoin(rc).on(rc.SOURCE_NAME.eq(w.TABLE_SOURCE_NAME),
                    rc.TABLE_SCHEMA.eq(w.TABLE_SCHEMA), rc.TABLE_NAME.eq(w.TABLE_NAME),
                    rc.COLUMN_NAME.eq(l.COLUMN_NAME))
                .where(l.GRAPH_NAME.eq(o.GRAPH_NAME), l.COORDINATE.eq(o.COORDINATE),
                    l.ORDINAL.eq(o.ORDINAL))
                .orderBy(l.ORIGIN, l.POSITION))
            .convertFrom(r -> r.map(Records.mapping(RawLeaf::new)));
    }

    /** The graph's resolved outbox target, or empty where the configuration resolved to none. */
    private static Optional<Destination> target(StoreHandle store) {
        var t = GRAPHITRON_OUTBOX_TARGET;
        var tt = SQL_TABLE.as("target_table");
        var ts = SQL_SCHEMA.as("target_schema");
        var tc = SQL_COLUMN.as("type_col");
        var pc = SQL_COLUMN.as("payload_col");
        return store.dsl()
            .select(tt.TABLE_NAME, tt.JOOQ_NAME, tt.CLASS_FQN, ts.TABLES_CLASS_FQN,
                tc.COLUMN_NAME, tc.JOOQ_NAME, tc.BINDING_TYPE,
                pc.COLUMN_NAME, pc.JOOQ_NAME, pc.BINDING_TYPE, t.PAYLOAD_KIND)
            .from(t)
            .join(tt).on(tt.SOURCE_NAME.eq(t.TABLE_SOURCE_NAME), tt.TABLE_SCHEMA.eq(t.TABLE_SCHEMA),
                tt.TABLE_NAME.eq(t.TABLE_NAME))
            .join(ts).on(ts.SOURCE_NAME.eq(tt.SOURCE_NAME), ts.TABLE_SCHEMA.eq(tt.TABLE_SCHEMA))
            .join(tc).on(tc.SOURCE_NAME.eq(tt.SOURCE_NAME), tc.TABLE_SCHEMA.eq(tt.TABLE_SCHEMA),
                tc.TABLE_NAME.eq(tt.TABLE_NAME), tc.COLUMN_NAME.eq(t.TYPE_COLUMN))
            .join(pc).on(pc.SOURCE_NAME.eq(tt.SOURCE_NAME), pc.TABLE_SCHEMA.eq(tt.TABLE_SCHEMA),
                pc.TABLE_NAME.eq(tt.TABLE_NAME), pc.COLUMN_NAME.eq(t.PAYLOAD_COLUMN))
            .where(t.GRAPH_NAME.eq(store.graphName()))
            .fetchOptional(r -> (Destination) new Target(
                new Table(r.value1(), r.value2(), r.value3(), r.value4()),
                new Column(r.value5(), r.value6(), r.value7()),
                new Column(r.value8(), r.value9(), r.value10()),
                PayloadKind.valueOf(r.value11())));
    }

    /** The graph's resolved outbox routine, or empty where the configuration resolved to none. */
    private static Optional<Destination> routineTarget(StoreHandle store) {
        var t = GRAPHITRON_OUTBOX_ROUTINE_TARGET;
        var r = SQL_ROUTINE;
        var p = SQL_ROUTINE_PARAMETER.as("payload_parameter");
        return store.dsl()
            .select(r.ROUTINES_CLASS_FQN, r.ROUTINES_METHOD_NAME, t.TYPE_POSITION,
                t.PAYLOAD_POSITION, p.BINDING_TYPE, t.PAYLOAD_KIND,
                DSL.field(DSL.selectCount().from(SQL_ROUTINE_PARAMETER)
                    .where(SQL_ROUTINE_PARAMETER.SOURCE_NAME.eq(r.SOURCE_NAME),
                        SQL_ROUTINE_PARAMETER.TABLE_SCHEMA.eq(r.TABLE_SCHEMA),
                        SQL_ROUTINE_PARAMETER.ROUTINE_NAME.eq(r.ROUTINE_NAME))))
            .from(t)
            .join(r).on(r.SOURCE_NAME.eq(t.ROUTINE_SOURCE_NAME), r.TABLE_SCHEMA.eq(t.ROUTINE_SCHEMA),
                r.ROUTINE_NAME.eq(t.ROUTINE_NAME))
            .join(p).on(p.SOURCE_NAME.eq(r.SOURCE_NAME), p.TABLE_SCHEMA.eq(r.TABLE_SCHEMA),
                p.ROUTINE_NAME.eq(r.ROUTINE_NAME), p.POSITION.eq(t.PAYLOAD_POSITION))
            .where(t.GRAPH_NAME.eq(store.graphName()))
            .fetchOptional(row -> (Destination) new RoutineTarget(row.value1(), row.value2(),
                row.value7(), row.value3(), row.value4(), row.value5(),
                PayloadKind.valueOf(row.value6())));
    }
}
