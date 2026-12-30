package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Result;
import org.jooq.Select;
import org.jooq.Table;
import org.jooq.impl.DSL;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static no.sikt.graphitron.model.Tables.CODE_CONDITION_METHOD;
import static no.sikt.graphitron.model.Tables.CODE_METHOD_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_SITE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ARGMAPPING_PAIR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_PAIR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_PATH_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ROUTINE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CODE_REFERENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CODE_REFERENCE_OVERLOAD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_CLAIMED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_COLUMN_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FIRST_HOP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_MATCHED_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_PARAMETER_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_PARAMETER_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_PARAMETER_PAIR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_PRIMARY_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_ROUTINE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_FAN_OUT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_REACH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_REACH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STOP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_ROUTINE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_WRITTEN_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_WRITTEN_PRIMARY_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED_FOLLOWED_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED_INHERITED_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ELEMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ROOT_OPERATION;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_NAME_MATCHED_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_PRIMARY_KEY;
import static no.sikt.graphitron.model.Tables.SQL_REFERENTIAL_CONSTRAINT;
import static no.sikt.graphitron.model.Tables.SQL_REFERENTIAL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_ROUTINE_PARAMETER;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.castNull;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.condition;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.row;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.when;

/**
 * The capture-cadence writer of the join path's steps: every need a claim covers walked one written
 * element at a time into {@code graphitron_join_path_step} and the subtype saying how each step
 * joins, to a {@code WRITTEN} or {@code INHERITED} {@code graphitron_path} with its
 * {@code graphitron_join_path} and {@code graphitron_join_path_claimed} where the walk reaches the
 * need's target, or to a {@code graphitron_join_path_stop} where an element allows no move or
 * several; and the one step of every {@code INFERRED} path {@link Paths} wrote. Staged a depth at a
 * time.
 *
 * <p>Which claim a need follows is stored first, {@code graphitron_path_need_followed_claim}, which
 * the stage's claimed rule file reads with where each need starts and lands, and what one element
 * allows from a table is its step rule file's. A depth at a time, and within it a position at a time, one statement
 * with the graph, the depth and the position bound joins the two, from each need's start
 * at position 0 and from the step it took at the position before after that; the moves each need finds are counted here. Exactly one is the step, none or several the stop, a stopped need keeping
 * the steps it took. A move that no element writes, the step after a path ending on a routine, is
 * taken where it is the only one and otherwise leaves the path where it stands.
 *
 * <p>What a step calls is settled after the walk: a condition's overload by the step's two tables, a
 * routine's parameters by the argMapping written beside it, a key's column pairs by the catalog.
 *
 * <p>The walk's defects are this stage's, at the written element they are about, found through the
 * claim: {@code ROUTE_AMBIGUOUS} for several moves, {@code NO_ROUTE_FROM_DEPARTURE} or
 * {@code ELEMENT_UNRESOLVED} for none, the first naming why where a condition alone takes any table
 * as its second parameter, {@code NO_ROUTE_TO_TARGET} where a walk takes every step and
 * ends off its target, {@code ELEMENT_UNRESOLVED} too at a root field's leading {@code @routine}
 * naming no routine, which no walk stands on, {@code PARAMETER_UNFILLED}, and the two overload defects.
 * An {@code ELEMENT_UNRESOLVED}'s detail is the name the element wrote, the key, table, routine or
 * condition method that was not found.
 * Each depth adds its defects to the stage's {@link Defects}, an overload defect's detail naming the
 * pairs of every depth, and {@link #writeDefects} stages them once the last depth is walked, the
 * stage being the slice it prunes: a defect carries no depth to slice by.
 *
 * <p>The last step of the assembly's per-depth loop: reads the claims {@link PathClaims} writes
 * before the loop, and the needs {@link PathNeeds} and the paths {@link Paths} write for the same
 * depth; the next depth's sources and needs read the join paths it writes. Each level is staged,
 * pruned of the depth's rows the stage lacks and merged before the next level reads it: the steps
 * and how each joins first, a position's steps merged as the walk takes them so the next position
 * departs from them; then the column pairs, which the to-one and column key rule files read; then
 * the methods and the parameters; and last the written and inherited paths, this stage's slice of
 * the path by their origin.
 */
public final class Steps {

    private Steps() {}

    /** A step no two-parameter declaration of its condition method takes. */
    public static final String NO_OVERLOAD_FOR_PAIR = "CONDITION_NO_OVERLOAD_FOR_PAIR";

    /** A step several declarations take with none more specific than every other. */
    public static final String OVERLOAD_TIE = "CONDITION_OVERLOAD_TIE";

    private static final String ROUTE_AMBIGUOUS = "ROUTE_AMBIGUOUS";
    private static final String NO_ROUTE_FROM_DEPARTURE = "NO_ROUTE_FROM_DEPARTURE";
    private static final String ELEMENT_UNRESOLVED = "ELEMENT_UNRESOLVED";
    private static final String NO_ROUTE_TO_TARGET = "NO_ROUTE_TO_TARGET";
    private static final String PARAMETER_UNFILLED = "PARAMETER_UNFILLED";

    /** The stage raising the walk's defects, the one this runs in. */
    public static final String STAGE = "occurrence-depths";

    /** The {@code graphitron_entry_defect} codes this stage writes. */
    public static final List<String> ENTRY_DEFECT_CODES = List.of(NO_OVERLOAD_FOR_PAIR, OVERLOAD_TIE,
        ROUTE_AMBIGUOUS, NO_ROUTE_FROM_DEPARTURE, ELEMENT_UNRESOLVED, NO_ROUTE_TO_TARGET,
        PARAMETER_UNFILLED);

    /** Far more positions than any written path is long; reaching it means a walk stopped ending. */
    private static final int POSITION_LIMIT = 1000;

    private static final String JOIN = "JOIN";

    /** A catalog table by its key. */
    private record Tbl(String source, String schema, String name) {}

    /** A written position, within one file. */
    private record Pos(String source, int line, int column) {}

    /** A need, by its key within the graph. */
    private record NeedKey(String coordinate, String targetType) {}

    /** One move a position allows, as the step rule states it. */
    private record Move(Tbl to, String kind, Tbl constraintTable, String constraintName,
                        Tbl routine, String keyKind) {
        /** Whether the key the move rides is {@code table}'s own. */
        boolean ownedBy(Tbl table) {
            return table.equals(constraintTable);
        }
    }

    /** A defect's key: where and what. */
    private record DefectKey(Pos pos, String code) {}

    /** A step whose element was written, kept for the passes after the walk. */
    private record WrittenStep(NeedKey need, int position, Pos element, Tbl from, Tbl to,
                               String claimCoordinate) {}

    /**
     * The walk's defects across the stage's depths, by their key, each with its detail: what
     * {@link #writeDepth} adds to and {@link #writeDefects} stages.
     */
    public static final class Defects {
        private final Map<DefectKey, String> found = new LinkedHashMap<>();
    }

    /** A routine step, kept for its parameters. */
    private record RoutineStep(WrittenStep step, Tbl routine) {}

    /**
     * What one depth's walk and inferred paths took, each level's rows in its columns' order; a foreign
     * key a step rode carries whether it was written or inferred.
     */
    private record Taken(List<Object[]> steps, List<Object[]> keys, List<Object[]> primaryKeys,
                         List<Object[]> matchedKeys, List<Object[]> calls, List<Object[]> stops) {
        Taken() {
            this(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(),
                new ArrayList<>());
        }
    }

    /** The step's columns, in the order its rows hold them, and its key. */
    private static final List<Field<?>> STEP_COLUMNS = List.of(GRAPHITRON_JOIN_PATH_STEP.GRAPH_NAME,
        GRAPHITRON_JOIN_PATH_STEP.COORDINATE, GRAPHITRON_JOIN_PATH_STEP.TARGET_TYPE,
        GRAPHITRON_JOIN_PATH_STEP.POSITION, GRAPHITRON_JOIN_PATH_STEP.FROM_SOURCE_NAME,
        GRAPHITRON_JOIN_PATH_STEP.FROM_SCHEMA, GRAPHITRON_JOIN_PATH_STEP.FROM_TABLE,
        GRAPHITRON_JOIN_PATH_STEP.TO_SOURCE_NAME, GRAPHITRON_JOIN_PATH_STEP.TO_SCHEMA,
        GRAPHITRON_JOIN_PATH_STEP.TO_TABLE, GRAPHITRON_JOIN_PATH_STEP.ELEMENT_PLACE,
        GRAPHITRON_JOIN_PATH_STEP.AS_NAME, GRAPHITRON_JOIN_PATH_STEP.FROM_SOURCE_REF,
        GRAPHITRON_JOIN_PATH_STEP.FROM_SCHEMA_REF, GRAPHITRON_JOIN_PATH_STEP.FROM_TABLE_REF,
        GRAPHITRON_JOIN_PATH_STEP.TO_SOURCE_REF, GRAPHITRON_JOIN_PATH_STEP.TO_SCHEMA_REF,
        GRAPHITRON_JOIN_PATH_STEP.TO_TABLE_REF);
    private static final List<Field<?>> STEP_KEY = stepKey(GRAPHITRON_JOIN_PATH_STEP);

    /** The column pair's columns, in the order its fill selects them, and its key. */
    private static final List<Field<?>> COLUMN_COLUMNS = List.of(GRAPHITRON_JOIN_PATH_STEP_COLUMN.GRAPH_NAME,
        GRAPHITRON_JOIN_PATH_STEP_COLUMN.COORDINATE, GRAPHITRON_JOIN_PATH_STEP_COLUMN.TARGET_TYPE,
        GRAPHITRON_JOIN_PATH_STEP_COLUMN.POSITION, GRAPHITRON_JOIN_PATH_STEP_COLUMN.ORDINAL,
        GRAPHITRON_JOIN_PATH_STEP_COLUMN.FROM_SOURCE_NAME, GRAPHITRON_JOIN_PATH_STEP_COLUMN.FROM_SCHEMA,
        GRAPHITRON_JOIN_PATH_STEP_COLUMN.FROM_TABLE, GRAPHITRON_JOIN_PATH_STEP_COLUMN.FROM_COLUMN,
        GRAPHITRON_JOIN_PATH_STEP_COLUMN.TO_SOURCE_NAME, GRAPHITRON_JOIN_PATH_STEP_COLUMN.TO_SCHEMA,
        GRAPHITRON_JOIN_PATH_STEP_COLUMN.TO_TABLE, GRAPHITRON_JOIN_PATH_STEP_COLUMN.TO_COLUMN,
        GRAPHITRON_JOIN_PATH_STEP_COLUMN.FROM_SOURCE_REF, GRAPHITRON_JOIN_PATH_STEP_COLUMN.FROM_SCHEMA_REF,
        GRAPHITRON_JOIN_PATH_STEP_COLUMN.FROM_TABLE_REF, GRAPHITRON_JOIN_PATH_STEP_COLUMN.FROM_COLUMN_REF,
        GRAPHITRON_JOIN_PATH_STEP_COLUMN.TO_SOURCE_REF, GRAPHITRON_JOIN_PATH_STEP_COLUMN.TO_SCHEMA_REF,
        GRAPHITRON_JOIN_PATH_STEP_COLUMN.TO_TABLE_REF, GRAPHITRON_JOIN_PATH_STEP_COLUMN.TO_COLUMN_REF);
    private static final List<Field<?>> COLUMN_KEY = with(stepKey(GRAPHITRON_JOIN_PATH_STEP_COLUMN),
        GRAPHITRON_JOIN_PATH_STEP_COLUMN.ORDINAL);

