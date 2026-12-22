package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.read.StoreHandle;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ISSUE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_SCALAR_TYPE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_VOUCHER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_SCALAR_CLASS;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_SCALAR_ENUM_LITERAL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_VOUCHED_FOR;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.inline;

/**
 * {@link VoucherIssueEmitter}'s query, and the projection's: every voucher field an {@code @issue}
 * mints that the store admits, with its scope and lifetime, the table its row is read from, and each value its voucher
 * carries: the vouched-for field it is named after, the column it is read from and the scalar constant
 * that serializes it.
 *
 * <p>Two statements at two grains: the minted voucher fields, and the components. Nothing here decides
 * anything: a component is a vouched-for row of the voucher stage, its column the field's occurrence
 * column at the issuing table and its scalar the field's named type, and a graph with any refused
 * part never reaches an emitter. The scalar constant is
 * a built-in's on {@code graphql.Scalars}, the one a scalar's {@code @scalarType} names, or for a
 * scalar Graphitron generates {@code graphql.Scalars.GraphQLString}, a generated scalar being a
 * string on the wire; the three ways a scalar is bound.
 *
 * <p>Cost: the population is the graph's issuing types and their vouched-for fields, small by
 * construction.
 */
public final class VoucherIssueQuery {

    private VoucherIssueQuery() {}

    /** The {@code graphql.Scalars} constant of each built-in scalar, the one table of them here. */
    private static final Map<String, String> BUILT_IN_CONSTANTS = Map.of(
        "ID", "GraphQLID", "String", "GraphQLString", "Int", "GraphQLInt",
        "Float", "GraphQLFloat", "Boolean", "GraphQLBoolean");

    /** The table an issuing row is read from, as the generated catalog names it. */
    public record Table(String constantsClassName, String javaFieldName) {
        public Table {
            Objects.requireNonNull(constantsClassName, "constantsClassName");
            Objects.requireNonNull(javaFieldName, "javaFieldName");
        }
    }

    /**
     * The constant a component's value is serialized by: {@code ownerClassName} is a binary class
     * name, {@code fieldName} the {@code public static GraphQLScalarType} on it.
     */
    public record ScalarConstant(String ownerClassName, String fieldName) {
        public ScalarConstant {
            Objects.requireNonNull(ownerClassName, "ownerClassName");
            Objects.requireNonNull(fieldName, "fieldName");
        }
    }

    /**
     * One value a voucher vouches for: the vouched-for field's name, its column and its scalar, and
     * whether the value is read as its database literal ({@code graphitron_scalar_enum_literal} holds
     * the scalar and the column's enum class), as the field itself answers it.
     */
    public record Component(String fieldName, ColumnRef column, ScalarConstant scalar, boolean literal) {
        public Component {
            Objects.requireNonNull(fieldName, "fieldName");
            Objects.requireNonNull(column, "column");
            Objects.requireNonNull(scalar, "scalar");
        }
    }

    /** One minted voucher field of an issuing type: its type and name, scope and lifetime, table, and components in vouchesFor order. */
    public record Issue(String typeName, String fieldName, String scope, Duration ttl, Table table,
                        List<Component> components) {
        public Issue {
            Objects.requireNonNull(typeName, "typeName");
            Objects.requireNonNull(fieldName, "fieldName");
            Objects.requireNonNull(scope, "scope");
            Objects.requireNonNull(ttl, "ttl");
            Objects.requireNonNull(table, "table");
            components = List.copyOf(components);
        }

        /** The field's coordinate, {@code Type.field}. */
        public String coordinate() {
            return typeName + "." + fieldName;
        }

        /** The columns the row must carry for the voucher to be signed, in component order. */
        public List<ColumnRef> columns() {
            return components.stream().map(Component::column).toList();
        }
    }

    /** The issuing types' voucher fields, by coordinate. */
    public record Rows(Map<String, Issue> byCoordinate) {
        public Rows {
            byCoordinate = Map.copyOf(byCoordinate);
        }

