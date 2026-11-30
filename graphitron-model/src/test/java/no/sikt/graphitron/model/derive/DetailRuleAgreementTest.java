package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.ReadsWholePopulation;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.table;

/**
 * Each detail rule and the stage rule raising the defects it details give one answer, on every graph
 * the fact documents capture.
 *
 * <p>A stage states its detail logic twice: in a detail rule, read by the writer of the detail rows,
 * and again in a CTE of the rule raising the defect. The defect is written first, since a detail row
 * hangs off it by foreign key, and no view may read a view, so the raising rule cannot read the
 * detail rule and copies it instead. Nothing in the schema holds the two equal; this test does, over
 * what the stages stored. {@link StageAnswerAgreementTest} holds each stored relation equal to the
 * rule views writing it, and a stage writing from a rule file of its own writes what the file says,
 * so the stored rows stand for both rules here.
 *
 * <p>One direction is the schema's: a detail row's foreign key names its defect, so a detail rule
 * yielding a row its stage does not raise leaves a row its writer cannot store, and the stage answer
 * fails on it. The other is this test's: a defect a stage raises under a detailed code, with no
 * detail row, names none.
 */
@ReadsWholePopulation
public class DetailRuleAgreementTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * A detail rule, the stage writing it and the relation it writes, and the defects of that stage it
     * details: their codes, and where the stage raises a code at sites the detail rule does not cover,
     * the condition on the stored defect saying which. Named rather than read off
     * {@code meta_stage_rule}, which declares rule views and not a stage's rule files.
     */
    record Copy(String detailRule, String stage, String relation, Set<String> codes, Condition copied) {}

    static final List<Copy> COPIES = List.of(
        new Copy("graphitron_argmapping_pair_entry_defect_pair_rule", "argmapping-pairs",
            "graphitron_argmapping_pair_defect",
            Set.of("SESSION_BINDING_WITHOUT_IDENTITY", "SESSION_HANDLE_UNNAMED", "SESSION_MEMBER_UNKNOWN",
                "SESSION_MEMBER_AMBIGUOUS", "SESSION_BINDING_TYPE_MISMATCH", "CONTEXT_SITE_UNSUPPORTED",
                "CONTEXT_KEY_MALFORMED", "SCOPE_MEMBER_UNKNOWN", "ARGMAPPING_PARAMETER_UNKNOWN"),
            noCondition()),
        // The stage raises the codes at a contextArguments element too, with a detail; the mapping
        // string's row carries none.
        new Copy("graphitron_call_context_key_entry_defect_pair_rule", "call-context-keys",
            "graphitron_argmapping_pair_defect",
            Set.of("CONTEXT_KEY_DUPLICATE", "CONTEXT_KEY_TYPE_DISAGREES"),
            GRAPHITRON_ENTRY_DEFECT.DETAIL.isNull()),
        new Copy("graphitron_argmapping_landing_entry_defect_pair_rule", "argmapping-landings",
            "graphitron_argmapping_pair_defect",
            Set.of("ARGMAPPING_PATH_UNRESOLVED", "ARGMAPPING_PATH_PAST_CYCLE"), noCondition()),
        new Copy("graphitron_outbox_entry_defect_pair_rule", "outbox",
            "graphitron_argmapping_pair_defect", Set.of("ARGMAPPING_SOURCE_MISFIT"),
            noCondition()),
        new Copy("graphitron_entry_defect_member_rule", "table-types", "graphitron_entry_defect_member",
            Set.of("DISCRIMINATOR_MISSING", "TABLE_INTERFACE_PARTICIPANT_UNBOUND"), noCondition()),
        new Copy("graphitron_entry_defect_key_column_rule", "occurrence-bindings",
            "graphitron_entry_defect_key_column", Set.of("ARGMAPPING_KEY_COLUMN_UNRESOLVED"),
            noCondition()),
        new Copy("graphitron_occurrence_build_entry_defect_member_rule", "occurrence-builds",
            "graphitron_entry_defect_member",
            Set.of("NODE_ID_MEMBER_NOT_NODE_TYPE", "NODE_ID_SLOT_NOT_SUPERTYPE_OF_MEMBER"), noCondition()));

    @Test
    @DisplayName("the stage answer stands for both rules: no detail rule's rows are filtered in Java")
    void theStageAnswerCoversEveryDetailRule() {
        var filtered = StageAnswerAgreementTest.FILTERED_IN_JAVA.keySet();
        assertThat(COPIES.stream().map(Copy::detailRule)
                .filter(rule -> filtered.stream().anyMatch(pair -> pair.endsWith(" " + rule))).toList())
            .as("a detail rule its stage stores only part of is not its stored rows, so the comparison"
                + " below would not stand for it")
            .isEmpty();
    }

    @Test
    @DisplayName("every defect a stage raises under a detailed code has a detail row")
    void everyDetailedDefectHasItsDetail() {
        var undetailed = new ArrayList<String>();
        eachReading(dsl -> {
            for (var copy : COPIES) {
                var d = GRAPHITRON_ENTRY_DEFECT;
                var x = table(name(copy.relation().toUpperCase())).as("x");
                dsl.selectFrom(d)
                    .where(d.STAGE.eq(copy.stage())).and(d.CODE.in(copy.codes())).and(copy.copied())
                    .andNotExists(selectOne().from(x)
                        .where(field(name("x", "GRAPH_NAME")).eq(d.GRAPH_NAME))
                        .and(field(name("x", "SOURCE_NAME")).eq(d.SOURCE_NAME))
                        .and(field(name("x", "SOURCE_LINE")).eq(d.SOURCE_LINE))
                        .and(field(name("x", "SOURCE_COLUMN")).eq(d.SOURCE_COLUMN))
                        .and(field(name("x", "CODE")).eq(d.CODE))
                        .and(field(name("x", "STAGE")).eq(d.STAGE)))
                    .fetch()
                    .forEach(row -> undetailed.add(copy.stage() + " raises a defect "
                        + copy.detailRule() + " does not detail: " + row.getGraphName() + " "
                        + row.getSourceName() + ":" + row.getSourceLine() + ":" + row.getSourceColumn()
                        + " " + row.getCode()));
            }
        });
        assertThat(undetailed)
            .as("a detail rule and the CTE copying it into the stage rule have drifted; a defect with no"
                + " detail row names none")
            .isEmpty();
    }

    /**
     * Every detail rule's relation holds its stage's rows somewhere, so no agreement above is between
     * two empty relations: a copy no document reaches wants a document that reaches it.
     */
    @Test
    @DisplayName("every detail rule yields rows")
    void noDetailRuleIsComparedOverAnEmptyRelation() {
        var populated = new HashSet<String>();
        eachReading(dsl -> {
            for (var copy : COPIES) {
                if (dsl.fetchExists(selectOne().from(table(name(copy.relation().toUpperCase())))
                        .where(field(name("STAGE"), String.class).eq(copy.stage()))
                        .and(field(name("CODE"), String.class).in(copy.codes())))) {
                    populated.add(copy.detailRule());
                }
            }
        });
        assertThat(COPIES.stream().map(Copy::detailRule).filter(rule -> !populated.contains(rule)).toList())
            .as("detail rules no fact document reaches; add a document that reaches one")
            .isEmpty();
    }

    /** Runs {@code body} over each store of the population, every document captured first. */
    private void eachReading(java.util.function.Consumer<DSLContext> body) {
        FACTS.warm(FACTS.paths());
        FACTS.eachStore((dsl, graphs) -> {
            body.accept(dsl);
            return null;
        });
    }
}