    /** Where one need's walk stands. */
    private static final class Walk {
        final NeedKey need;
        final Tbl start;
        final Tbl landing;
        final String claimCoordinate;
        final String claimTarget;
        final String origin;
        Tbl at;
        Pos lastElement;
        boolean stopped;

        Walk(NeedKey need, Tbl start, Tbl landing, String claimCoordinate, String claimTarget,
             String origin) {
            this.need = need;
            this.start = start;
            this.landing = landing;
            this.claimCoordinate = claimCoordinate;
            this.claimTarget = claimTarget;
            this.origin = origin;
            this.at = start;
        }
    }

    /**
     * Walks the claimed needs of the occurrences at {@code depth} and steps their inferred paths,
     * staging what the walks come to and adding their defects to {@code found}.
     */
    public static void writeDepth(DSLContext dsl, String graph, int depth, Defects found) {
        followedClaims(dsl, graph, depth);
        var walks = claimed(dsl, graph, depth);
        var defects = new LinkedHashMap<DefectKey, String>();
        var written = new ArrayList<WrittenStep>();
        var routines = new ArrayList<RoutineStep>();
        var taken = new Taken();
        for (int position = 0; ; position++) {
            if (position == POSITION_LIMIT) {
                throw new IllegalStateException("graphitron_join_path_step did not end for " + graph
                    + " in " + POSITION_LIMIT + " positions");
            }
            var rows = position(dsl, graph, depth, position);
            if (rows.isEmpty()) {
                break;
            }
            take(dsl, graph, position, rows, walks, defects, written, routines, taken);
        }
        inferred(dsl, graph, depth, taken);
        steps(dsl, graph, depth, taken);
        columns(dsl, graph, depth);
        columnKey(dsl, graph, depth);
        methods(dsl, graph, depth, found, written, defects);
        parameters(dsl, graph, depth, routines, defects);
        paths(dsl, graph, depth, walks.values(), defects);
        // A step's reach is read once its columns and methods are merged, so an edited step is judged
        // by how it joins now, and a path's once its steps' are.
        reach(dsl, graph, depth);
        firstHop(dsl, graph, depth);
        wildcardArrivals(dsl, graph, defects);
        if (depth == 0) {
            unresolvedRootRoutines(dsl, graph, defects);
        }
        found.found.putAll(defects);
    }

    /**
     * A root field's leading {@code @routine} naming no routine: {@code ELEMENT_UNRESOLVED} at the
     * element, as a child's draws where its walk reaches it. A root's leading routine is its
     * producer's call rather than a step, so no walk stands on it and it is stated here instead.
     */
    private static void unresolvedRootRoutines(DSLContext dsl, String graph, Map<DefectKey, String> defects) {
        var f = GRAPHITRON_FIELD.as("rr_f");
        var ro = GRAPHQL_ROOT_OPERATION.as("rr_ro");
        var el = GRAPHQL_AST_ELEMENT_ENTRY.as("rr_el");
        var ap = GRAPHITRON_AST_PATH_ENTRY.as("rr_ap");
        var re = GRAPHITRON_AST_ROUTINE_ENTRY.as("rr_re");
        var er = GRAPHITRON_PATH_ELEMENT_ROUTINE.as("rr_er");
        dsl.selectDistinct(ap.SOURCE_NAME, ap.ELEMENT_LINE, ap.ELEMENT_COLUMN)
            .from(f)
            .join(ro).on(ro.GRAPH_NAME.eq(f.GRAPH_NAME), ro.TYPE_NAME.eq(f.TYPE_NAME))
            .join(el).on(el.GRAPH_NAME.eq(f.GRAPH_NAME), el.COORDINATE.eq(f.COORDINATE))
            .join(ap).on(ap.GRAPH_NAME.eq(el.GRAPH_NAME), ap.SOURCE_NAME.eq(el.SOURCE_NAME),
                ap.ANCHOR_LINE.eq(el.SOURCE_LINE), ap.ANCHOR_COLUMN.eq(el.SOURCE_COLUMN), ap.PLACE.eq(0))
            .join(re).on(re.GRAPH_NAME.eq(ap.GRAPH_NAME), re.SOURCE_NAME.eq(ap.SOURCE_NAME),
                re.SOURCE_LINE.eq(ap.ELEMENT_LINE), re.SOURCE_COLUMN.eq(ap.ELEMENT_COLUMN))
            .where(f.GRAPH_NAME.eq(graph))
            .andNotExists(selectOne().from(er).where(er.GRAPH_NAME.eq(ap.GRAPH_NAME),
                er.SOURCE_NAME.eq(ap.SOURCE_NAME), er.SOURCE_LINE.eq(ap.ELEMENT_LINE),
                er.SOURCE_COLUMN.eq(ap.ELEMENT_COLUMN)))
            .forEach(r -> defects.putIfAbsent(
                new DefectKey(new Pos(r.value1(), r.value2(), r.value3()), ELEMENT_UNRESOLVED), null));
    }

    /** Whether the occurrence at {@code coordinate} sits at {@code depth}. */
    private static Condition atDepth(Field<String> graph, Field<String> coordinate, int depth) {
        var o = GRAPHITRON_OCCURRENCE.as("d");
        return org.jooq.impl.DSL.exists(selectOne().from(o)
            .where(o.GRAPH_NAME.eq(graph), o.COORDINATE.eq(coordinate), o.DEPTH.eq(depth)));
    }

    /** Whether the occurrence a row of {@code table} hangs off sits at {@code depth}: a prune's slice. */
    private static Condition atDepth(Table<?> table, int depth) {
        return OccurrenceProducers.atDepth(table.field("GRAPH_NAME", String.class),
            table.field("COORDINATE", String.class), depth);
    }

    /**
     * The claim each need of an occurrence at {@code depth} follows, off the stage's followed claim
     * rule file, staged after the claims each need could inherit from an interface, which that rule
     * picks the one inherited from: what the claimed and step rule files both read.
     */
    private static void followedClaims(DSLContext dsl, String graph, int depth) {
        var i = GRAPHITRON_PATH_NEED_INHERITED_CLAIM;
        List<Field<?>> iKey = List.of(i.GRAPH_NAME, i.COORDINATE, i.TARGET_TYPE, i.INTERFACE_NAME);
        RuleText.stage(dsl, i, iKey, with(iKey, i.CLAIM_COORDINATE, i.CLAIM_TARGET_TYPE), atDepth(i, depth),
            "graphitron", STAGE, "graphitron_path_need_inherited_claim_rule", graph, depth);
        var f = GRAPHITRON_PATH_NEED_FOLLOWED_CLAIM;
        List<Field<?>> fKey = List.of(f.GRAPH_NAME, f.COORDINATE, f.TARGET_TYPE);
        RuleText.stage(dsl, f, fKey, with(fKey, f.CLAIM_COORDINATE, f.CLAIM_TARGET_TYPE, f.ORIGIN),
            atDepth(f, depth), "graphitron", STAGE, "graphitron_path_need_followed_claim_rule", graph, depth);
    }

    /**
     * Every claimed need of an occurrence at {@code depth}, with where it starts and lands and the
     * claim it follows.
     */
    private static Map<NeedKey, Walk> claimed(DSLContext dsl, String graph, int depth) {
        var out = new LinkedHashMap<NeedKey, Walk>();
        dsl.selectFrom(RuleText.table(dsl, "graphitron", STAGE, "graphitron_join_path_claimed_rule", graph, depth))
            .fetch()
            .forEach(r -> {
                var key = new NeedKey(r.get("COORDINATE", String.class), r.get("TARGET_TYPE", String.class));
                String landingTable = r.get("LANDING_TABLE", String.class);
                var landing = landingTable == null ? null : new Tbl(r.get("LANDING_SOURCE_NAME", String.class),
                    r.get("LANDING_SCHEMA", String.class), landingTable);
                out.put(key, new Walk(key, new Tbl(r.get("START_SOURCE_NAME", String.class),
                        r.get("START_SCHEMA", String.class), r.get("START_TABLE", String.class)), landing,
                    r.get("CLAIM_COORDINATE", String.class), r.get("CLAIM_TARGET_TYPE", String.class),
                    r.get("ORIGIN", String.class)));
            });
        return out;
    }

    /**
     * What the step rule allows at {@code position} from where each claimed need of an occurrence at
     * {@code depth} stands: its start at position 0, and the step it took at the position before
     * after that.
     */
    private static Result<Record> position(DSLContext dsl, String graph, int depth, int position) {
        return dsl.selectFrom(RuleText.table(dsl, "graphitron", STAGE, "graphitron_join_path_step_rule", graph, depth,
            position)).fetch();
    }

