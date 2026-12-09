package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.jooq.impl.SQLDataType;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONFIGURATION_DEFECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_LINT_EXCLUDED_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_SUPPRESSED_DEFECT_CODE;
import static org.jooq.impl.DSL.noCondition;

/**
 * The writer of {@code graphitron_configuration_defect}, the defects a graph's configuration has at
 * the parameter each is about, and the {@code graphitron_defect} rows above them; and the
 * {@code configuration} stage of the graphitron anchor phase, which judges the {@code <lint>} block
 * and the session.
 *
 * <p>The stage writes the warning codes the lint block silences, {@code graphitron_suppressed_defect_code},
 * which every reader of a stored warning reads to drop a silenced one, and the declarations the lint
 * block's excluded types match, {@code graphitron_lint_excluded_element}, which the
 * {@code lint-findings} stage reads, then the defects of the lint block and the session as its last
 * statement. It reads the configuration, the declared vocabularies and the element entries, so it
 * only has to run before {@code lint-findings}. The {@code tenant-columns}
 * stage raises the tenant column's defects through {@link #write} from a rule of its own.
 */
public final class ConfigurationDefects {

    private ConfigurationDefects() {}

    /** The stage's {@code meta_stage} name, which its rows carry. */
    public static final String STAGE = "configuration";

    private static final String GATHERER = "graphitron";

    /** What a row is pruned and merged on: its key. */
    private static final List<Field<?>> IDENTITY = List.of(GRAPHITRON_CONFIGURATION_DEFECT.GRAPH_NAME,
        GRAPHITRON_CONFIGURATION_DEFECT.PARAMETER, GRAPHITRON_CONFIGURATION_DEFECT.CODE,
        GRAPHITRON_CONFIGURATION_DEFECT.STAGE);

    /** The stage table's key: the row's, and the place and kind the relation generates, which the supertype reads. */
    private static final List<Field<?>> STAGE_KEY = List.of(GRAPHITRON_CONFIGURATION_DEFECT.GRAPH_NAME,
        GRAPHITRON_CONFIGURATION_DEFECT.PARAMETER, GRAPHITRON_CONFIGURATION_DEFECT.CODE,
        GRAPHITRON_CONFIGURATION_DEFECT.STAGE, GRAPHITRON_CONFIGURATION_DEFECT.PLACE,
        GRAPHITRON_CONFIGURATION_DEFECT.KIND);

    /** The columns a rule's select list names, in order: the relation's, and the supertype's detail. */
    private static final List<Field<?>> COLUMNS = List.of(GRAPHITRON_CONFIGURATION_DEFECT.GRAPH_NAME,
        GRAPHITRON_CONFIGURATION_DEFECT.PARAMETER, GRAPHITRON_CONFIGURATION_DEFECT.CODE,
        GRAPHITRON_CONFIGURATION_DEFECT.STAGE, DefectSupertype.DETAIL);

    /**
     * The configuration stage: the silenced codes and the excluded declarations, then the lint
     * block's and the session's defects.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime readAt) {
        var s = GRAPHITRON_SUPPRESSED_DEFECT_CODE;
        RuleText.stage(dsl, s, List.of(s.GRAPH_NAME, s.CODE), List.of(s.GRAPH_NAME, s.CODE),
            noCondition(), GATHERER, STAGE, "graphitron_suppressed_defect_code_rule", graph);
        var x = GRAPHITRON_LINT_EXCLUDED_ELEMENT;
        List<Field<?>> excluded = List.of(x.GRAPH_NAME, x.SOURCE_NAME, x.SOURCE_LINE, x.SOURCE_COLUMN);
        RuleText.stage(dsl, x, excluded, excluded, noCondition(), GATHERER, STAGE,
            "graphitron_lint_excluded_element_rule", graph);
        write(dsl, graph, STAGE, "graphitron_configuration_defect_rule");
    }

    /**
     * Writes {@code stage}'s configuration defects in the graph from its {@code rule}, pruning the
     * ones the reading no longer states, the supertype's rows and their details with them. The rule
     * yields a row per part of a defect's detail, numbered: the defect is its rows' parameter, code
     * and stage, and each row's detail one part of it.
     */
    public static void write(DSLContext dsl, String graph, String stage, String rule) {
        var c = GRAPHITRON_CONFIGURATION_DEFECT;
        var r = RuleText.table(GATHERER, stage, rule, graph).as("r");
        RuleText.fill(dsl, c, STAGE_KEY, COLUMNS, List.of());
        dsl.insertInto(RuleText.staged(c))
            .columns(COLUMNS.stream().map(column -> DSL.field(DSL.name(column.getName()))).toList())
            .select(DSL.selectDistinct(ruleColumn("GRAPH_NAME"), ruleColumn("PARAMETER"),
                    ruleColumn("CODE"), ruleColumn("STAGE"), DSL.castNull(SQLDataType.VARCHAR))
                .from(r))
            .execute();
        var e = RuleText.staged(c).as("e");
        var key = List.of("GRAPH_NAME", "PARAMETER", "CODE", "STAGE");
        var parts = DSL.select(DSL.field(DSL.name("e", "GRAPH_NAME")), DSL.field(DSL.name("e", "PLACE")),
                DSL.field(DSL.name("e", "CODE")), DSL.field(DSL.name("e", "STAGE")), ruleColumn("PART"),
                ruleColumn("DETAIL"))
            .from(r)
            .join(e).on(DSL.and(key.stream()
                .map(k -> DSL.field(DSL.name("e", k)).eq(ruleColumn(k)))
                .toList()));
        DefectSupertype.stage(dsl, graph, stage, c, IDENTITY, IDENTITY, parts);
    }

    /** One column of the rule's rows, read by name as H2 folds it. */
    private static Field<Object> ruleColumn(String name) {
        return DSL.field(DSL.name("r", name));
    }
}
