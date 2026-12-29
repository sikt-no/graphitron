package no.sikt.graphitron.model.rules;

import no.sikt.graphitron.model.test.StageRuleFiles;
import no.sikt.graphitron.model.test.StageRuleFiles.RuleFile;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/** What an arm of a rule is, and what {@link RuleArms} says of the arms it asked. */
class RuleArmsTest {

    /**
     * The rules holding a union in a derived table or a subquery of an arm. Such a union feeds its
     * arm rather than stating a case of its own, and the gate on arms does not ask its operands, so
     * an operand that yields nothing here goes unnoticed. The list is exact: a rule that gains such
     * a union joins it, and one that has lost its last leaves.
     */
    private static final Set<String> UNION_WITHIN_AN_ARM = Set.of(
        "graphitron/argmapping-pairs/graphitron_spelled_session_member_rule",
        "graphitron/call-context-keys/graphitron_call_context_key_rule",
        "graphitron/federation-vocabulary/graphitron_federation_vocabulary_entry_defect_rule",
        "graphitron/fetchers/graphitron_producer_write_rule",
        "graphitron/fetchers/graphitron_result_start_rule",
        "graphitron/fetchers/graphitron_result_step_rule",
        "graphitron/fetchers/graphitron_write_entry_defect_rule",
        "graphitron/macro-expansion/graphitron_field_minted_candidate_rule",
        "graphitron/macro-expansion/graphitron_macro_expansion_entry_defect_rule",
        "graphitron/macro-expansion/graphitron_scalar_class_rule",
        "graphitron/macro-expansion/graphitron_type_minted_candidate_rule",
        "graphitron/occurrence-bindings/graphitron_occurrence_binding_entry_defect_pair_rule",
        "graphitron/occurrence-bindings/graphitron_occurrence_binding_entry_defect_rule",
        "graphitron/occurrence-bindings/graphitron_occurrence_condition_signature_rule",
        "graphitron/occurrence-bindings/graphitron_occurrence_filter_condition_rule",
        "graphitron/occurrence-bindings/graphitron_occurrence_handed_id_entry_defect_rule",
        "graphitron/occurrence-bindings/graphitron_occurrence_node_id_type_written_table_rule",
        "graphitron/occurrence-builds/graphitron_occurrence_build_entry_defect_rule",
        "graphitron/occurrence-builds/graphitron_occurrence_condition_built_class_rule",
        "graphitron/occurrence-builds/graphitron_occurrence_node_id_landing_entry_defect_rule",
        "graphitron/occurrence-depths/graphitron_join_path_element_spelling_rule",
        "graphitron/occurrence-depths/graphitron_join_path_step_rule",
        "graphitron/occurrence-lookup-keys/graphitron_occurrence_identifying_write_column_rule",
        "graphitron/occurrence-lookup-keys/graphitron_occurrence_identifying_write_key_rule",
        "graphitron/occurrence-lookup-keys/graphitron_occurrence_lookup_key_landing_rule",
        "graphitron/occurrence-lookup-keys/graphitron_occurrence_lookup_key_rule",
        "graphitron/occurrence-orderings/graphitron_occurrence_ordering_choice_rule",
        "graphitron/occurrence-producers/graphitron_occurrence_producer_built_class_rule",
        "graphitron/occurrence-routes/graphitron_occurrence_route_entry_defect_rule",
        "graphitron/occurrence-tenants/graphitron_occurrence_generated_scalar_entry_defect_rule",
        "graphitron/occurrence-tenants/graphitron_occurrence_tenant_slot_rule",
        "graphitron/outbox/graphitron_outbox_key_rule",
        "graphitron/path-claims/graphitron_pivot_entry_defect_rule",
        "graphitron/spelled-tables/graphitron_spelled_table_entry_defect_rule");