    /**
     * Counts each need's moves at {@code position} and keeps what they come to in {@code taken}: the
     * one move as a step and its subtype, or a stop with its defect at the element. The position's
     * steps are merged at once, so the step rule's next position departs from them; a step the walk no
     * longer takes goes when the depth's steps are staged whole.
     */
    private static void take(DSLContext dsl, String graph, int position, Result<Record> rows,
                             Map<NeedKey, Walk> walks, Map<DefectKey, String> defects,
                             List<WrittenStep> written, List<RoutineStep> routines, Taken taken) {
        var byNeed = new LinkedHashMap<NeedKey, List<Record>>();
        for (var row : rows) {
            byNeed.computeIfAbsent(new NeedKey(row.get("NEED_COORDINATE", String.class),
                row.get("NEED_TARGET_TYPE", String.class)), k -> new ArrayList<>()).add(row);
        }
        var steps = new ArrayList<Object[]>();
        for (var entry : byNeed.entrySet()) {
            var walk = walks.get(entry.getKey());
            if (walk == null || walk.stopped) {
                continue;
            }
            Record element = null;
            var moves = new LinkedHashSet<Move>();
            for (var row : entry.getValue()) {
                if (row.get("TO_TABLE", String.class) == null) {
                    element = row;
                    continue;
                }
                moves.add(new Move(
                    tbl(row, "TO_SOURCE_NAME", "TO_SCHEMA", "TO_TABLE"),
                    row.get("MOVE", String.class),
                    tbl(row, "CONSTRAINT_SOURCE_NAME", "CONSTRAINT_SCHEMA", "CONSTRAINT_TABLE"),
                    row.get("CONSTRAINT_NAME", String.class),
                    tbl(row, "ROUTINE_SOURCE_NAME", "ROUTINE_SCHEMA", "ROUTINE_NAME"),
                    row.get("KEY_KIND", String.class)));
            }
            var need = entry.getKey();
            if (element != null && walk.landing != null
                    && Boolean.TRUE.equals(element.get("LAST_ELEMENT", Boolean.class))
                    && moves.stream().anyMatch(m -> m.kind().equals("METHOD")
                        && m.to().equals(walk.landing))) {
                // A condition alone written last lands on the need's target where one of its
                // overloads arrives there, as one method reused across a target's members does.
                moves.removeIf(m -> m.kind().equals("METHOD") && !m.to().equals(walk.landing));
            }
            if (moves.stream().anyMatch(m -> !m.kind().equals("PRIMARY_KEY") || m.ownedBy(walk.at))) {
                // A name naming several tables' keys is the key of the table the path stands at.
                moves.removeIf(m -> m.kind().equals("PRIMARY_KEY") && !m.ownedBy(walk.at));
            }
            Pos pos = element == null ? null : new Pos(
                element.get("ELEMENT_SOURCE_NAME", String.class),
                element.get("ELEMENT_LINE", Integer.class),
                element.get("ELEMENT_COLUMN", Integer.class));
            Integer place = element == null ? null : element.get("ELEMENT_PLACE", Integer.class);
            if (moves.size() != 1) {
                if (element == null) {
                    // The step after a routine, taken only where it is the one way on.
                    continue;
                }
                walk.stopped = true;
                taken.stops().add(new Object[] {graph, need.coordinate(), need.targetType(), position, place,
                    moves.size()});
                String code = moves.size() > 1 ? ROUTE_AMBIGUOUS
                    : Boolean.TRUE.equals(element.get("RESOLVED", Boolean.class))
                        ? NO_ROUTE_FROM_DEPARTURE : ELEMENT_UNRESOLVED;
                defects.putIfAbsent(new DefectKey(pos, code), null);
                continue;
            }
            var move = moves.iterator().next();
            var from = walk.at;
            var to = move.to();
            String asName = element == null ? null : element.get("AS_NAME", String.class);
            steps.add(new Object[] {graph, need.coordinate(), need.targetType(), position,
                from.source(), from.schema(), from.name(), to.source(), to.schema(), to.name(), place,
                asName, from.source(), from.schema(), from.name(), to.source(), to.schema(), to.name()});
            Object[] stepKey = {graph, need.coordinate(), need.targetType(), position};
            switch (move.kind()) {
                case "KEY" -> {
                    var c = move.constraintTable();
                    taken.keys().add(concat(stepKey, move.keyKind(), c.source(), c.schema(), c.name(),
                        move.constraintName(), c.source(), c.schema(), c.name(), move.constraintName()));
                }
                case "PRIMARY_KEY" -> {
                    var c = move.constraintTable();
                    taken.primaryKeys().add(concat(stepKey, c.source(), c.schema(), c.name(), c.source(),
                        c.schema(), c.name()));
                }
                case "MATCHED_KEY" -> taken.matchedKeys().add(concat(stepKey, to.source(), to.schema(),
                    to.name(), to.source(), to.schema(), to.name()));
                case "ROUTINE" -> {
                    var routine = move.routine();
                    taken.calls().add(concat(stepKey, routine.source(), routine.schema(), routine.name(),
                        routine.source(), routine.schema(), routine.name()));
                }
                default -> { }
            }
            if (pos != null) {
                var step = new WrittenStep(need, position, pos, from, to, walk.claimCoordinate);
                written.add(step);
                if (move.kind().equals("ROUTINE")) {
                    routines.add(new RoutineStep(step, move.routine()));
                }
            }
            walk.at = to;
            walk.lastElement = pos;
        }
        taken.steps().addAll(steps);
        fill(dsl, GRAPHITRON_JOIN_PATH_STEP, STEP_KEY, STEP_COLUMNS, steps);
        RuleText.merge(dsl, GRAPHITRON_JOIN_PATH_STEP, STEP_KEY, STEP_KEY, STEP_COLUMNS, graph);
    }

    /**
     * The one step of each {@code INFERRED} path {@link Paths} stated for an occurrence at
     * {@code depth}: from the need's start to its landing over the one foreign key between them,
     * a table's one self-referencing key included, or, from a routine's derived table, by the
     * landing's primary key matched by name. A member's need {@link Paths} stated no path for, a
     * member of the interface or union a {@code @nodeId} names joined to its start by no key or
     * several, stops at its start with the keys it found as its moves.
     */
    private static void inferred(DSLContext dsl, String graph, int depth, Taken taken) {
        var p = GRAPHITRON_PATH.as("p");
        var j = GRAPHITRON_JOIN_PATH.as("j");
        var n = GRAPHITRON_PATH_NEED_TABLE.as("n");
        Condition inferredHere = p.GRAPH_NAME.eq(graph).and(p.ORIGIN.eq("INFERRED"))
            .and(atDepth(p.GRAPH_NAME, p.COORDINATE, depth));
        var s = GRAPHITRON_JOIN_PATH_STEP;
        Collections.addAll(taken.steps(), dsl.select(p.GRAPH_NAME, p.COORDINATE, p.TARGET_TYPE, inline(0),
                n.START_SOURCE_NAME, n.START_SCHEMA, n.START_TABLE, j.TARGET_SOURCE_NAME, j.TARGET_SCHEMA,
                j.TARGET_TABLE, castNull(s.ELEMENT_PLACE), castNull(s.AS_NAME), n.START_SOURCE_NAME,
                n.START_SCHEMA, n.START_TABLE, j.TARGET_SOURCE_NAME, j.TARGET_SCHEMA, j.TARGET_TABLE)
            .from(p)
            .join(j).on(j.GRAPH_NAME.eq(p.GRAPH_NAME), j.COORDINATE.eq(p.COORDINATE),
                j.TARGET_TYPE.eq(p.TARGET_TYPE))
            .join(n).on(n.GRAPH_NAME.eq(p.GRAPH_NAME), n.COORDINATE.eq(p.COORDINATE),
                n.TARGET_TYPE.eq(p.TARGET_TYPE))
            .where(inferredHere)
            .fetchArrays());

        // The one foreign key between two tables, in whichever direction it is declared. A
        // self-referencing key meets both sides once; its columns orient by cardinality.
        var rc = SQL_REFERENTIAL_CONSTRAINT.as("rc");
        Collections.addAll(taken.keys(), dsl.select(p.GRAPH_NAME, p.COORDINATE, p.TARGET_TYPE, inline(0),
                inline("INFERRED"), rc.SOURCE_NAME, rc.TABLE_SCHEMA, rc.TABLE_NAME, rc.CONSTRAINT_NAME, rc.SOURCE_NAME,
                rc.TABLE_SCHEMA, rc.TABLE_NAME, rc.CONSTRAINT_NAME)
            .from(p)
            .join(j).on(j.GRAPH_NAME.eq(p.GRAPH_NAME), j.COORDINATE.eq(p.COORDINATE),
                j.TARGET_TYPE.eq(p.TARGET_TYPE))
            .join(n).on(n.GRAPH_NAME.eq(p.GRAPH_NAME), n.COORDINATE.eq(p.COORDINATE),
                n.TARGET_TYPE.eq(p.TARGET_TYPE))
            .join(rc).on(rc.SOURCE_NAME.eq(n.START_SOURCE_NAME).and(rc.TABLE_SCHEMA.eq(n.START_SCHEMA))
                    .and(rc.TABLE_NAME.eq(n.START_TABLE))
                    .and(rc.REFERENCED_SOURCE_NAME.eq(j.TARGET_SOURCE_NAME))
                    .and(rc.REFERENCED_SCHEMA.eq(j.TARGET_SCHEMA))
                    .and(rc.REFERENCED_TABLE.eq(j.TARGET_TABLE))
                .or(rc.SOURCE_NAME.eq(j.TARGET_SOURCE_NAME)
                    .and(rc.TABLE_SCHEMA.eq(j.TARGET_SCHEMA))
                    .and(rc.TABLE_NAME.eq(j.TARGET_TABLE))
                    .and(rc.REFERENCED_SOURCE_NAME.eq(n.START_SOURCE_NAME))
                    .and(rc.REFERENCED_SCHEMA.eq(n.START_SCHEMA))
                    .and(rc.REFERENCED_TABLE.eq(n.START_TABLE))))
            .where(inferredHere)
            .fetchArrays());

        // A member of the interface or union a @nodeId names that Paths found no one key to: stopped
        // where it starts, with the keys joining its start and its node's table, none or several.
        var mt = GRAPHITRON_TABLETYPE.as("mt");
        var mp = GRAPHITRON_PATH.as("mp");
        var mc = SQL_REFERENTIAL_CONSTRAINT.as("mc");
        var moves = DSL.selectCount().from(mc)
            .where(mc.SOURCE_NAME.eq(n.START_SOURCE_NAME).and(mc.TABLE_SCHEMA.eq(n.START_SCHEMA))
                    .and(mc.TABLE_NAME.eq(n.START_TABLE)).and(mc.REFERENCED_SOURCE_NAME.eq(mt.TABLE_SOURCE_NAME))
                    .and(mc.REFERENCED_SCHEMA.eq(mt.TABLE_SCHEMA)).and(mc.REFERENCED_TABLE.eq(mt.TABLE_NAME))
                .or(mc.SOURCE_NAME.eq(mt.TABLE_SOURCE_NAME).and(mc.TABLE_SCHEMA.eq(mt.TABLE_SCHEMA))
                    .and(mc.TABLE_NAME.eq(mt.TABLE_NAME)).and(mc.REFERENCED_SOURCE_NAME.eq(n.START_SOURCE_NAME))
                    .and(mc.REFERENCED_SCHEMA.eq(n.START_SCHEMA)).and(mc.REFERENCED_TABLE.eq(n.START_TABLE))))
            .asField();
        Collections.addAll(taken.stops(), dsl.select(n.GRAPH_NAME, n.COORDINATE, n.TARGET_TYPE, inline(0),
                castNull(Integer.class), moves)
            .from(n)
            .join(mt).on(mt.GRAPH_NAME.eq(n.GRAPH_NAME), mt.TYPE_NAME.eq(n.TARGET_TYPE))
            .where(n.GRAPH_NAME.eq(graph), n.RULE.eq(Paths.MEMBER), atDepth(n.GRAPH_NAME, n.COORDINATE, depth))
            .andNotExists(selectOne().from(mp).where(mp.GRAPH_NAME.eq(n.GRAPH_NAME),
                mp.COORDINATE.eq(n.COORDINATE), mp.TARGET_TYPE.eq(n.TARGET_TYPE)))
            .fetchArrays());

        // From a routine's derived table, which has no foreign key: the landing's primary key.
        var fn = SQL_TABLE.as("fn");
        var lk = SQL_PRIMARY_KEY.as("lk");
        Collections.addAll(taken.matchedKeys(), dsl.select(p.GRAPH_NAME, p.COORDINATE, p.TARGET_TYPE, inline(0),
                j.TARGET_SOURCE_NAME, j.TARGET_SCHEMA, j.TARGET_TABLE, lk.SOURCE_NAME, lk.TABLE_SCHEMA,
                lk.TABLE_NAME)
            .from(p)
            .join(j).on(j.GRAPH_NAME.eq(p.GRAPH_NAME), j.COORDINATE.eq(p.COORDINATE),
                j.TARGET_TYPE.eq(p.TARGET_TYPE))
            .join(n).on(n.GRAPH_NAME.eq(p.GRAPH_NAME), n.COORDINATE.eq(p.COORDINATE),
                n.TARGET_TYPE.eq(p.TARGET_TYPE))
            .join(fn).on(fn.SOURCE_NAME.eq(n.START_SOURCE_NAME), fn.TABLE_SCHEMA.eq(n.START_SCHEMA),
                fn.TABLE_NAME.eq(n.START_TABLE), fn.TABLE_TYPE.eq("FUNCTION"))
            .leftJoin(lk).on(lk.SOURCE_NAME.eq(j.TARGET_SOURCE_NAME),
                lk.TABLE_SCHEMA.eq(j.TARGET_SCHEMA), lk.TABLE_NAME.eq(j.TARGET_TABLE))
            .where(inferredHere)
            .fetchArrays());
    }

