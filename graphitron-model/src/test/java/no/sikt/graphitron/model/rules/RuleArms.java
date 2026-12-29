package no.sikt.graphitron.model.rules;

import no.sikt.graphitron.model.test.StageRuleFiles.RuleFile;
import org.jooq.DSLContext;
import org.jooq.ExecuteListenerProvider;
import org.jooq.QueryPart;
import org.jooq.impl.DSL;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which arms of the stages' rules have yielded a row in the captures it observed, an arm being what
 * {@link RuleText#arms} says. As a rule runs, each arm of it that has yielded nothing yet is run
 * alone with the rule's own parameters, on the session that runs it. The statement's row count
 * answers for them where it can: no arm yields where the rule stated no row, and a rule of one arm
 * yields where it stated any. An arm that has yielded once is never asked again. That it yielded is
 * all this says: a document's claim pins the row.
 *
 * <p>{@link #POPULATION} observes the fact documents' captures where {@link #PROPERTY} is set, which
 * this module's own test run does and no other's, and {@code FactExpectationTest} holds what it saw.
 */
public final class RuleArms implements RuleObserver {

    /** The system property that has the fact documents' captures observed. */
    public static final String PROPERTY = "graphitron.ruleArms";

    /** What the fact documents' captures in this JVM showed. */
    public static final RuleArms POPULATION = new RuleArms();

    private static final Pattern NOT_SQL = Pattern.compile("--[^\\n]*|'(?:[^']|'')*'");
    private static final Pattern UNION = Pattern.compile("(?i)(?<![\\w$])UNION(?![\\w$])");

    /** Creates the table a session's answers go to; without a key, so no session's cache is emptied. */
    private static final String ANSWER = "create local temporary table if not exists rule_arm_answer"
        + " (yielded integer) not persistent transactional";

    /** One arm: its text cut at its parameters, and what asking it has shown. */
    private static final class Arm {

        final RuleText.Prepared text;
        volatile boolean asked;
        volatile boolean yielded;
        volatile String failure;

        Arm(String text) {
            this.text = RuleText.cut(RuleText.templated(text));
        }

        void answered(boolean row) {
            asked = true;
            yielded |= row;
        }
    }

    private final Map<String, List<Arm>> rules = new ConcurrentHashMap<>();

    /** Whether this run observes the fact documents' captures. */
    public static boolean observing() {
        return Boolean.getBoolean(PROPERTY);
    }

    /** {@code dsl}, its captures observed by {@link #POPULATION} where {@link #observing}. */
    public static DSLContext observed(DSLContext dsl) {
        return observed(dsl, observing());
    }

    static DSLContext observed(DSLContext dsl, boolean observing) {
        return observing ? POPULATION.on(dsl) : dsl;
    }

    /** {@code dsl} telling this of each rule it runs, {@code dsl} itself left as it is. */
    DSLContext on(DSLContext dsl) {
        var configuration = dsl.configuration().derive();
        configuration.data(RuleText.OBSERVER, this);
        return DSL.using(configuration);
    }

    @Override
    public void running(DSLContext dsl, String path, String text, List<Object> parameters) {
        ask(dsl, arms(path, text), parameters);
    }

    @Override
    public void ran(DSLContext dsl, String path, String text, List<Object> parameters, int rows) {
        var arms = arms(path, text);
        if (rows > 0 && arms.size() > 1) {
            ask(dsl, arms, parameters);
        } else {
            arms.forEach(arm -> arm.answered(rows > 0));
        }
    }

    private List<Arm> arms(String path, String text) {
        return rules.computeIfAbsent(path, ignored -> RuleText.arms(text).stream().map(Arm::new).toList());
    }

    private static void ask(DSLContext dsl, List<Arm> arms, List<Object> parameters) {
        QueryPart[] values = parameters.stream().map(DSL::val).toArray(QueryPart[]::new);
        if (arms.stream().allMatch(arm -> arm.yielded)) {
            return;
        }
        // Without the store's listeners, which count what a capture writes and have it analysed.
        var quiet = DSL.using(dsl.configuration().derive(new ExecuteListenerProvider[0]));
        quiet.execute(ANSWER);
        for (var arm : arms) {
            if (!arm.yielded) {
                ask(quiet, arm, values);
            }
        }
    }

    /**
     * Whether {@code arm} yields, as the count of an insert into {@link #ANSWER}'s table. A plain select
     * would answer too, and stay in the session's statement cache, where H2 walks every cached query at
     * each write to drop what it kept of its result: the arms asked made each capture a quarter slower
     * so, where asking them is a few seconds in all. An insert is walked past. A failure is recorded
     * rather than thrown into the capture.
     */
    private static void ask(DSLContext dsl, Arm arm, QueryPart[] values) {
        try {
            arm.answered(dsl.query(arm.text.template(), (Object[]) arm.text.parts(
                "insert into rule_arm_answer select 1 where exists (", "\n)", values)).execute() > 0);
        } catch (RuntimeException e) {
            arm.failure = e.getCause() == null ? e.toString()
                : String.valueOf(e.getCause().getMessage()).lines().findFirst().orElse("");
        }
    }

    /**
     * What is wrong with {@code files} by what was observed, one line each: an arm that yielded no
     * row, one whose question failed, one no capture ran, and a rule of {@code exempt} all of whose
     * arms yielded, which needs no exemption. An exempt rule's silent arms are not reported.
     */
    public List<String> findings(Collection<RuleFile> files, Set<String> exempt) {
        var findings = new ArrayList<String>();
        for (var file : files) {
            String path = file.gatherer() + "/" + file.stage() + "/" + file.rule();
            var texts = RuleText.arms(file.text());
            var arms = rules.get(path);
            boolean exempted = exempt.contains(path);
            boolean silent = false;
            for (int i = 0; i < texts.size(); i++) {
                var arm = arms == null ? null : arms.get(i);
                String named = path + " arm " + i + " (" + head(texts.get(i)) + ")";
                if (arm != null && arm.failure != null) {
                    findings.add(named + " could not be run alone: " + arm.failure);
                } else if (arm == null || !arm.yielded) {
                    silent = true;
                    if (!exempted) {
                        findings.add(named + (arm == null || !arm.asked ? " was run by no fact document's capture"
                            : " yielded no row in any fact document's capture"));
                    }
                }
            }
            if (exempted && !silent) {
                findings.add(path + " is exempt and every arm of it yielded: take it off the list");
            }
        }
        return findings;
    }

    /** Whether {@code text} holds a union inside an arm, in a derived table or a subquery. */
    static boolean unionWithinAnArm(String text) {
        return RuleText.arms(text).stream().anyMatch(arm -> UNION.matcher(sql(arm)).find());
    }

    /** The start of an arm's SQL, by which a reader finds it. */
    private static String head(String arm) {
        String text = sql(arm).replaceAll("\\s+", " ").strip();
        return text.length() <= 100 ? text : text.substring(0, 100) + "...";
    }

    /** {@code text} without its comments, each string literal kept. */
    private static String sql(String text) {
        return NOT_SQL.matcher(text).replaceAll(m -> m.group().startsWith("--") ? " "
            : Matcher.quoteReplacement(m.group().replaceAll("(?i)union", "u")));
    }
}
