package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_HANDED_CLASS;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_HANDED_RECORD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_OBJECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_PRECEDENCE;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * Writes {@code graphitron_occurrence_source_claim} and its subtypes: what each rule claims an
 * occurrence's values come from, one rule file per rule stating the claim's tables or class, the
 * claim derived from them; staged by the stage owning the rule, which prunes only its own rules'
 * rows.
 *
 * <p>Two stages own the rows, by rule. The {@code occurrence-source-claims} stage writes the rules
 * that read nothing a depth writes, for the whole graph ahead of {@link OccurrenceDepths}; the depth
 * loop writes the rules that read the parent's rows, a depth at a time, before
 * {@link OccurrenceSources} states the sources the claims that take effect name.
 */
public final class OccurrenceSourceClaims {

    private OccurrenceSourceClaims() {}

    /**
     * One rule: its name and the kind it claims. Its file sits in the folder of the stage its
     * precedence row says owns it, so a rule filed under another stage fails to load, and states the
     * claim's detail, the tables or the class the rule claims; the claim is derived from the staged
     * details.
     */
    private record Rule(String name, String kind) {

        /** The rule's file. */
        String file() {
            var snake = new StringBuilder();
            for (char c : name.toCharArray()) {
                snake.append(Character.isUpperCase(c) ? "_" + Character.toLowerCase(c) : String.valueOf(c));
            }
            return "graphitron_occurrence_source_claim_" + snake + "_rule";
        }
    }

    /** The stage writing the rules that read nothing a depth writes: the starts, the overrides and the parent field's statics. */
    private static final String AHEAD = "occurrence-source-claims";

    /** The stage writing the rules that read the parent occurrence's rows, which the depth above wrote. */
    private static final String PER_DEPTH = "occurrence-depths";

    /** The rules {@code stage} owns, as {@code graphitron_occurrence_source_precedence} states them. */
    private static List<Rule> rules(DSLContext dsl, String stage) {
        var p = GRAPHITRON_OCCURRENCE_SOURCE_PRECEDENCE;
        return dsl.select(p.RULE, p.KIND).from(p).where(p.OWNER_STAGE.eq(stage)).orderBy(p.PRIORITY)
            .fetch(r -> new Rule(r.value1(), r.value2()));
    }

    /**
     * The stage: the class each field hands back and the tables it is a record of, which the rules
     * under such a field read by its key; then the claims of the rules that read nothing a depth
     * writes, for the whole graph.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        writeHanded(dsl, graph, touchedAt);
        stage(dsl, graph, null, AHEAD, rules(dsl, AHEAD));
    }

    /**
     * The claims of the rules that read the parent's rows, for the occurrences at {@code depth}, the
     * depth's rows of those rules holding exactly this reading's once it returns, so the sources read
     * only this reading's.
     */
    public static void writeDepth(DSLContext dsl, String graph, int depth) {
        stage(dsl, graph, depth, PER_DEPTH, rules(dsl, PER_DEPTH));
    }