    /**
     * Stages the depth's steps, the walk's and the inferred, how each joins, and the needs whose walk
     * stopped: every level filled, pruned of the depth's rows its stage lacks leaf to root, and merged
     * root to leaf. A step pruned takes what was settled for it after the walk with it.
     */
    private static void steps(DSLContext dsl, String graph, int depth, Taken taken) {
        var k = GRAPHITRON_JOIN_PATH_STEP_KEY;
        // The kind is a column outside the identity, so a step that flips between a written and an
        // inferred key is updated in place.
        var kColumns = with(stepKey(k), k.KIND, k.CONSTRAINT_SOURCE_NAME, k.CONSTRAINT_SCHEMA,
            k.CONSTRAINT_TABLE, k.CONSTRAINT_NAME, k.CONSTRAINT_SOURCE_REF, k.CONSTRAINT_SCHEMA_REF,
            k.CONSTRAINT_TABLE_REF, k.CONSTRAINT_NAME_REF);
        var pk = GRAPHITRON_JOIN_PATH_STEP_PRIMARY_KEY;
        var pkColumns = with(stepKey(pk), pk.TABLE_SOURCE_NAME, pk.TABLE_SCHEMA, pk.TABLE_NAME,
            pk.TABLE_SOURCE_REF, pk.TABLE_SCHEMA_REF, pk.TABLE_NAME_REF);
        var mk = GRAPHITRON_JOIN_PATH_STEP_MATCHED_KEY;
        var mkColumns = with(stepKey(mk), mk.TABLE_SOURCE_NAME, mk.TABLE_SCHEMA, mk.TABLE_NAME,
            mk.TABLE_SOURCE_REF, mk.TABLE_SCHEMA_REF, mk.TABLE_NAME_REF);
        var rt = GRAPHITRON_JOIN_PATH_STEP_ROUTINE;
        var rtColumns = with(stepKey(rt), rt.ROUTINE_SOURCE_NAME, rt.TABLE_SCHEMA, rt.ROUTINE_NAME,
            rt.ROUTINE_SOURCE_REF, rt.ROUTINE_SCHEMA_REF, rt.ROUTINE_NAME_REF);
        var st = GRAPHITRON_JOIN_PATH_STOP;
        List<Field<?>> stKey = List.of(st.GRAPH_NAME, st.COORDINATE, st.TARGET_TYPE);
        var stColumns = with(stKey, st.POSITION, st.ELEMENT_PLACE, st.MOVES);
        var s = GRAPHITRON_JOIN_PATH_STEP;

        fill(dsl, k, stepKey(k), kColumns, taken.keys());
        fill(dsl, pk, stepKey(pk), pkColumns, taken.primaryKeys());
        fill(dsl, mk, stepKey(mk), mkColumns, taken.matchedKeys());
        fill(dsl, rt, stepKey(rt), rtColumns, taken.calls());
        fill(dsl, s, STEP_KEY, STEP_COLUMNS, taken.steps());
        fill(dsl, st, stKey, stColumns, taken.stops());
        for (Table<?> t : List.of(k, pk, mk, rt, s)) {
            RuleText.prune(dsl, t, stepKey(t), atDepth(t, depth), graph);
        }
        RuleText.prune(dsl, st, stKey, atDepth(st, depth), graph);
        RuleText.merge(dsl, s, STEP_KEY, STEP_KEY, STEP_COLUMNS, graph);
        RuleText.merge(dsl, k, stepKey(k), stepKey(k), kColumns, graph);
        RuleText.merge(dsl, pk, stepKey(pk), stepKey(pk), pkColumns, graph);
        RuleText.merge(dsl, mk, stepKey(mk), stepKey(mk), mkColumns, graph);
        RuleText.merge(dsl, rt, stepKey(rt), stepKey(rt), rtColumns, graph);
        RuleText.merge(dsl, st, stKey, stKey, stColumns, graph);
    }

    /**
     * The column pairs each step of an occurrence at {@code depth} joins on, staged, pruned and merged
     * once the depth's steps are: a foreign key's own columns paired with those it references, oriented
     * the way the step rode it, a key from a table to itself departing the declaring row where the field
     * reads one row; the two sides' columns of a primary key's columns' names; and a derived table's columns
     * matched by name to the landing's primary key.
     */
    private static void columns(DSLContext dsl, String graph, int depth) {
        var s = GRAPHITRON_JOIN_PATH_STEP.as("s");
        var pk = GRAPHITRON_JOIN_PATH_STEP_PRIMARY_KEY.as("pk");
        var spk = SQL_PRIMARY_KEY.as("spk");
        var kc = SQL_CONSTRAINT_COLUMN.as("kc");
        var pc = SQL_COLUMN.as("pc");
        var fc = SQL_COLUMN.as("fc");
        var tc = SQL_COLUMN.as("tc");
        var primaryKeys = dsl.select(s.GRAPH_NAME, s.COORDINATE, s.TARGET_TYPE, s.POSITION,
                kc.POSITION, s.FROM_SOURCE_NAME, s.FROM_SCHEMA, s.FROM_TABLE, fc.COLUMN_NAME,
                s.TO_SOURCE_NAME, s.TO_SCHEMA, s.TO_TABLE, tc.COLUMN_NAME)
            .from(s)
            .join(pk).on(pk.GRAPH_NAME.eq(s.GRAPH_NAME), pk.COORDINATE.eq(s.COORDINATE),
                pk.TARGET_TYPE.eq(s.TARGET_TYPE), pk.POSITION.eq(s.POSITION))
            .join(spk).on(spk.SOURCE_NAME.eq(pk.TABLE_SOURCE_NAME), spk.TABLE_SCHEMA.eq(pk.TABLE_SCHEMA),
                spk.TABLE_NAME.eq(pk.TABLE_NAME))
            .join(kc).on(kc.SOURCE_NAME.eq(spk.SOURCE_NAME), kc.TABLE_SCHEMA.eq(spk.TABLE_SCHEMA),
                kc.TABLE_NAME.eq(spk.TABLE_NAME), kc.CONSTRAINT_NAME.eq(spk.CONSTRAINT_NAME))
            .join(pc).on(pc.SOURCE_NAME.eq(kc.SOURCE_NAME), pc.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                pc.TABLE_NAME.eq(kc.TABLE_NAME), pc.COLUMN_NAME.eq(kc.COLUMN_NAME))
            .join(fc).on(fc.SOURCE_NAME.eq(s.FROM_SOURCE_NAME), fc.TABLE_SCHEMA.eq(s.FROM_SCHEMA),
                fc.TABLE_NAME.eq(s.FROM_TABLE), fc.COLUMN_NAME_UPPER.eq(pc.COLUMN_NAME_UPPER))
            .join(tc).on(tc.SOURCE_NAME.eq(s.TO_SOURCE_NAME), tc.TABLE_SCHEMA.eq(s.TO_SCHEMA),
                tc.TABLE_NAME.eq(s.TO_TABLE), tc.COLUMN_NAME_UPPER.eq(pc.COLUMN_NAME_UPPER))
            .where(s.GRAPH_NAME.eq(graph))
            .and(atDepth(s.GRAPH_NAME, s.COORDINATE, depth));

        var mk = GRAPHITRON_JOIN_PATH_STEP_MATCHED_KEY.as("mk");
        var nm = SQL_NAME_MATCHED_KEY_COLUMN.as("nm");
        var matchedKeys = dsl.select(s.GRAPH_NAME, s.COORDINATE, s.TARGET_TYPE, s.POSITION,
                nm.POSITION, s.FROM_SOURCE_NAME, s.FROM_SCHEMA, s.FROM_TABLE, nm.COLUMN_NAME,
                s.TO_SOURCE_NAME, s.TO_SCHEMA, s.TO_TABLE, nm.TO_COLUMN)
            .from(s)
            .join(mk).on(mk.GRAPH_NAME.eq(s.GRAPH_NAME), mk.COORDINATE.eq(s.COORDINATE),
                mk.TARGET_TYPE.eq(s.TARGET_TYPE), mk.POSITION.eq(s.POSITION))
            .join(nm).on(nm.SOURCE_NAME.eq(s.FROM_SOURCE_NAME), nm.TABLE_SCHEMA.eq(s.FROM_SCHEMA),
                nm.TABLE_NAME.eq(s.FROM_TABLE), nm.TO_SOURCE_NAME.eq(mk.TABLE_SOURCE_NAME),
                nm.TO_SCHEMA.eq(mk.TABLE_SCHEMA), nm.TO_TABLE.eq(mk.TABLE_NAME))
            .where(s.GRAPH_NAME.eq(graph))
            .and(atDepth(s.GRAPH_NAME, s.COORDINATE, depth));

        fillColumns(dsl, unionAll(keyColumns(dsl, graph, depth), primaryKeys, matchedKeys));
        var c = GRAPHITRON_JOIN_PATH_STEP_COLUMN;
        RuleText.prune(dsl, c, COLUMN_KEY, atDepth(c, depth), graph);
        RuleText.merge(dsl, c, COLUMN_KEY, COLUMN_KEY, COLUMN_COLUMNS, graph);
    }

