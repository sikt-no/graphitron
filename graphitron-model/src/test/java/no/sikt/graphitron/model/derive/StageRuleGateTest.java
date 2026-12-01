package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.test.StageRuleFiles;
import no.sikt.graphitron.model.test.ThreadConfinedStore;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/**
 * A stage's rule is a file in its folder and never a view: no stage folder holds a rule the catalog
 * also has as a view, and no view is named a rule, so the gates reading the folders cover every stage
 * that writes from a rule. Read against the catalog's own list of views rather than the name alone,
 * which a relation could carry too.
 */
class StageRuleGateTest {

    @Test
    @DisplayName("no stage's rule is a view")
    void noStageRuleIsAView() {
        ThreadConfinedStore.run(dsl -> {
            var views = views(dsl);
            var files = StageRuleFiles.all();
            assertThat(files).as("the stages' rule files, or this gate checks nothing").isNotEmpty();
            var both = new TreeSet<String>();
            files.forEach(file -> {
                if (views.contains(file.rule())) {
                    both.add(file.gatherer() + "/" + file.stage() + "/" + file.rule());
                }
            });
            assertThat(both).as("stage rules the catalog also holds as a view: a rule is its stage's file"
                    + " alone, so drop the view")
                .isEmpty();
        });
    }

    @Test
    @DisplayName("no view is named a rule")
    void noViewIsNamedARule() {
        ThreadConfinedStore.run(dsl -> {
            var named = new TreeSet<String>();
            for (var view : views(dsl)) {
                if (view.endsWith("_rule")) {
                    named.add(view);
                }
            }
            assertThat(named).as("views named a rule: a rule belongs in its stage's folder, and a relation"
                    + " only fact documents read is claimed through the stored relation it reads")
                .isEmpty();
        });
    }

    /** The catalog's views, lower case. */
    private static Set<String> views(DSLContext dsl) {
        var out = new TreeSet<String>();
        dsl.select(field(name("TABLE_NAME"), String.class))
            .from(table(name("INFORMATION_SCHEMA", "VIEWS")))
            .where(field(name("TABLE_SCHEMA"), String.class).eq("PUBLIC"))
            .fetch(0, String.class)
            .forEach(v -> out.add(v.toLowerCase(Locale.ROOT)));
        return out;
    }
}
