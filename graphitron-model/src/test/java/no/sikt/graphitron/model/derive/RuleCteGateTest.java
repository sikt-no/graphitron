package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.test.StageRuleFiles;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.TreeSet;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * No stage's rule file holds a common table expression. A CTE is a query-time tool: a set one rule
 * builds for itself is either read once, and belongs inline where it is read, or read by several
 * arms or rules, and is a fact missing from the store, stored at its own grain by the stage that
 * owns it. The fact model's views section states the rule. Read from the rule's text with its
 * comments, string literals and quoted names blanked, so a {@code WITH} in prose or in a message is
 * not taken for one.
 */
class RuleCteGateTest {

    /** A comment, a string literal or a quoted name, each blanked before the keyword is looked for. */
    private static final Pattern NOT_SQL = Pattern.compile("--[^\\n]*|/\\*.*?\\*/|'(?:[^']|'')*'|\"(?:[^\"]|\"\")*\"",
        Pattern.DOTALL);

    private static final Pattern WITH = Pattern.compile("(?i)(?<![\\w$])WITH(?![\\w$])");

    @Test
    @DisplayName("no stage's rule file holds a WITH")
    void noRuleFileHoldsAWith() {
        var files = StageRuleFiles.all();
        assertThat(files).as("the stages' rule files, or this gate checks nothing").isNotEmpty();
        var holding = new TreeSet<String>();
        for (var file : files) {
            if (WITH.matcher(sql(file.text())).find()) {
                holding.add(file.gatherer() + "/" + file.stage() + "/" + file.rule());
            }
        }
        assertThat(holding).as("rule files holding a CTE: inline a set one block reads, and store a set"
                + " several arms or rules read as a fact at its own grain")
            .isEmpty();
    }

    @Test
    @DisplayName("the scan finds a WITH in SQL and none in a comment or a string")
    void theScanReadsOnlySql() {
        assertThat(WITH.matcher(sql("WITH r (a) AS (SELECT 1) SELECT a FROM r")).find()).isTrue();
        assertThat(WITH.matcher(sql("-- a table with no id\nSELECT 'one with two' AS \"with\"")).find()).isFalse();
        assertThat(WITH.matcher(sql("/* with */ SELECT within, with_x FROM t")).find()).isFalse();
    }

    private static String sql(String text) {
        return NOT_SQL.matcher(text).replaceAll(" ");
    }
}