    /** The selects' rows as one, each select naming the same columns in the same order. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Select<?> unionAll(Select<?>... selects) {
        Select union = selects[0];
        for (int i = 1; i < selects.length; i++) {
            union = union.unionAll((Select) selects[i]);
        }
        return union;
    }

    /**
     * Why each step of an occurrence at {@code depth} reaches what it does, then how many rows each of
     * its join paths reaches and, where a key fans one out with no condition of its own, at which step,
     * off the stage's reach rule files: every step a reason and every path a reach, so no reader takes
     * an absent row for a verdict.
     */
    private static void reach(DSLContext dsl, String graph, int depth) {
        var t = GRAPHITRON_JOIN_PATH_STEP_REACH;
        RuleText.stage(dsl, t, stepKey(t), with(stepKey(t), t.REACH_REASON), atDepth(t, depth),
            "graphitron", STAGE, "graphitron_join_path_step_reach_rule", graph, depth);
        var p = GRAPHITRON_JOIN_PATH_REACH;
        List<Field<?>> pathKey = List.of(p.GRAPH_NAME, p.COORDINATE, p.TARGET_TYPE);
        RuleText.stage(dsl, p, pathKey, with(pathKey, p.REACH, p.FILTERED), atDepth(p, depth),
            "graphitron", STAGE, "graphitron_join_path_reach_rule", graph, depth);
        var f = GRAPHITRON_JOIN_PATH_FAN_OUT;
        List<Field<?>> fanOutKey = List.of(f.GRAPH_NAME, f.COORDINATE, f.TARGET_TYPE);
        RuleText.stage(dsl, f, fanOutKey, with(fanOutKey, f.REACH, f.POSITION), atDepth(f, depth),
            "graphitron", STAGE, "graphitron_join_path_fan_out_rule", graph, depth);
    }

    /**
     * The primary or unique key each step of an occurrence at {@code depth} has on each of its sides,
     * off the stage's column key rule file: a row per step and side whose columns there are exactly a
     * key of that side's table.
     */
    private static void columnKey(DSLContext dsl, String graph, int depth) {
        var k = GRAPHITRON_JOIN_PATH_STEP_COLUMN_KEY;
        RuleText.stage(dsl, k, with(stepKey(k), k.SIDE),
            with(stepKey(k), k.SIDE, k.KEY_SOURCE_NAME, k.KEY_SCHEMA, k.KEY_TABLE, k.KEY_CONSTRAINT, k.KEY_SOURCE_REF,
                k.KEY_SCHEMA_REF, k.KEY_TABLE_REF, k.KEY_CONSTRAINT_REF),
            atDepth(k, depth), "graphitron", STAGE, "graphitron_join_path_step_column_key_rule", graph, depth);
    }

    /**
     * The first hop of each need of the occurrences at {@code depth}, off the stage's first hop rule
     * file: a row per need whose path opens on a step joining on columns with no condition, read
     * after the steps, their columns and their methods are merged.
     */
    private static void firstHop(DSLContext dsl, String graph, int depth) {
        var h = GRAPHITRON_OCCURRENCE_FIRST_HOP;
        List<Field<?>> key = List.of(h.GRAPH_NAME, h.COORDINATE, h.TARGET_TYPE);
        RuleText.stage(dsl, h, key, with(key, h.POSITION, h.HOPS), atDepth(h, depth),
            "graphitron", STAGE, "graphitron_occurrence_first_hop_rule", graph, depth);
    }