    @Test
    @DisplayName("an arm is an operand of the statement's own union, brackets opened")
    void anArmIsAnOperandOfTheStatementsOwnUnion() {
        assertThat(arms("SELECT 1")).containsExactly("SELECT 1");
        assertThat(arms("SELECT 1 UNION ALL SELECT 2 UNION SELECT 3 UNION DISTINCT SELECT 4"))
            .containsExactly("SELECT 1", "SELECT 2", "SELECT 3", "SELECT 4");
        assertThat(arms("(SELECT 1 UNION ALL (SELECT 2 UNION SELECT 3)) UNION ALL (SELECT 4)"))
            .containsExactly("SELECT 1", "SELECT 2", "SELECT 3", "(SELECT 4)");
        assertThat(arms("-- first\n(-- second\nSELECT 1 UNION SELECT 2) -- last"))
            .containsExactly("-- second\nSELECT 1", "SELECT 2");
    }

    @Test
    @DisplayName("a union in a derived table, a string or a comment makes no arm")
    void aUnionElsewhereMakesNoArm() {
        for (var text : List.of("SELECT a FROM (SELECT 1 AS a UNION SELECT 2) t",
                "SELECT 'it''s (a UNION b' AS reunion", "SELECT 1 -- UNION SELECT 2)",
                "(SELECT 1) ORDER BY 1")) {
            assertThat(arms(text)).containsExactly(text);
        }
    }

    @Test
    @DisplayName("the rules holding a union within an arm are the ones listed")
    void theRulesHoldingAUnionWithinAnArmAreListed() {
        var holding = new TreeSet<String>();
        for (var file : StageRuleFiles.all()) {
            if (RuleArms.unionWithinAnArm(file.text())) {
                holding.add(file.gatherer() + "/" + file.stage() + "/" + file.rule());
            }
        }
        assertThat(holding).as("rules with a union the gate on arms does not look into")
            .containsExactlyInAnyOrderElementsOf(UNION_WITHIN_AN_ARM);
    }

    @Test
    @DisplayName("a silent arm, one that cannot be run and one never run are each named")
    void eachKindOfArmIsNamed() {
        var dsl = DSL.using("jdbc:h2:mem:");
        var seen = new RuleArms();
        var union = file("SELECT 1 WHERE ?1 = 'g' UNION ALL SELECT 2 WHERE ?1 = 'h' UNION ALL SELECT x FROM nowhere");
        var single = file("SELECT 3");
        run(seen, dsl, union, "g");
        assertThat(seen.findings(List.of(union, single), Set.of())).satisfiesExactly(
            first -> assertThat(first).isEqualTo("g/s/" + union.rule() + " arm 1 (SELECT 2 WHERE ?1 = 'h')"
                + " yielded no row in any fact document's capture"),
            second -> assertThat(second).startsWith("g/s/" + union.rule() + " arm 2 (SELECT x FROM nowhere)"
                + " could not be run alone: ").contains("NOWHERE"),
            third -> assertThat(third).isEqualTo("g/s/" + single.rule() + " arm 0 (SELECT 3)"
                + " was run by no fact document's capture"));
    }

    @Test
    @DisplayName("an arm that has yielded in one capture stays so, whatever the next one holds")
    void anArmYieldsOnce() {
        var dsl = DSL.using("jdbc:h2:mem:");
        var seen = new RuleArms();
        var union = file("SELECT 1 WHERE ?1 = 'g' UNION ALL SELECT 2 WHERE ?1 = 'h'");
        run(seen, dsl, union, "g");
        run(seen, dsl, union, "h");
        assertThat(seen.findings(List.of(union), Set.of())).isEmpty();
    }

    @Test
    @DisplayName("the rows a statement wrote answer for its arms where they can")
    void theRowCountAnswersWhereItCan() {
        var dsl = DSL.using("jdbc:h2:mem:");
        var seen = new RuleArms();
        // Asking either would fail: there is no such table.
        var single = file("SELECT x FROM nowhere");
        var union = file("SELECT x FROM nowhere UNION ALL SELECT y FROM nowhere");
        ran(seen, dsl, single, 0);
        ran(seen, dsl, union, 0);
        assertThat(seen.findings(List.of(single, union), Set.of())).hasSize(3)
            .allSatisfy(finding -> assertThat(finding).contains("yielded no row"));
        ran(seen, dsl, single, 2);
        ran(seen, dsl, union, 2);
        assertThat(seen.findings(List.of(single, union), Set.of())).hasSize(2)
            .allSatisfy(finding -> assertThat(finding).contains("could not be run alone"));
    }

