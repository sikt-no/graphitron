package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;
import org.jooq.impl.DSL;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_DATABASE_HANDLER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_GENERIC_HANDLER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_HANDLER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ERRORS_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_POLY_MEMBER;

/**
 * {@link ErrorMappingsEmitter}'s query: what the dispatch tables are made of, as the store states it.
 *
 * <ul>
 *   <li>Every {@code @error} type of the graph, whether a channel lists it or not, with its handlers
 *       in {@code handlers:} order and their content, read off {@code graphitron_ast_error_handler_entry}
 *       and its two content subtypes through the type's {@code @error} application. A
 *       {@code VALIDATION} handler is the bare fact that the type has one.</li>
 *   <li>Every outcome type, with the container its errors field lists and that container's
 *       {@code @error} members in match order ({@code graphitron_errors_field} over
 *       {@code graphql_poly_member}); an errors field whose element is one {@code @error} type has
 *       that type as its container and its one member.</li>
 *   <li>Every union or interface whose members are all {@code @error} types, with its members,
 *       whether or not an errors field lists it: the containers the schema class gives a type choice
 *       as their resolver.</li>
 * </ul>
 *
 * <p>Members are ordered as dispatch walks them: a union's by its declared position, an interface's
 * by name. {@code graphql_poly_member.position} on an interface's row is the interface's place in the
 * implementing type's list, which orders nothing here.
 *
 * <p>The store holds a handler's arguments as written, and the walk reads a blank one as absent; so
 * does this query, as it maps its rows ({@link #text}), so a blank {@code description:} answers the
 * exception's own message as the walk's model says it does.
 *
 * <p>Cost: three statements, one row per handler, per channel member and per container member.
 */
public final class ErrorMappingsQuery {

    private ErrorMappingsQuery() {}

    /** One handler of an {@code @error} type, at its position in {@code handlers:}. */
    public sealed interface Handler {
        /** The SDL name of the {@code @error} type that declares it. */
        String errorType();

        /** Its index in the type's {@code handlers:} list, from 0. */
        int position();
    }

    /** A {@code GENERIC} handler: the class it names, and its {@code matches:} and {@code description:}, or null. */
    public record GenericHandler(String errorType, int position, String className, String matches,
                          String description) implements Handler {
        public GenericHandler {
            Objects.requireNonNull(errorType, "errorType");
        }
    }

    /** A {@code DATABASE} handler: its {@code sqlState:}, {@code code:}, {@code matches:} and {@code description:}, or null. */
    public record DatabaseHandler(String errorType, int position, String sqlState, String code, String matches,
                           String description) implements Handler {
        public DatabaseHandler {
            Objects.requireNonNull(errorType, "errorType");
        }
    }

    /** A {@code VALIDATION} handler, which carries nothing but its kind. */
    public record ValidationHandler(String errorType, int position) implements Handler {
        public ValidationHandler {
            Objects.requireNonNull(errorType, "errorType");
        }
    }

    /** One {@code @error} type and its handlers in array order. */
    public record ErrorType(String name, List<Handler> handlers) {
        public ErrorType {
            Objects.requireNonNull(name, "name");
            handlers = List.copyOf(handlers);
        }

        /** Whether one of its handlers is {@code VALIDATION}. */
        public boolean validates() {
            return handlers.stream().anyMatch(h -> h instanceof ValidationHandler);
        }
    }

    /** One outcome type's channel: the container its errors field lists, and its members in match order. */
    public record Channel(String outcome, String container, List<String> members) {
        public Channel {
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(container, "container");
            members = List.copyOf(members);
        }
    }

    /** A union or interface whose members are all {@code @error} types, with its members in match order. */
    public record Container(String name, List<String> members) {
        public Container {
            Objects.requireNonNull(name, "name");
            members = List.copyOf(members);
        }
    }

    /**
     * The three answers, each sorted by name, so the class is emitted in one order whatever order
     * the rows were read in.
     */
    public record Rows(Map<String, ErrorType> errorTypes, List<Channel> channels, List<Container> containers) {
        public Rows {
            errorTypes = Collections.unmodifiableSortedMap(new TreeMap<>(errorTypes));
            channels = channels.stream().sorted(java.util.Comparator.comparing(Channel::outcome)).toList();
            containers = containers.stream().sorted(java.util.Comparator.comparing(Container::name)).toList();
        }

        /** No store: a run without one emits the class with no tables. */
        public static Rows empty() {
            return new Rows(Map.of(), List.of(), List.of());
        }

        /** The names of {@link #containers}. */
        public Set<String> containerNames() {
            var names = new TreeSet<String>();
            containers.forEach(c -> names.add(c.name()));
            return Collections.unmodifiableSet(names);
        }
    }

    public static Rows read(StoreHandle store) {
        return new Rows(errorTypes(store), channels(store), containers(store));
    }