    /**
     * The handed classes, then the tables they are records of, each from its rule file of the stage's
     * folder and swept of what this reading did not state.
     */
    private static void writeHanded(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var h = GRAPHITRON_FIELD_HANDED_CLASS;
        RuleText.write(dsl, h, List.of(h.GRAPH_NAME, h.TYPE_NAME, h.FIELD_NAME),
            List.of(h.GRAPH_NAME, h.TYPE_NAME, h.FIELD_NAME, h.CLASS_NAME, h.TOUCHED_AT),
            "graphitron", AHEAD, "graphitron_field_handed_class_rule", graph, touchedAt);
        dsl.deleteFrom(h).where(h.GRAPH_NAME.eq(graph)).and(h.TOUCHED_AT.ne(touchedAt)).execute();
        var t = GRAPHITRON_FIELD_HANDED_RECORD;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.TYPE_NAME, t.FIELD_NAME, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA,
                t.TABLE_NAME),
            List.of(t.GRAPH_NAME, t.TYPE_NAME, t.FIELD_NAME, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME,
                t.TOUCHED_AT),
            "graphitron", AHEAD, "graphitron_field_handed_record_rule", graph, touchedAt);
        dsl.deleteFrom(t).where(t.GRAPH_NAME.eq(graph)).and(t.TOUCHED_AT.ne(touchedAt)).execute();
    }

    /** The claim's columns, as its stage derives them, and its key. */
    private static final List<Field<?>> CLAIM_COLUMNS = List.of(GRAPHITRON_OCCURRENCE_SOURCE_CLAIM.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_SOURCE_CLAIM.COORDINATE, GRAPHITRON_OCCURRENCE_SOURCE_CLAIM.RULE,
        GRAPHITRON_OCCURRENCE_SOURCE_CLAIM.KIND, GRAPHITRON_OCCURRENCE_SOURCE_CLAIM.PRIORITY);
    private static final List<Field<?>> CLAIM_KEY = List.of(GRAPHITRON_OCCURRENCE_SOURCE_CLAIM.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_SOURCE_CLAIM.COORDINATE, GRAPHITRON_OCCURRENCE_SOURCE_CLAIM.RULE);

    /** The table side's columns, in its rule files' select lists' order, and its key. */
    private static final List<Field<?>> TABLE_COLUMNS = List.of(GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE.COORDINATE, GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE.RULE,
        GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE.KIND, GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE.TABLE_SOURCE_NAME,
        GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE.TABLE_SCHEMA, GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE.TABLE_NAME,
        GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE.BASIS);
    private static final List<Field<?>> TABLE_KEY = List.of(GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE.COORDINATE, GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE.RULE,
        GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE.TABLE_SOURCE_NAME, GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE.TABLE_SCHEMA,
        GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE.TABLE_NAME);

    /** The object side's columns, in its rule files' select lists' order, and its key. */
    private static final List<Field<?>> OBJECT_COLUMNS = List.of(GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_OBJECT.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_OBJECT.COORDINATE, GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_OBJECT.RULE,
        GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_OBJECT.KIND, GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_OBJECT.CLASS_NAME);
    private static final List<Field<?>> OBJECT_KEY = List.of(GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_OBJECT.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_OBJECT.COORDINATE, GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_OBJECT.RULE);

    /**
     * The claims of {@code rules}, at {@code depth} or for the whole graph where it is null: each
     * detail level staged from its kind's rules' files, a statement per rule, the claim derived from
     * the staged details with each rule's priority, then the three pruned leaf to root among the rows
     * of the rules each holds and merged root to leaf, so a claim an unchanged reading states again is
     * not written. A rule's kind is fixed, so a detail level holds rows of its kind's rules alone.
     * Each file filters by the graph, {@code ?1}, and a rule written a depth at a time reads the depth
     * as {@code ?2}.
     */
    private static void stage(DSLContext dsl, String graph, Integer depth, String stage, List<Rule> rules) {
        var tables = rules.stream().filter(r -> r.kind().equals("TABLE")).toList();
        var objects = rules.stream().filter(r -> r.kind().equals("OBJECT")).toList();
        var c = GRAPHITRON_OCCURRENCE_SOURCE_CLAIM;
        var t = GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_TABLE;
        var b = GRAPHITRON_OCCURRENCE_SOURCE_CLAIM_OBJECT;
        Object[] parameters = depth == null ? new Object[] {graph} : new Object[] {graph, depth};
        RuleText.fill(dsl, t, TABLE_KEY, TABLE_COLUMNS, "graphitron", stage,
            tables.stream().map(Rule::file).toList(), tables.stream().map(r -> parameters).toList());
        RuleText.fill(dsl, b, OBJECT_KEY, OBJECT_COLUMNS, "graphitron", stage,
            objects.stream().map(Rule::file).toList(), objects.stream().map(r -> parameters).toList());
        var p = GRAPHITRON_OCCURRENCE_SOURCE_PRECEDENCE.as("p");
        var q = GRAPHITRON_OCCURRENCE_SOURCE_PRECEDENCE.as("q");
        RuleText.fill(dsl, c, CLAIM_KEY, CLAIM_COLUMNS, dsl
            .selectDistinct(at("s", c.GRAPH_NAME), at("s", c.COORDINATE), at("s", c.RULE), at("s", c.KIND),
                p.PRIORITY)
            .from(RuleText.staged(t).as("s"))
            .join(p).on(p.RULE.eq(at("s", c.RULE)))
            .unionAll(dsl
                .select(at("o", c.GRAPH_NAME), at("o", c.COORDINATE), at("o", c.RULE), at("o", c.KIND), q.PRIORITY)
                .from(RuleText.staged(b).as("o"))
                .join(q).on(q.RULE.eq(at("o", c.RULE)))));
        RuleText.prune(dsl, b, OBJECT_KEY, owned(b, objects, depth), graph);
        RuleText.prune(dsl, t, TABLE_KEY, owned(t, tables, depth), graph);
        RuleText.prune(dsl, c, CLAIM_KEY, owned(c, rules, depth), graph);
        RuleText.merge(dsl, c, CLAIM_KEY, CLAIM_KEY, CLAIM_COLUMNS, graph);
        RuleText.merge(dsl, t, TABLE_KEY, TABLE_KEY, TABLE_COLUMNS, graph);
        RuleText.merge(dsl, b, OBJECT_KEY, OBJECT_KEY, OBJECT_COLUMNS, graph);
    }

    /** {@code column} of the stage table under {@code alias}, typed as the target's. */
    private static <T> Field<T> at(String alias, Field<T> column) {
        return field(name(alias, column.getName()), column.getDataType());
    }

    /** The rows of {@code target} that {@code rules} claim, at {@code depth} or at any where it is null. */
    private static Condition owned(Table<?> target, List<Rule> rules, Integer depth) {
        return target.field("RULE", String.class).in(rules.stream().map(Rule::name).toList())
            .and(OccurrenceProducers.atDepth(target.field("GRAPH_NAME", String.class),
                target.field("COORDINATE", String.class), depth));
    }
}