    @Test
    @DisplayName("a rule is told of once it has run, and before where it reads what it writes")
    void aRuleIsToldOfWhileTheStoreHoldsWhatItRead() {
        assertThat(told("reads_another_relation")).containsExactly("ran 1");
        assertThat(told("reads_its_target")).containsExactly("running");
    }

    @Test
    @DisplayName("an exempt rule's silence is not named, and its exemption is once it speaks")
    void anExemptionEndsWhenTheRuleYields() {
        var seen = new RuleArms();
        var single = file("SELECT 1");
        var exempt = Set.of("g/s/" + single.rule());
        assertThat(seen.findings(List.of(single), exempt)).isEmpty();
        run(seen, DSL.using("jdbc:h2:mem:"), single, "g");
        assertThat(seen.findings(List.of(single), exempt)).singleElement().asString().contains("take it off the list");
    }

    @Test
    @DisplayName("only the context made for it is observed")
    void onlyTheContextMadeForItIsObserved() {
        var plain = DSL.using(SQLDialect.H2);
        var seen = new RuleArms();
        assertThat(seen.on(plain).configuration().data(RuleText.OBSERVER)).isSameAs(seen);
        assertThat(plain.configuration().data(RuleText.OBSERVER)).isNull();
    }

    @Test
    @DisplayName("this module's run observes the documents' captures, and a run without the property none")
    void thePropertyTurnsItOn() {
        assertThat(RuleArms.observing()).as("%s, set in this module's surefire block", RuleArms.PROPERTY).isTrue();
        var plain = DSL.using(SQLDialect.H2);
        assertThat(RuleArms.observed(plain, true).configuration().data(RuleText.OBSERVER))
            .isSameAs(RuleArms.POPULATION);
        assertThat(RuleArms.observed(plain, false)).isSameAs(plain);
    }

    private static List<String> arms(String text) {
        return RuleText.arms(text).stream().map(String::strip).toList();
    }

    private static RuleFile file(String text) {
        return new RuleFile("g", "s", "r" + Math.abs(text.hashCode()), text);
    }

    /**
     * What an observer is told of {@code rule} writing one row into {@code target}. The rule files are
     * this class's own, a folder deeper than a stage's, so no reader of the stages' rules lists them.
     */
    private static List<String> told(String rule) {
        var told = new ArrayList<String>();
        var dsl = DSL.using("jdbc:h2:mem:");
        dsl.execute("CREATE TABLE source (g VARCHAR, x INTEGER)");
        dsl.execute("CREATE TABLE target (x INTEGER)");
        dsl.execute("INSERT INTO source VALUES ('g', 1)");
        dsl.configuration().data(RuleText.OBSERVER, new RuleObserver() {
            @Override
            public void running(DSLContext on, String path, String text, List<Object> parameters) {
                told.add("running");
            }

            @Override
            public void ran(DSLContext on, String path, String text, List<Object> parameters, int rows) {
                told.add("ran " + rows);
            }
        });
        var x = DSL.field(DSL.name("X"), Integer.class);
        RuleText.write(dsl, DSL.table(DSL.name("TARGET")), List.of(), List.of(x), "observed", "told/rules", rule, "g");
        return told;
    }

    private static void run(RuleArms seen, DSLContext dsl, RuleFile file, String graph) {
        seen.running(dsl, "g/s/" + file.rule(), file.text(), List.of(graph));
    }

    private static void ran(RuleArms seen, DSLContext dsl, RuleFile file, int rows) {
        seen.ran(dsl, "g/s/" + file.rule(), file.text(), List.of("g"), rows);
    }
}