    private static Map<String, ErrorType> errorTypes(StoreHandle store) {
        var da = GRAPHQL_DIRECTIVE_APPLICATION;
        var h = GRAPHITRON_AST_ERROR_HANDLER_ENTRY;
        var g = GRAPHITRON_AST_ERROR_GENERIC_HANDLER_ENTRY;
        var d = GRAPHITRON_AST_ERROR_DATABASE_HANDLER_ENTRY;
        var handlers = new LinkedHashMap<String, List<Handler>>();
        store.dsl()
            .select(da.COORDINATE, h.POSITION, h.HANDLER,
                g.CLASS_NAME, g.MATCHES, g.DESCRIPTION,
                d.SQL_STATE, d.CODE, d.MATCHES, d.DESCRIPTION)
            .from(da)
            // Left join: an @error application with no handler row is still an @error type.
            .leftJoin(h).on(h.GRAPH_NAME.eq(da.GRAPH_NAME), h.SOURCE_NAME.eq(da.SOURCE_NAME),
                h.APPLICATION_LINE.eq(da.SOURCE_LINE), h.APPLICATION_COLUMN.eq(da.SOURCE_COLUMN))
            .leftJoin(g).on(g.GRAPH_NAME.eq(h.GRAPH_NAME), g.SOURCE_NAME.eq(h.SOURCE_NAME),
                g.SOURCE_LINE.eq(h.SOURCE_LINE), g.SOURCE_COLUMN.eq(h.SOURCE_COLUMN))
            .leftJoin(d).on(d.GRAPH_NAME.eq(h.GRAPH_NAME), d.SOURCE_NAME.eq(h.SOURCE_NAME),
                d.SOURCE_LINE.eq(h.SOURCE_LINE), d.SOURCE_COLUMN.eq(h.SOURCE_COLUMN))
            .where(da.GRAPH_NAME.eq(store.graphName()), da.DIRECTIVE_NAME.eq("error"))
            .orderBy(da.COORDINATE, h.POSITION)
            .forEach(r -> {
                var type = r.get(da.COORDINATE);
                var list = handlers.computeIfAbsent(type, ignored -> new ArrayList<>());
                var kind = r.get(h.HANDLER);
                if (kind == null) return;
                int position = r.get(h.POSITION);
                list.add(switch (kind) {
                    case "GENERIC" -> new GenericHandler(type, position, text(r.get(g.CLASS_NAME)),
                        text(r.get(g.MATCHES)), text(r.get(g.DESCRIPTION)));
                    case "DATABASE" -> new DatabaseHandler(type, position, text(r.get(d.SQL_STATE)),
                        text(r.get(d.CODE)), text(r.get(d.MATCHES)), text(r.get(d.DESCRIPTION)));
                    case "VALIDATION" -> new ValidationHandler(type, position);
                    default -> throw new IllegalStateException("ErrorMappings: the store states handler kind '"
                        + kind + "' on @error type '" + type + "', which graphitron_ast_error_handler_entry's"
                        + " CHECK admits no row of");
                });
            });
        var types = new LinkedHashMap<String, ErrorType>();
        handlers.forEach((type, list) -> types.put(type, new ErrorType(type, list)));
        return types;
    }

    private static List<Channel> channels(StoreHandle store) {
        var e = GRAPHITRON_ERRORS_FIELD;
        var m = GRAPHQL_POLY_MEMBER;
        var containers = new LinkedHashMap<String, String>();
        var members = new LinkedHashMap<String, List<String>>();
        // Left join: a single @error element is no container, so it stands for itself.
        var member = DSL.coalesce(m.MEMBER_TYPE_NAME, e.CONTAINER_NAME);
        store.dsl()
            .select(e.TYPE_NAME, e.CONTAINER_NAME, member)
            .from(e)
            .leftJoin(m).on(m.GRAPH_NAME.eq(e.GRAPH_NAME), m.CONTAINER_NAME.eq(e.CONTAINER_NAME))
            .where(e.GRAPH_NAME.eq(store.graphName()))
            .orderBy(e.TYPE_NAME, matchOrder(m), member)
            .forEach(r -> {
                containers.putIfAbsent(r.value1(), r.value2());
                members.computeIfAbsent(r.value1(), ignored -> new ArrayList<>()).add(r.value3());
            });
        var channels = new ArrayList<Channel>();
        containers.forEach((outcome, container) -> channels.add(new Channel(outcome, container, members.get(outcome))));
        return channels;
    }

    private static List<Container> containers(StoreHandle store) {
        var m = GRAPHQL_POLY_MEMBER;
        var other = GRAPHQL_POLY_MEMBER.as("other");
        var da = GRAPHQL_DIRECTIVE_APPLICATION;
        var members = new LinkedHashMap<String, List<String>>();
        store.dsl()
            .select(m.CONTAINER_NAME, m.MEMBER_TYPE_NAME)
            .from(m)
            .where(m.GRAPH_NAME.eq(store.graphName()))
            .andNotExists(DSL.selectOne()
                .from(other)
                .where(other.GRAPH_NAME.eq(m.GRAPH_NAME), other.CONTAINER_NAME.eq(m.CONTAINER_NAME))
                .andNotExists(DSL.selectOne()
                    .from(da)
                    .where(da.GRAPH_NAME.eq(other.GRAPH_NAME), da.COORDINATE.eq(other.MEMBER_TYPE_NAME),
                        da.DIRECTIVE_NAME.eq("error"))))
            .orderBy(m.CONTAINER_NAME, matchOrder(m), m.MEMBER_TYPE_NAME)
            .forEach(r -> members.computeIfAbsent(r.value1(), ignored -> new ArrayList<>()).add(r.value2()));
        var containers = new ArrayList<Container>();
        members.forEach((name, list) -> containers.add(new Container(name, list)));
        return containers;
    }

    /** A union's members by declared position; an interface's by name, which the next sort key gives. */
    private static org.jooq.Field<Integer> matchOrder(no.sikt.graphitron.model.tables.GraphqlPolyMember m) {
        return DSL.when(m.CONTAINER_KIND.eq("UNION"), m.POSITION).otherwise(DSL.inline(0));
    }

    /** A handler argument as the walk reads it: stripped, and absent when blank. */
    private static String text(String written) {
        if (written == null) return null;
        var stripped = written.strip();
        return stripped.isEmpty() ? null : stripped;
    }
}