        public static Rows empty() {
            return new Rows(Map.of());
        }

        public Optional<Issue> issue(String coordinate) {
            return Optional.ofNullable(byCoordinate.get(coordinate));
        }
    }

    public static Rows read(StoreHandle store) {
        var v = GRAPHITRON_VOUCHER_FIELD;
        var e = GRAPHITRON_AST_ISSUE_ENTRY;
        var m = GRAPHITRON_AST_VOUCHER_ENTRY;
        var dsl = store.dsl();
        var issues = dsl.select(v.TYPE_NAME, v.FIELD_NAME, v.COORDINATE, m.SCOPE, e.TTL)
            .from(v)
            .join(e).on(e.GRAPH_NAME.eq(v.GRAPH_NAME), e.SOURCE_NAME.eq(v.SOURCE_NAME),
                e.SOURCE_LINE.eq(v.SOURCE_LINE), e.SOURCE_COLUMN.eq(v.SOURCE_COLUMN))
            .join(m).on(m.GRAPH_NAME.eq(e.GRAPH_NAME), m.SOURCE_NAME.eq(e.SOURCE_NAME),
                m.SOURCE_LINE.eq(e.SOURCE_LINE), m.SOURCE_COLUMN.eq(e.SOURCE_COLUMN))
            .where(v.GRAPH_NAME.eq(store.graphName()), v.ROLE.eq("ISSUE"))
            .orderBy(v.COORDINATE)
            .fetch();

        var c = GRAPHITRON_VOUCHER_VOUCHED_FOR;
        var f = GRAPHITRON_FIELD;
        var tt = GRAPHITRON_TABLETYPE;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var col = SQL_COLUMN;
        var t = SQL_TABLE;
        var s = SQL_SCHEMA;
        var sd = GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.as("sd");
        var se = GRAPHITRON_AST_SCALAR_TYPE_ENTRY;
        var gs = GRAPHITRON_SCALAR_CLASS.as("gs");
        var el = GRAPHITRON_SCALAR_ENUM_LITERAL;
        var components = dsl.select(c.TYPE_NAME, v.COORDINATE, c.FIELD_NAME, col.COLUMN_NAME, col.JOOQ_NAME,
                col.BINDING_TYPE, col.DATABASE_TYPE, t.JOOQ_NAME, s.TABLES_CLASS_FQN, f.NAMED_TYPE,
                se.SCALAR_REF_CLASS_PART, se.SCALAR_REF_FIELD_PART, gs.TYPE_NAME, el.TYPE_NAME)
            .from(c)
            // An @issue's vouched-for fields alone: the relation holds an @accept's too.
            .join(e).on(e.GRAPH_NAME.eq(c.GRAPH_NAME), e.SOURCE_NAME.eq(c.SOURCE_NAME),
                e.SOURCE_LINE.eq(c.SOURCE_LINE), e.SOURCE_COLUMN.eq(c.SOURCE_COLUMN))
            .join(v).on(v.GRAPH_NAME.eq(c.GRAPH_NAME), v.TYPE_NAME.eq(c.TYPE_NAME), v.ROLE.eq("ISSUE"))
            .join(f).on(f.GRAPH_NAME.eq(c.GRAPH_NAME), f.TYPE_NAME.eq(c.TYPE_NAME), f.FIELD_NAME.eq(c.FIELD_NAME))
            .join(tt).on(tt.GRAPH_NAME.eq(c.GRAPH_NAME), tt.TYPE_NAME.eq(c.TYPE_NAME))
            .join(oc).on(oc.GRAPH_NAME.eq(f.GRAPH_NAME), oc.COORDINATE.eq(f.COORDINATE),
                oc.BOUND.eq(tt.TABLE_SCHEMA.concat(inline(".")).concat(tt.TABLE_NAME)))
            .join(col).on(col.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), col.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                col.TABLE_NAME.eq(oc.TABLE_NAME), col.COLUMN_NAME.eq(oc.COLUMN_NAME))
            .join(t).on(t.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), t.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                t.TABLE_NAME.eq(oc.TABLE_NAME))
            .join(s).on(s.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), s.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA))
            .leftJoin(sd).on(sd.GRAPH_NAME.eq(f.GRAPH_NAME), sd.COORDINATE.eq(f.NAMED_TYPE),
                sd.DIRECTIVE_NAME.eq("scalarType"))
            .leftJoin(se).on(se.GRAPH_NAME.eq(sd.GRAPH_NAME), se.SOURCE_NAME.eq(sd.SOURCE_NAME),
                se.SOURCE_LINE.eq(sd.SOURCE_LINE), se.SOURCE_COLUMN.eq(sd.SOURCE_COLUMN))
            .leftJoin(gs).on(gs.GRAPH_NAME.eq(f.GRAPH_NAME), gs.TYPE_NAME.eq(f.NAMED_TYPE),
                gs.SOURCE.eq("GENERATED"))
            // The field answers the column's generated enum as its database literal, so the voucher does.
            .leftJoin(el).on(el.GRAPH_NAME.eq(f.GRAPH_NAME), el.TYPE_NAME.eq(f.NAMED_TYPE),
                el.SOURCE_NAME.eq(col.SOURCE_NAME), el.CLASS_FQN.eq(col.BINDING_TYPE))
            .where(c.GRAPH_NAME.eq(store.graphName()))
            .orderBy(c.TYPE_NAME, c.SOURCE_NAME, c.SOURCE_LINE, c.SOURCE_COLUMN, c.POSITION)
            .fetch();

        var componentsByIssue = new LinkedHashMap<String, List<Component>>();
        var tableByIssue = new LinkedHashMap<String, Table>();
        for (var r : components) {
            String coordinate = r.get(v.COORDINATE);
            String scalarName = r.get(f.NAMED_TYPE);
            String builtIn = BUILT_IN_CONSTANTS.get(scalarName);
            ScalarConstant scalar = builtIn != null
                ? new ScalarConstant("graphql.Scalars", builtIn)
                : r.get(gs.TYPE_NAME) != null ? new ScalarConstant("graphql.Scalars", "GraphQLString")
                : r.get(se.SCALAR_REF_CLASS_PART) == null ? null
                : new ScalarConstant(r.get(se.SCALAR_REF_CLASS_PART), r.get(se.SCALAR_REF_FIELD_PART));
            if (scalar == null) {
                throw new IllegalStateException("the vouched-for field " + r.get(c.TYPE_NAME) + "."
                    + r.get(c.FIELD_NAME) + " has a scalar, " + scalarName
                    + ", bound neither as a built-in, by @scalarType nor by @generatedScalar");
            }
            componentsByIssue.computeIfAbsent(coordinate, k -> new ArrayList<>()).add(new Component(
                r.get(c.FIELD_NAME),
                new ColumnRef(r.get(col.COLUMN_NAME), r.get(col.JOOQ_NAME), r.get(col.BINDING_TYPE),
                    r.get(col.DATABASE_TYPE)),
                scalar, r.get(el.TYPE_NAME) != null));
            tableByIssue.putIfAbsent(coordinate, new Table(r.get(s.TABLES_CLASS_FQN), r.get(t.JOOQ_NAME)));
        }

        var byCoordinate = new LinkedHashMap<String, Issue>();
        for (var r : issues) {
            String coordinate = r.get(v.COORDINATE);
            var table = tableByIssue.get(coordinate);
            if (table == null) {
                continue;
            }
            byCoordinate.put(coordinate, new Issue(r.get(v.TYPE_NAME), r.get(v.FIELD_NAME),
                r.get(m.SCOPE), Duration.parse(r.get(e.TTL)), table, componentsByIssue.get(coordinate)));
        }
        return new Rows(byCoordinate);
    }
}