    /**
     * The column pairs of the steps riding a foreign key, written or inferred, for the occurrences at
     * {@code depth}.
     */
    private static Select<?> keyColumns(DSLContext dsl, String graph, int depth) {
        var s = GRAPHITRON_JOIN_PATH_STEP.as("s");
        var k = GRAPHITRON_JOIN_PATH_STEP_KEY.as("k");
        var fc = SQL_CONSTRAINT_COLUMN.as("fc");
        var rcc = SQL_REFERENTIAL_CONSTRAINT_COLUMN.as("rcc");
        var pc = SQL_CONSTRAINT_COLUMN.as("pc");
        var o = GRAPHITRON_OCCURRENCE.as("o");
        var f = GRAPHITRON_FIELD.as("f");
        var nv = GRAPHITRON_FIELD_TARGET.as("nv");
        var nt = GRAPHITRON_TYPE.as("nt");
        var a = GRAPHITRON_ARGUMENT.as("a");
        var at = GRAPHITRON_TYPE.as("at");
        Field<String> kSource = k.CONSTRAINT_SOURCE_NAME;
        Field<String> kSchema = k.CONSTRAINT_SCHEMA;
        Field<String> kTable = k.CONSTRAINT_TABLE;
        Field<String> kName = k.CONSTRAINT_NAME;
        Condition selfReferencing = s.FROM_SOURCE_NAME.eq(s.TO_SOURCE_NAME)
            .and(s.FROM_SCHEMA.eq(s.TO_SCHEMA)).and(s.FROM_TABLE.eq(s.TO_TABLE));
        Condition departsDeclaring = s.FROM_SOURCE_NAME.eq(kSource).and(s.FROM_SCHEMA.eq(kSchema))
            .and(s.FROM_TABLE.eq(kTable));
        // A key from a table to itself departs the declaring row where the field reads one row, or
        // the argument holds one value.
        Condition singleValued = f.COORDINATE.isNotNull()
                .and(condition(f.IS_LIST).or(nv.WRAPPER_TYPE_NAME.isNotNull()).not()
                    .or(nt.KIND.in("SCALAR", "ENUM")))
            .or(a.COORDINATE.isNotNull()
                .and(condition(a.IS_LIST).not().or(at.KIND.in("SCALAR", "ENUM"))));
        Condition onFrom = selfReferencing.not().and(departsDeclaring)
            .or(selfReferencing.and(singleValued));
        return dsl.select(s.GRAPH_NAME, s.COORDINATE, s.TARGET_TYPE, s.POSITION,
                fc.POSITION, s.FROM_SOURCE_NAME, s.FROM_SCHEMA, s.FROM_TABLE,
                when(onFrom, fc.COLUMN_NAME).otherwise(pc.COLUMN_NAME),
                s.TO_SOURCE_NAME, s.TO_SCHEMA, s.TO_TABLE,
                when(onFrom, pc.COLUMN_NAME).otherwise(fc.COLUMN_NAME))
            .from(s)
            .join(k).on(k.GRAPH_NAME.eq(s.GRAPH_NAME), k.COORDINATE.eq(s.COORDINATE),
                k.TARGET_TYPE.eq(s.TARGET_TYPE), k.POSITION.eq(s.POSITION))
            .join(fc).on(fc.SOURCE_NAME.eq(kSource), fc.TABLE_SCHEMA.eq(kSchema),
                fc.TABLE_NAME.eq(kTable), fc.CONSTRAINT_NAME.eq(kName))
            .join(rcc).on(rcc.SOURCE_NAME.eq(fc.SOURCE_NAME), rcc.TABLE_SCHEMA.eq(fc.TABLE_SCHEMA),
                rcc.TABLE_NAME.eq(fc.TABLE_NAME), rcc.CONSTRAINT_NAME.eq(fc.CONSTRAINT_NAME),
                rcc.POSITION.eq(fc.POSITION))
            .join(pc).on(pc.SOURCE_NAME.eq(rcc.REFERENCED_SOURCE_NAME),
                pc.TABLE_SCHEMA.eq(rcc.REFERENCED_SCHEMA), pc.TABLE_NAME.eq(rcc.REFERENCED_TABLE),
                pc.CONSTRAINT_NAME.eq(rcc.REFERENCED_CONSTRAINT_NAME),
                pc.POSITION.eq(rcc.REFERENCED_POSITION))
            .join(o).on(o.GRAPH_NAME.eq(s.GRAPH_NAME), o.COORDINATE.eq(s.COORDINATE),
                o.DEPTH.eq(depth))
            .leftJoin(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .leftJoin(nv).on(nv.GRAPH_NAME.eq(f.GRAPH_NAME), nv.TYPE_NAME.eq(f.TYPE_NAME),
                nv.FIELD_NAME.eq(f.FIELD_NAME))
            .leftJoin(nt).on(nt.GRAPH_NAME.eq(f.GRAPH_NAME), nt.TYPE_NAME.eq(f.NAMED_TYPE))
            .leftJoin(a).on(a.GRAPH_NAME.eq(o.GRAPH_NAME), a.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .leftJoin(at).on(at.GRAPH_NAME.eq(a.GRAPH_NAME), at.TYPE_NAME.eq(a.NAMED_TYPE))
            .where(s.GRAPH_NAME.eq(graph));
    }

    /**
     * Stages column pairs from {@code pairs}, whose columns are the step's key, the ordinal, and the
     * from and to table and column, each column referenced where it stands.
     */
    private static void fillColumns(DSLContext dsl, Select<?> pairs) {
        var p = pairs.asTable("p", "GRAPH_NAME", "COORDINATE", "TARGET_TYPE", "POSITION", "ORDINAL",
            "FROM_SOURCE_NAME", "FROM_SCHEMA", "FROM_TABLE", "FROM_COLUMN", "TO_SOURCE_NAME",
            "TO_SCHEMA", "TO_TABLE", "TO_COLUMN");
        var fcol = SQL_COLUMN.as("fcol");
        var tcol = SQL_COLUMN.as("tcol");
        Field<?>[] f = p.fields();
        @SuppressWarnings("unchecked") Field<String> fromSource = (Field<String>) f[5];
        @SuppressWarnings("unchecked") Field<String> fromSchema = (Field<String>) f[6];
        @SuppressWarnings("unchecked") Field<String> fromTable = (Field<String>) f[7];
        @SuppressWarnings("unchecked") Field<String> fromColumn = (Field<String>) f[8];
        @SuppressWarnings("unchecked") Field<String> toSource = (Field<String>) f[9];
        @SuppressWarnings("unchecked") Field<String> toSchema = (Field<String>) f[10];
        @SuppressWarnings("unchecked") Field<String> toTable = (Field<String>) f[11];
        @SuppressWarnings("unchecked") Field<String> toColumn = (Field<String>) f[12];
        RuleText.fill(dsl, GRAPHITRON_JOIN_PATH_STEP_COLUMN, COLUMN_KEY, COLUMN_COLUMNS,
            dsl.select(f[0], f[1], f[2], f[3], f[4], fromSource, fromSchema, fromTable,
                    fromColumn, toSource, toSchema, toTable, toColumn,
                    fcol.SOURCE_NAME, fcol.TABLE_SCHEMA, fcol.TABLE_NAME, fcol.COLUMN_NAME,
                    tcol.SOURCE_NAME, tcol.TABLE_SCHEMA, tcol.TABLE_NAME, tcol.COLUMN_NAME)
                .from(p)
                .leftJoin(fcol).on(fcol.SOURCE_NAME.eq(fromSource), fcol.TABLE_SCHEMA.eq(fromSchema),
                    fcol.TABLE_NAME.eq(fromTable), fcol.COLUMN_NAME.eq(fromColumn))
                .leftJoin(tcol).on(tcol.SOURCE_NAME.eq(toSource), tcol.TABLE_SCHEMA.eq(toSchema),
                    tcol.TABLE_NAME.eq(toTable), tcol.COLUMN_NAME.eq(toColumn)));
    }

    /** One condition method a condition element names, by its {@code code_method} key. */
    private record Method(String source, String className, String method, String descriptor) {}

    /** One declaration a condition step could call, with how exactly it takes each end. */
    private record Candidate(String source, String className, String method, String descriptor,
                             boolean fromExact, boolean toExact, String fromType, String toType) {}

    /** A condition element and the pair one of its steps stepped between. */
    private record Pair(Pos element, Tbl from, Tbl to) {}

    /**
     * The method each condition step joins or filters by: of the declarations its element names, the
     * one javac picks for the call the generator emits with the step's two tables. A declaration is
     * a candidate where it takes both, its own generated class or any table at each end; the pick is
     * the candidate exact at every end any candidate is exact at. A step none takes is
     * {@code CONDITION_NO_OVERLOAD_FOR_PAIR} at its element, naming each pair and every declaration
     * the element names; candidates exact at the two ends apart with none exact at both are
     * {@code CONDITION_OVERLOAD_TIE}, naming the competing declarations. The methods are staged and
     * pruned of the depth's rows the stage lacks.
     *
     * <p>The declarations an element names are the condition methods among the overloads of the code
     * reference written inside it, the reference's position having the element's as its parent.
     */
    private static void methods(DSLContext dsl, String graph, int depth,
            Defects found, List<WrittenStep> written, Map<DefectKey, String> defects) {
        var cr = GRAPHITRON_CODE_REFERENCE;
        var ae = GRAPHQL_AST_ENTRY;
        var o = GRAPHITRON_CODE_REFERENCE_OVERLOAD;
        var cm = CODE_CONDITION_METHOD;
        var named = new LinkedHashMap<Pos, List<Method>>();
        dsl.selectDistinct(ae.SOURCE_NAME, ae.PARENT_LINE, ae.PARENT_COLUMN, o.SOURCE_NAME,
                o.CLASS_NAME, o.METHOD_NAME, o.DESCRIPTOR)
            .from(cr)
            .join(ae).on(ae.GRAPH_NAME.eq(cr.GRAPH_NAME), ae.SOURCE_NAME.eq(cr.SOURCE_NAME),
                ae.SOURCE_LINE.eq(cr.SOURCE_LINE), ae.SOURCE_COLUMN.eq(cr.SOURCE_COLUMN))
            .join(o).on(o.GRAPH_NAME.eq(cr.GRAPH_NAME), o.COORDINATE.eq(cr.COORDINATE),
                o.DIRECTIVE_NAME.eq(cr.DIRECTIVE_NAME), o.ORDINAL.eq(cr.ORDINAL), o.OWNER.eq(cr.OWNER))
            .join(cm).on(cm.SOURCE_NAME.eq(o.SOURCE_NAME), cm.CLASS_NAME.eq(o.CLASS_NAME),
                cm.METHOD_NAME.eq(o.METHOD_NAME), cm.DESCRIPTOR.eq(o.DESCRIPTOR))
            .where(cr.GRAPH_NAME.eq(graph), ae.PARENT_LINE.isNotNull())
            .forEach(r -> named.computeIfAbsent(new Pos(r.value1(), r.value2(), r.value3()),
                x -> new ArrayList<>()).add(new Method(r.value4(), r.value5(), r.value6(), r.value7())));
        var byPair = new LinkedHashMap<Pair, List<WrittenStep>>();
        for (var step : written) {
            if (named.containsKey(step.element())) {
                byPair.computeIfAbsent(new Pair(step.element(), step.from(), step.to()),
                    x -> new ArrayList<>()).add(step);
            }
        }
        var rows = new ArrayList<Object[]>();
        var noOverload = new LinkedHashMap<Pos, TreeSet<String>>();
        var tied = new LinkedHashMap<Pos, TreeSet<String>>();
        for (var entry : byPair.entrySet()) {
            var pair = entry.getKey();
            var candidates = candidates(dsl, pair, named.get(pair.element()));
            String pairText = pair.from().name() + " to " + pair.to().name();
            if (candidates.isEmpty()) {
                noOverload.computeIfAbsent(pair.element(), x -> new TreeSet<>()).add(pairText);
                continue;
            }
            boolean anyFrom = candidates.stream().anyMatch(Candidate::fromExact);
            boolean anyTo = candidates.stream().anyMatch(Candidate::toExact);
            boolean anyBoth = candidates.stream().anyMatch(c -> c.fromExact() && c.toExact());
            if (anyFrom && anyTo && !anyBoth) {
                var competing = candidates.stream().filter(c -> c.fromExact() || c.toExact())
                    .sorted(Comparator.comparing(Candidate::descriptor)).toList();
                tied.computeIfAbsent(pair.element(), x -> new TreeSet<>()).add(pairText + ": "
                    + competing.stream().map(Steps::declaration).collect(Collectors.joining(", ")));
                continue;
            }
            for (var c : candidates) {
                if (c.fromExact() == anyFrom && c.toExact() == anyTo) {
                    for (var step : entry.getValue()) {
                        rows.add(new Object[] {graph, step.need().coordinate(), step.need().targetType(),
                            step.position(), c.source(), c.className(), c.method(), c.descriptor(),
                            c.source(), c.className(), c.method(), c.descriptor()});
                    }
                }
            }
        }
        noOverload.forEach((pos, pairs) -> defects.put(new DefectKey(pos, NO_OVERLOAD_FOR_PAIR),
            String.join("; ", withEarlier(found, pos, NO_OVERLOAD_FOR_PAIR, pairs))));
        tied.forEach((pos, details) -> defects.put(new DefectKey(pos, OVERLOAD_TIE),
            String.join("; ", withEarlier(found, pos, OVERLOAD_TIE, details))));
        var m = GRAPHITRON_JOIN_PATH_STEP_METHOD;
        var key = with(stepKey(m), m.METHOD_SOURCE_NAME, m.METHOD_CLASS_NAME, m.METHOD_NAME,
            m.METHOD_DESCRIPTOR);
        var columns = with(key, m.METHOD_SOURCE_REF, m.METHOD_CLASS_REF, m.METHOD_NAME_REF,
            m.METHOD_DESCRIPTOR_REF);
        fill(dsl, m, key, columns, rows);
        RuleText.prune(dsl, m, key, atDepth(m, depth), graph);
        RuleText.merge(dsl, m, key, key, columns, graph);
    }

    /**
     * {@code parts} with those of the detail an earlier depth of this reading found for {@code code}
     * at the element, which an occurrence there stepping it between other tables gave.
     */
    private static TreeSet<String> withEarlier(Defects found, Pos pos, String code, TreeSet<String> parts) {
        String earlier = found.found.get(new DefectKey(pos, code));
        if (earlier != null) {
            parts.addAll(List.of(earlier.split("; ")));
        }
        return parts;
    }

    /** The two-parameter declarations among a condition element's methods taking a pair's two tables. */
    private static List<Candidate> candidates(DSLContext dsl, Pair pair, List<Method> methods) {
        var ft = SQL_TABLE.as("ft");
        var tt = SQL_TABLE.as("tt");
        var dp = CODE_METHOD_PARAMETER.as("dp");
        var ap = CODE_METHOD_PARAMETER.as("ap");
        var xp = CODE_METHOD_PARAMETER.as("xp");
        return dsl.select(dp.SOURCE_NAME, dp.CLASS_NAME, dp.METHOD_NAME, dp.DESCRIPTOR,
                dp.ERASED_CLASS, ft.CLASS_FQN, ap.ERASED_CLASS, tt.CLASS_FQN,
                dp.PARAMETER_TYPE, ap.PARAMETER_TYPE)
            .from(dp)
            .join(ft).on(ft.SOURCE_NAME.eq(pair.from().source()), ft.TABLE_SCHEMA.eq(pair.from().schema()),
                ft.TABLE_NAME.eq(pair.from().name()))
            .join(tt).on(tt.SOURCE_NAME.eq(pair.to().source()), tt.TABLE_SCHEMA.eq(pair.to().schema()),
                tt.TABLE_NAME.eq(pair.to().name()))
            .join(ap).on(ap.SOURCE_NAME.eq(dp.SOURCE_NAME), ap.CLASS_NAME.eq(dp.CLASS_NAME),
                ap.METHOD_NAME.eq(dp.METHOD_NAME), ap.DESCRIPTOR.eq(dp.DESCRIPTOR), ap.POSITION.eq(1))
            .where(row(dp.SOURCE_NAME, dp.CLASS_NAME, dp.METHOD_NAME, dp.DESCRIPTOR).in(methods.stream()
                .map(m -> row(m.source(), m.className(), m.method(), m.descriptor())).toList()))
            .and(dp.POSITION.eq(0))
            .and(dp.ERASED_CLASS.eq(ft.CLASS_FQN).or(dp.ROLE.eq("TABLE_ANY")))
            .and(ap.ERASED_CLASS.eq(tt.CLASS_FQN).or(ap.ROLE.eq("TABLE_ANY")))
            .and(notExists(selectOne().from(xp).where(xp.SOURCE_NAME.eq(dp.SOURCE_NAME),
                xp.CLASS_NAME.eq(dp.CLASS_NAME), xp.METHOD_NAME.eq(dp.METHOD_NAME),
                xp.DESCRIPTOR.eq(dp.DESCRIPTOR), xp.POSITION.eq(2))))
            .fetch(r -> new Candidate(r.value1(), r.value2(), r.value3(), r.value4(),
                Objects.equals(r.value5(), r.value6()), Objects.equals(r.value7(), r.value8()),
                r.value9(), r.value10()));
    }

    /** A declaration quoted by its simple parameter types, the packages being noise in a message. */
    private static String declaration(Candidate c) {
        String packages = "([A-Za-z_$][A-Za-z0-9_$]*\\.)+";
        return c.method() + "(" + c.fromType().replaceAll(packages, "") + ", "
            + c.toType().replaceAll(packages, "") + ")";
    }

    /**
     * One parameter of a routine step, with what its name reads: whether an argMapping entry of the
     * {@code @routine} at {@code ordinal} names it, the argument that name heads, and the column.
     */
    private record Parameter(int position, String name, String boundTo, String argument,
                             Tbl column, String columnName, Integer ordinal, boolean written) {}

    /**
     * Where each routine step's parameters take their values: a column of the table the step departs
     * where its argMapping entry is {@code $source.<column>}, else the field occurrence's argument or
     * input field its entry lands on, or its own name where no entry names it. A parameter binding
     * neither is {@code PARAMETER_UNFILLED} at the {@code @routine}, naming the first such parameter;
     * one binding both binds nothing, and one whose entry lands nowhere is the entry's defect and binds
     * nothing either. The parameters and their subtypes are staged, pruned of the depth's rows the
     * stages lack leaf to root, a parameter whose kind changed with them, and merged root to leaf.
     */
    private static void parameters(DSLContext dsl, String graph, int depth,
                                   List<RoutineStep> routines, Map<DefectKey, String> defects) {
        var rows = new ArrayList<Object[]>();
        var columns = new ArrayList<Object[]>();
        var arguments = new ArrayList<Object[]>();
        var pairs = new ArrayList<Object[]>();
        var bound = new LinkedHashMap<List<Object>, List<Parameter>>();
        var landed = landings(dsl, graph);
        var named = arguments(dsl, graph);
        for (var call : routines) {
            var step = call.step();
            var key = List.<Object>of(step.element(), call.routine(), step.from(), step.claimCoordinate());
            var parameters = bound.computeIfAbsent(key,
                x -> binding(dsl, graph, step.element(), call.routine(), step.from(), step.claimCoordinate()));
            for (var p : parameters) {
                boolean column = p.columnName() != null;
                boolean argument = p.argument() != null;
                if (!column && !argument) {
                    defects.putIfAbsent(new DefectKey(step.element(), PARAMETER_UNFILLED), p.name());
                    continue;
                }
                if (column == argument) {
                    continue;
                }
                Landing landing = column || !p.written() ? null
                    : landed.get(List.of(step.need().coordinate(), p.ordinal(), p.name()));
                String occurrence = column ? null : p.written()
                    ? (landing == null ? null : landing.occurrence())
                    : named.get(List.of(step.need().coordinate(), p.name()));
                if (!column && occurrence == null) {
                    continue;
                }
                rows.add(new Object[] {graph, step.need().coordinate(), step.need().targetType(),
                    step.position(), p.position(), p.name(), column ? "COLUMN" : "ARGUMENT"});
                if (column) {
                    var t = p.column();
                    columns.add(new Object[] {graph, step.need().coordinate(), step.need().targetType(),
                        step.position(), p.position(), "COLUMN", t.source(), t.schema(), t.name(),
                        p.columnName(), t.source(), t.schema(), t.name(), p.columnName()});
                } else {
                    arguments.add(new Object[] {graph, step.need().coordinate(), step.need().targetType(),
                        step.position(), p.position(), "ARGUMENT", occurrence});
                }
                if (landing != null) {
                    pairs.add(new Object[] {graph, step.need().coordinate(), step.need().targetType(),
                        step.position(), p.position(), landing.pairCoordinate(), "routine", p.ordinal(),
                        landing.owner(), landing.targetKind(), p.name()});
                }
            }
        }
        var pp = GRAPHITRON_JOIN_PATH_STEP_PARAMETER;
        var ppKey = with(stepKey(pp), pp.PARAMETER_POSITION);
        var ppIdentity = with(ppKey, pp.KIND);
        var ppColumns = with(ppKey, pp.PARAMETER_NAME, pp.KIND);
        var pc = GRAPHITRON_JOIN_PATH_STEP_PARAMETER_COLUMN;
        var pcKey = with(stepKey(pc), pc.PARAMETER_POSITION);
        var pcColumns = with(pcKey, pc.KIND, pc.FROM_SOURCE_NAME, pc.FROM_SCHEMA, pc.FROM_TABLE, pc.FROM_COLUMN,
            pc.FROM_SOURCE_REF, pc.FROM_SCHEMA_REF, pc.FROM_TABLE_REF, pc.FROM_COLUMN_REF);
        var pa = GRAPHITRON_JOIN_PATH_STEP_PARAMETER_ARGUMENT;
        var paKey = with(stepKey(pa), pa.PARAMETER_POSITION);
        var paColumns = with(paKey, pa.KIND, pa.ARGUMENT_COORDINATE);
        var pr = GRAPHITRON_JOIN_PATH_STEP_PARAMETER_PAIR;
        var prKey = with(stepKey(pr), pr.PARAMETER_POSITION);
        var prColumns = with(prKey, pr.PAIR_COORDINATE, pr.DIRECTIVE_NAME, pr.ORDINAL, pr.OWNER, pr.TARGET_KIND,
            pr.TARGET_NAME);
        fill(dsl, pc, pcKey, pcColumns, columns);
        fill(dsl, pa, paKey, paColumns, arguments);
        fill(dsl, pr, prKey, prColumns, pairs);
        fill(dsl, pp, ppKey, ppColumns, rows);
        RuleText.prune(dsl, pr, prKey, atDepth(pr, depth), graph);
        RuleText.prune(dsl, pc, pcKey, atDepth(pc, depth), graph);
        RuleText.prune(dsl, pa, paKey, atDepth(pa, depth), graph);
        // A parameter whose kind changed is deleted with its old subtype row and inserted again, the
        // kind being what the subtype's foreign key pins.
        RuleText.prune(dsl, pp, ppIdentity, atDepth(pp, depth), graph);
        RuleText.merge(dsl, pp, ppKey, ppIdentity, ppColumns, graph);
        RuleText.merge(dsl, pc, pcKey, pcKey, pcColumns, graph);
        RuleText.merge(dsl, pa, paKey, paKey, paColumns, graph);
        RuleText.merge(dsl, pr, prKey, prKey, prColumns, graph);
    }

    /** Where one written {@code @routine} entry lands, and the pair it is, by the pair's own key. */
    private record Landing(String occurrence, String pairCoordinate, String owner, String targetKind) {}

    /**
     * The argument or input-field occurrence each written {@code @routine} entry lands on, keyed by the
     * call's occurrence, the application's ordinal and the parameter it names.
     */
    private static Map<List<Object>, Landing> landings(DSLContext dsl, String graph) {
        var l = GRAPHITRON_ARGMAPPING_LANDING_OCCURRENCE;
        var out = new java.util.HashMap<List<Object>, Landing>();
        dsl.select(l.CALL_COORDINATE, l.ORDINAL, l.TARGET_NAME, l.LANDING_COORDINATE, l.COORDINATE,
                l.OWNER, l.TARGET_KIND).from(l)
            .where(l.GRAPH_NAME.eq(graph), l.DIRECTIVE_NAME.eq("routine"), l.TARGET_KIND.eq("NAME"))
            .forEach(r -> out.put(List.of(r.value1(), r.value2(), r.value3()),
                new Landing(r.value4(), r.value5(), r.value6(), r.value7())));
        return out;
    }

    /** Each argument occurrence, keyed by the field occurrence it is under and its name. */
    private static Map<List<Object>, String> arguments(DSLContext dsl, String graph) {
        var o = GRAPHITRON_OCCURRENCE;
        var out = new java.util.HashMap<List<Object>, String>();
        dsl.select(o.PARENT_COORDINATE, o.NAME, o.COORDINATE).from(o)
            .where(o.GRAPH_NAME.eq(graph), o.KIND.eq("FIELD_ARGUMENT"))
            .forEach(r -> out.put(List.of(r.value1(), r.value2()), r.value3()));
        return out;
    }

    /**
     * What each parameter of {@code routine} reads at the {@code @routine} written at {@code element},
     * called from {@code from} on the field {@code claimCoordinate} names: the name its argMapping
     * entry binds it to, the argument that name heads and the column of {@code from} it spells.
     */
    private static List<Parameter> binding(DSLContext dsl, String graph, Pos element, Tbl routine,
                                           Tbl from, String claimCoordinate) {
        var sp = SQL_ROUTINE_PARAMETER.as("sp");
        var da = GRAPHQL_DIRECTIVE_APPLICATION.as("da");
        var ams = GRAPHITRON_ARGMAPPING_SITE.as("ams");
        var am = GRAPHITRON_AST_ARGMAPPING_PAIR_ENTRY.as("am");
        var pr = GRAPHITRON_ARGMAPPING_PAIR.as("pr");
        var f = GRAPHITRON_FIELD.as("f");
        var a = GRAPHQL_ARGUMENT.as("a");
        var c = SQL_COLUMN.as("c");
        return dsl.select(sp.POSITION, sp.JOOQ_NAME, coalesce(am.BOUND_TO, sp.JOOQ_NAME),
                a.ARGUMENT_NAME, c.COLUMN_NAME, da.ORDINAL, am.BOUND_TO.isNotNull())
            .from(sp)
            .leftJoin(da).on(da.GRAPH_NAME.eq(graph), da.SOURCE_NAME.eq(element.source()),
                da.SOURCE_LINE.eq(element.line()), da.SOURCE_COLUMN.eq(element.column()),
                da.DIRECTIVE_NAME.eq("routine"))
            .leftJoin(ams).on(ams.GRAPH_NAME.eq(da.GRAPH_NAME), ams.COORDINATE.eq(da.COORDINATE),
                ams.DIRECTIVE_NAME.eq("routine"), ams.ORDINAL.eq(da.ORDINAL))
            .leftJoin(am).on(am.GRAPH_NAME.eq(ams.GRAPH_NAME), am.SOURCE_NAME.eq(ams.SOURCE_NAME),
                am.SOURCE_LINE.eq(ams.SOURCE_LINE), am.SOURCE_COLUMN.eq(ams.SOURCE_COLUMN),
                am.TARGET_KIND.eq("NAME"), am.TARGET_NAME.eq(sp.JOOQ_NAME))
            .leftJoin(pr).on(pr.GRAPH_NAME.eq(am.GRAPH_NAME), pr.SOURCE_NAME.eq(am.SOURCE_NAME),
                pr.SOURCE_LINE.eq(am.SOURCE_LINE), pr.SOURCE_COLUMN.eq(am.SOURCE_COLUMN),
                pr.POSITION.eq(am.POSITION))
            .leftJoin(f).on(f.GRAPH_NAME.eq(graph), f.COORDINATE.eq(claimCoordinate))
            .leftJoin(a).on(a.GRAPH_NAME.eq(f.GRAPH_NAME), a.TYPE_NAME.eq(f.TYPE_NAME),
                a.FIELD_NAME.eq(f.FIELD_NAME), a.ARGUMENT_NAME.eq(coalesce(am.ROOT_NAME, sp.JOOQ_NAME)))
            .leftJoin(c).on(c.SOURCE_NAME.eq(from.source()), c.TABLE_SCHEMA.eq(from.schema()),
                c.TABLE_NAME.eq(from.name()), pr.CONTEXT.eq("SOURCE"),
                c.COLUMN_NAME_UPPER.eq(am.TAIL_NAME_UPPER))
            .where(sp.SOURCE_NAME.eq(routine.source()), sp.TABLE_SCHEMA.eq(routine.schema()),
                sp.ROUTINE_NAME.eq(routine.name()))
            .fetch(r -> new Parameter(r.value1(), r.value2(), r.value3(), r.value4(), from, r.value5(),
                r.value6(), Boolean.TRUE.equals(r.value7())));
    }

    /**
     * The path of each need whose walk took every written step without stopping and ended on its
     * target, any table where the target has none, with the claim it followed; a walk ending off its
     * target is {@code NO_ROUTE_TO_TARGET} at the element of its last step. The claimed rows and the
     * join paths are staged, the paths derived from the staged join paths, and the three pruned of
     * this stage's slice of the depth, the written and inherited paths, leaf to root and merged root
     * to leaf.
     */
    private static void paths(DSLContext dsl, String graph, int depth,
                              java.util.Collection<Walk> walks, Map<DefectKey, String> defects) {
        var joins = new ArrayList<Object[]>();
        var claims = new ArrayList<Object[]>();
        for (var walk : walks) {
            if (walk.stopped) {
                continue;
            }
            var end = walk.at;
            if (walk.landing != null && !walk.landing.equals(end)) {
                if (walk.lastElement != null) {
                    defects.putIfAbsent(new DefectKey(walk.lastElement, NO_ROUTE_TO_TARGET), null);
                }
                continue;
            }
            var need = walk.need;
            joins.add(new Object[] {graph, need.coordinate(), need.targetType(), JOIN, end.source(),
                end.schema(), end.name(), end.source(), end.schema(), end.name(), walk.origin});
            claims.add(new Object[] {graph, need.coordinate(), need.targetType(), walk.claimCoordinate,
                walk.claimTarget, graph, walk.claimCoordinate, walk.claimTarget});
        }
        var c = GRAPHITRON_JOIN_PATH_CLAIMED;
        List<Field<?>> key = List.of(c.GRAPH_NAME, c.COORDINATE, c.TARGET_TYPE);
        var columns = with(key, c.CLAIM_COORDINATE, c.CLAIM_TARGET_TYPE, c.CLAIM_GRAPH_REF,
            c.CLAIM_COORDINATE_REF, c.CLAIM_TARGET_TYPE_REF);
        fill(dsl, c, key, columns, claims);
        fill(dsl, GRAPHITRON_JOIN_PATH, Paths.JOIN_KEY, Paths.JOIN_STAGED, joins);
        Paths.fillJoinPaths(dsl);
        RuleText.prune(dsl, c, key, atDepth(c, depth), graph);
        Paths.pruneJoinPaths(dsl, graph, depth, List.of("WRITTEN", "INHERITED"));
        Paths.mergeJoinPaths(dsl, graph);
        RuleText.merge(dsl, c, key, key, columns, graph);
    }

    /** Why a condition alone taking any table as its second parameter moves nowhere. */
    static final String WILDCARD_ARRIVAL = "the condition's second parameter takes any table, so the"
        + " path does not say where it arrives; type the parameter with the table it joins to";

    /**
     * Gives {@code NO_ROUTE_FROM_DEPARTURE} its reason where the element is a condition alone whose
     * method's second parameter takes any table, {@code Table<?>} or {@code TableLike<?>}: a
     * condition alone arrives where its second parameter says, and such a parameter says nowhere.
     * That shape is not supported, so it stays the defect, with the remedy in its detail.
     */
    private static void wildcardArrivals(DSLContext dsl, String graph, Map<DefectKey, String> defects) {
        var cr = GRAPHITRON_CODE_REFERENCE;
        var ae = GRAPHQL_AST_ENTRY;
        var o = GRAPHITRON_CODE_REFERENCE_OVERLOAD;
        var cm = CODE_CONDITION_METHOD;
        var ap = CODE_METHOD_PARAMETER;
        var k = GRAPHITRON_PATH_ELEMENT_WRITTEN_KEY;
        var pk = GRAPHITRON_PATH_ELEMENT_WRITTEN_PRIMARY_KEY;
        var t = GRAPHITRON_PATH_ELEMENT_TABLE;
        for (var key : List.copyOf(defects.keySet())) {
            if (!key.code().equals(NO_ROUTE_FROM_DEPARTURE)) {
                continue;
            }
            var pos = key.pos();
            // A condition method among the overloads of the code reference written inside the element.
            boolean wildcard = dsl.fetchExists(dsl.selectOne().from(ae)
                .join(cr).on(cr.GRAPH_NAME.eq(ae.GRAPH_NAME), cr.SOURCE_NAME.eq(ae.SOURCE_NAME),
                    cr.SOURCE_LINE.eq(ae.SOURCE_LINE), cr.SOURCE_COLUMN.eq(ae.SOURCE_COLUMN))
                .join(o).on(o.GRAPH_NAME.eq(cr.GRAPH_NAME), o.COORDINATE.eq(cr.COORDINATE),
                    o.DIRECTIVE_NAME.eq(cr.DIRECTIVE_NAME), o.ORDINAL.eq(cr.ORDINAL), o.OWNER.eq(cr.OWNER))
                .join(cm).on(cm.SOURCE_NAME.eq(o.SOURCE_NAME), cm.CLASS_NAME.eq(o.CLASS_NAME),
                    cm.METHOD_NAME.eq(o.METHOD_NAME), cm.DESCRIPTOR.eq(o.DESCRIPTOR))
                .join(ap).on(ap.SOURCE_NAME.eq(o.SOURCE_NAME), ap.CLASS_NAME.eq(o.CLASS_NAME),
                    ap.METHOD_NAME.eq(o.METHOD_NAME), ap.DESCRIPTOR.eq(o.DESCRIPTOR),
                    ap.POSITION.eq(1), ap.ROLE.eq("TABLE_ANY"))
                .where(ae.GRAPH_NAME.eq(graph), ae.SOURCE_NAME.eq(pos.source()),
                    ae.PARENT_LINE.eq(pos.line()), ae.PARENT_COLUMN.eq(pos.column()))
                .andNotExists(selectOne().from(k).where(k.GRAPH_NAME.eq(graph),
                    k.SOURCE_NAME.eq(pos.source()), k.SOURCE_LINE.eq(pos.line()),
                    k.SOURCE_COLUMN.eq(pos.column())))
                .andNotExists(selectOne().from(pk).where(pk.GRAPH_NAME.eq(graph),
                    pk.SOURCE_NAME.eq(pos.source()), pk.SOURCE_LINE.eq(pos.line()),
                    pk.SOURCE_COLUMN.eq(pos.column())))
                .andNotExists(selectOne().from(t).where(t.GRAPH_NAME.eq(graph),
                    t.SOURCE_NAME.eq(pos.source()), t.SOURCE_LINE.eq(pos.line()),
                    t.SOURCE_COLUMN.eq(pos.column()))));
            if (wildcard) {
                defects.put(key, WILDCARD_ARRIVAL);
            }
        }
    }

    /**
     * Stages the walk's defects {@code found} holds, every depth's, pruning this stage's defects the
     * stage table lacks: the stage's last statement, after its last depth.
     */
    public static void writeDefects(DSLContext dsl, String graph, Defects found) {
        var spellings = unresolvedSpellings(dsl, graph, found);
        var reasons = noRouteReasons(dsl, graph, found);
        var rows = new ArrayList<Object[]>();
        found.found.forEach((k, detail) -> rows.add(new Object[] {graph, k.pos().source(), k.pos().line(),
            k.pos().column(), k.code(),
            detail != null ? detail : k.code().equals(ELEMENT_UNRESOLVED) ? spellings.get(k.pos())
                : k.code().equals(NO_ROUTE_FROM_DEPARTURE) ? reasons.get(k.pos()) : null, STAGE}));
        RuleText.fill(dsl, GRAPHITRON_ENTRY_DEFECT, EntryDefects.STAGE_KEY, EntryDefects.DEFECT_COLUMNS, rows);
        EntryDefects.stage(dsl, graph, STAGE);
    }

    /**
     * Why each element the walk reports {@code NO_ROUTE_FROM_DEPARTURE} at moves nowhere, by its
     * position, where its key leads to another table than the one it names beside it, or is a primary
     * key not taken there. The first in order where it has several. Read only where the walk reported one.
     */
    private static Map<Pos, String> noRouteReasons(DSLContext dsl, String graph, Defects found) {
        var out = new LinkedHashMap<Pos, String>();
        if (found.found.keySet().stream().noneMatch(k -> k.code().equals(NO_ROUTE_FROM_DEPARTURE))) {
            return out;
        }
        dsl.selectFrom(RuleText.table(dsl, "graphitron", STAGE, "graphitron_join_path_no_route_detail_rule", graph))
            .forEach(r -> out.merge(new Pos(r.get("SOURCE_NAME", String.class), r.get("ELEMENT_LINE", Integer.class),
                r.get("ELEMENT_COLUMN", Integer.class)), r.get("DETAIL", String.class),
                (one, other) -> one.compareTo(other) <= 0 ? one : other));
        return out;
    }

    /**
     * What each element the walk reports {@code ELEMENT_UNRESOLVED} at names, as written, by its
     * position: the detail that tells the author which name was not found. Read only where the walk
     * reported one.
     */
    private static Map<Pos, String> unresolvedSpellings(DSLContext dsl, String graph, Defects found) {
        var positions = found.found.keySet().stream()
            .filter(k -> k.code().equals(ELEMENT_UNRESOLVED))
            .map(DefectKey::pos)
            .collect(Collectors.toSet());
        var out = new LinkedHashMap<Pos, String>();
        if (positions.isEmpty()) {
            return out;
        }
        dsl.selectFrom(RuleText.table(dsl, "graphitron", STAGE, "graphitron_join_path_element_spelling_rule", graph))
            .forEach(r -> {
                var pos = new Pos(r.get("SOURCE_NAME", String.class), r.get("ELEMENT_LINE", Integer.class),
                    r.get("ELEMENT_COLUMN", Integer.class));
                if (positions.contains(pos)) {
                    out.put(pos, r.get("SPELLING", String.class));
                }
            });
        return out;
    }

    /**
     * Stages {@code rows}, each holding {@code columns}' values in their order, one row per
     * {@code key}, the last given, as an upsert of them in order would leave it.
     */
    private static void fill(DSLContext dsl, Table<?> table, List<? extends Field<?>> key,
                             List<? extends Field<?>> columns, List<Object[]> rows) {
        var byKey = new LinkedHashMap<List<Object>, Object[]>();
        for (var row : rows) {
            var k = new ArrayList<Object>(key.size());
            for (var f : key) {
                k.add(row[columns.indexOf(f)]);
            }
            byKey.put(k, row);
        }
        RuleText.fill(dsl, table, key, columns, new ArrayList<>(byKey.values()));
    }

    /** The key a subtype of the step shares with it, read off {@code table} by name. */
    private static List<Field<?>> stepKey(Table<?> table) {
        return List.of(table.field("GRAPH_NAME"), table.field("COORDINATE"), table.field("TARGET_TYPE"),
            table.field("POSITION"));
    }

    private static List<Field<?>> with(List<Field<?>> head, Field<?>... tail) {
        return Stream.concat(head.stream(), Stream.of(tail)).toList();
    }

    private static Tbl tbl(Record row, String source, String schema, String name) {
        String n = row.get(name, String.class);
        return n == null ? null : new Tbl(row.get(source, String.class), row.get(schema, String.class), n);
    }

    private static Object[] concat(Object[] head, Object... tail) {
        var out = new Object[head.length + tail.length];
        System.arraycopy(head, 0, out, 0, head.length);
        System.arraycopy(tail, 0, out, head.length, tail.length);
        return out;
    }
}
