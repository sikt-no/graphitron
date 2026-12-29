package no.sikt.graphitron.model.test;

import no.sikt.graphitron.model.rules.RuleArms;
import no.sikt.graphitron.model.test.CorpusExpectations.Block;
import org.assertj.core.api.SoftAssertions;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The fact examples: what each document under {@code src/test/resources/facts} says the store holds
 * for it.
 *
 * <p>A document's folder is a claim about its graph, checked against the store
 * ({@link FactDocuments.Claim}).
 * {@code scenarios} generate, and the {@code graphitron} module generates each one at
 * {@code generate-test-sources} for the tests of generated code, so a scenario never holds a
 * defect; {@code defects} never generate and always store one; {@code undecided} makes no claim.
 * A folder's claim is judged on a scenario's final reading. Every document is a {@link Scenario},
 * run by the population: its claims are checked as it runs, each against the reading before it, and
 * this class asserts what they found.
 *
 * <p>A document is self-contained: its scenario is one reading of one graph, the building blocks it
 * pulls in and every step it takes included, so each document is a case of its own
 * ({@link #eachDocumentHoldsWhatItClaims}), named by its path, asserting its own claims from its own
 * reading and nothing about any other document. The cases run concurrently.
 *
 * <p>The corpus beside it carries classification verdicts for the walk and asserts nothing about
 * the store; a document here is about the shape of the store, and is where a store fact is pinned.
 *
 * <p>What this class does not carry is the corpus's other obligations, and the absence is the point:
 * no projection operation, no documentation fragment, no verdict, no launcher-command apparatus. A
 * fact document is an SDL example and the rows it says the store holds for it.
 *
 * <p>A scenario can read its graph in steps: {@code @tick} moves its clock and a later
 * {@code @withFacts} writes the next version of a file, so a claim about a second reading is written
 * after the step that produces it, and a mark column says which reading last wrote a row, which is
 * what tells a row the sweep kept from one a later reading wrote again. {@code @withConfiguration}
 * is a step too: each capture runs under the last one stated above it.
 */
class FactExpectationTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * This module's assertion files' blocks, by the document each names: claims about a document
     * stated without editing it, checked against the document's graph like the document's own. A
     * file that cannot be checked as it stands contributes none, and its own case says why.
     */
    private static final Map<String, List<Block>> assertionBlocks = new ConcurrentHashMap<>();

    @BeforeAll
    static void readTheAssertionFiles() {
        assertionBlocks.clear();
        var documents = claims().keySet();
        for (var file : FactAssertions.in(FactAssertions.FOLDER)) {
            if (file.refusals(documents).isEmpty()) {
                assertionBlocks.computeIfAbsent(file.document(), ignored -> new ArrayList<>())
                    .addAll(file.blocks());
            }
        }
    }

    /**
     * The rules whose arms no document can make yield. A module compiled before its sources changed,
     * or not at all, is a fact of a reactor's files and their ages, which no document states;
     * {@code StaleModuleTest} pins both of the rule's codes.
     */
    private static final Set<String> EXEMPT_RULES = Set.of(
        "classpath-source/stale-modules/graphitron_module_defect_rule");

    /**
     * Every arm of every rule has yielded a row in some document's capture, so no refusal and no
     * derived row is stated that nothing has been seen to draw. Its subject is the rules and not a
     * document, so it is held once every document is captured, by whichever class asked for each, and
     * not in a run that captured only some of them.
     */
    @AfterAll
    static void everyArmOfEveryRuleHasYielded() {
        if (!RuleArms.observing() || claims().keySet().stream().anyMatch(path -> FACTS.captures(path) == 0)) {
            return;
        }
        assertThat(RuleArms.POPULATION.findings(StageRuleFiles.all(), EXEMPT_RULES))
            .as("arms of rules, counted from 0, no fact document makes yield: write the document that"
                + " does, claiming the row, or delete the arm and say what excludes its rows")
            .isEmpty();
    }

    /** Every document this run reads, by path, narrowed as {@link FactDocuments#paths} says. */
    static Stream<String> documents() {
        return FactDocuments.paths();
    }

    /** Each plain document's claim, by its path. */
    private static Map<String, FactDocuments.Claim> claims() {
        var byPath = new TreeMap<String, FactDocuments.Claim>();
        FactDocuments.claimed().forEach((document, claim) ->
            byPath.put(FactDocuments.path(claim, document), claim));
        return byPath;
    }

    /** Every building block, by path. */
    static Stream<String> buildingBlocks() {
        return new TreeMap<>(FactDocuments.buildingBlocks()).keySet().stream();
    }

    /** Every assertion file in this module, by path: none is a module that adds nothing to its documents. */
    static Stream<Path> assertionFiles() {
        return FactAssertions.in(FactAssertions.FOLDER).stream().map(FactAssertions.AssertionFile::file);
    }

    /**
     * One document's claims against its own graph. The case reads the graph through the
     * population, so it waits only for that graph's capture, and the store's lock is held for that
     * capture alone. The scenario's claims were checked as it ran, each against the reading before
     * it; what they found is the record the population keeps, asserted here beside what the case
     * reads itself, in one read transaction through the population's select-only reader: a check
     * that wrote would be refused, which is the population's own promise.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("documents")
    @Execution(ExecutionMode.CONCURRENT)
    @DisplayName("each document holds what it claims")
    void eachDocumentHoldsWhatItClaims(String path) {
        var claim = claims().get(path);
        var files = assertionBlocks.getOrDefault(path, List.of());
        FACTS.read(path, graph -> {
            var dsl = graph.handle().dsl();
            var verification = FACTS.verification(path);
            assertThat(verification).as(path + ": a captured scenario records what its claims found")
                .isNotNull();
            var own = Stream.concat(verification.blocks().stream(), files.stream()).toList();
            var divergences = new ArrayList<>(verification.divergences());
            CorpusExpectations.divergences(dsl, files)
                .forEach(divergence -> divergences.add(divergence.toString()));
            SoftAssertions.assertSoftly(soft -> {
                soft.assertThat(divergences)
                    .as(path + ": a row the document declares and the relation does not hold, or the "
                        + "reverse where the document claimed the whole population")
                    .isEmpty();
                // A document the toolchain refuses fails here, unless it states the problem it means.
                soft.assertThat(CorpusExpectations.unstatedProblems(dsl, path, own))
                    .as(path + ": problems capture recorded, in a document that does not state "
                        + "graphql_schema_problem")
                    .isEmpty();
                soft.assertThat(misplaced(dsl, path, claim))
                    .as(path + ": the document's folder claims what the store does not hold; a "
                        + "scenario stores no defect, and a defect document stores one")
                    .isEmpty();
                soft.assertThat(wordedApart(dsl, path))
                    .as(path + ": positions and codes whose stages give different details; a rule two "
                        + "stages raise at one position carries one detail")
                    .isEmpty();
                soft.assertThat(wholeStore(dsl, own))
                    .as(path + ": @expectEquals or @assertEmpty on a relation keyed by no graph; state "
                        + "it with @assertContains or @assertAbsent")
                    .isEmpty();
                soft.assertThat(untargeted(dsl, path))
                    .as(path + ": fields with no target type; every field has exactly one")
                    .isEmpty();
                soft.assertThat(own.stream()
                        .filter(block -> block.mode() != CorpusExpectations.Mode.EMPTY)
                        .filter(block -> block.rows().isEmpty())
                        .map(block -> block.mode() + " " + block.relation())
                        .toList())
                    .as(path + ": a block declaring no rows asserts nothing; @assertEmpty is how a "
                        + "document says a relation holds none")
                    .isEmpty();
                // Ragged lines are a cell count that disagrees with the header, which the decoder
                // keeps rather than guessing at. A document that lines its columns up by eye is easy
                // to get wrong by one comma, and the failure is otherwise a missing row rather than a
                // malformed one.
                soft.assertThat(own.stream().flatMap(block -> block.raggedLines().stream()).toList())
                    .as(path + ": lines whose cell count differs from the header's")
                    .isEmpty();
            });
            return null;
        });
    }

    /**
     * An assertion file names a document that exists and only adds to what the document states:
     * the whole population of a relation is the document's own statement.
     */
    @ParameterizedTest(name = "{0}", allowZeroInvocations = true)
    @MethodSource("assertionFiles")
    @DisplayName("each assertion file names a document and only adds to what it states")
    void eachAssertionFileNamesADocumentAndOnlyAdds(Path file) {
        assertThat(FactAssertions.read(file).refusals(claims().keySet()))
            .as(file + ": cannot be checked as it stands")
            .isEmpty();
    }

    /**
     * A building block states no claim. It is never run on its own, so a claim in it would never be
     * checked: claims belong to the scenario that pulls the block in, after the step they are about.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("buildingBlocks")
    @DisplayName("no building block states a claim")
    void noBuildingBlockClaims(String path) {
        assertThat(Scenario.claims(FactDocuments.buildingBlocks().get(path).sdl()))
            .as(path + ": states claims nothing checks; move them into the scenario")
            .isFalse();
    }

    /**
     * A scenario has no defect and a defect document has one, counted from what the store
     * records for the graph rather than from what the document states, so a document cannot pass
     * by forgetting to state what it holds. A scenario holding some names each one, so the report
     * says what to fix rather than how many things there are to find. A configuration defect counts
     * where it is an error: a document configuring no session is a run that declared none, and the
     * warning that draws would make every such document a defect document.
     */
    private static List<String> misplaced(DSLContext dsl, String graph, FactDocuments.Claim claim) {
        if (claim != FactDocuments.Claim.SCENARIO && claim != FactDocuments.Claim.DEFECT) {
            return List.of();
        }
        var defect = no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT;
        // The site only names what the position is about; the count is the defect relation's.
        var site = no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_SITE;
        var problem = no.sikt.graphitron.model.Tables.GRAPHQL_SCHEMA_PROBLEM;
        var stored = new ArrayList<String>();
        // One finding per position and code, however many stages raised it.
        var supertype = no.sikt.graphitron.model.Tables.GRAPHITRON_DEFECT_DETAIL;
        dsl.selectDistinct(defect.CODE, site.COORDINATE, defect.SOURCE_LINE, defect.SOURCE_COLUMN,
                supertype.DETAIL)
            .from(defect)
            .leftJoin(supertype).on(supertype.GRAPH_NAME.eq(defect.GRAPH_NAME), supertype.PLACE.eq(defect.PLACE),
                supertype.CODE.eq(defect.CODE), supertype.STAGE.eq(defect.STAGE))
            .leftJoin(site).on(site.GRAPH_NAME.eq(defect.GRAPH_NAME),
                site.SOURCE_NAME.eq(defect.SOURCE_NAME), site.SOURCE_LINE.eq(defect.SOURCE_LINE),
                site.SOURCE_COLUMN.eq(defect.SOURCE_COLUMN), site.CODE.eq(defect.CODE))
            .where(defect.GRAPH_NAME.eq(graph))
            .orderBy(defect.SOURCE_LINE, defect.SOURCE_COLUMN, defect.CODE)
            .forEach(r -> stored.add(r.value1() + " at " + r.value2() + " (" + r.value3() + ":"
                + r.value4() + ")" + (r.value5() == null ? "" : ": " + r.value5())));
        var configuration = no.sikt.graphitron.model.Tables.GRAPHITRON_CONFIGURATION_DEFECT;
        var type = no.sikt.graphitron.model.Tables.GRAPHITRON_DEFECT_TYPE;
        dsl.select(configuration.CODE, configuration.PLACE, supertype.DETAIL)
            .from(configuration)
            .leftJoin(supertype).on(supertype.GRAPH_NAME.eq(configuration.GRAPH_NAME),
                supertype.PLACE.eq(configuration.PLACE), supertype.CODE.eq(configuration.CODE),
                supertype.STAGE.eq(configuration.STAGE))
            .join(type).on(type.CODE.eq(configuration.CODE))
            .where(configuration.GRAPH_NAME.eq(graph), type.SEVERITY.eq("error"))
            .orderBy(configuration.PLACE, configuration.CODE)
            .forEach(r -> stored.add(r.value1() + " at " + r.value2() + ": " + r.value3()));
        dsl.select(problem.STAGE, problem.ERROR_CLASS, problem.MESSAGE, problem.SOURCE_LINE)
            .from(problem)
            .where(problem.GRAPH_NAME.eq(graph))
            .orderBy(problem.ORDINAL)
            .forEach(r -> stored.add(r.value1() + " " + r.value2() + " (line " + r.value4()
                + "): " + r.value3()));
        if ((claim == FactDocuments.Claim.SCENARIO) != stored.isEmpty()) {
            return List.of("stores " + stored.size() + " defects and schema problems"
                + (stored.isEmpty() ? "" : ": " + stored));
        }
        return List.of();
    }

    /**
     * A field's target is total over the fields the examples capture: every emitted field, a minted
     * one included, has the one target row its key allows, which is what lets a reader join
     * {@code graphitron_field_target} rather than left-join it. The key makes two rows impossible,
     * so what this finds is a field of {@code graph} with none.
     */
    private static List<String> untargeted(DSLContext dsl, String graph) {
        var f = GRAPHITRON_FIELD;
        var t = GRAPHITRON_FIELD_TARGET;
        return dsl.select(f.TYPE_NAME, f.FIELD_NAME)
            .from(f)
            .where(f.GRAPH_NAME.eq(graph))
            .andNotExists(DSL.selectOne().from(t)
                .where(t.GRAPH_NAME.eq(f.GRAPH_NAME), t.TYPE_NAME.eq(f.TYPE_NAME),
                    t.FIELD_NAME.eq(f.FIELD_NAME)))
            .fetch()
            .map(r -> r.value1() + "." + r.value2() + " has no target");
    }

    /**
     * The blocks claiming a store-wide relation's whole population. A relation keyed by no graph
     * holds what every capture into its store wrote, so a document can add to or subtract from what
     * it says, never state all of it: no document owns the store.
     */
    private static List<String> wholeStore(DSLContext dsl, List<Block> own) {
        return own.stream()
            .filter(block -> block.mode() == CorpusExpectations.Mode.EQUALS
                || block.mode() == CorpusExpectations.Mode.EMPTY)
            .filter(block -> !CorpusExpectations.partitioned(dsl, block.relation()))
            .map(block -> block.mode() + " " + block.relation())
            .toList();
    }

    /**
     * Two stages raising one rule at one position word it alike: the detail is a function of the
     * position and the code, so the site an author reads shows one finding, and what a stage has to
     * add is a detail relation of its own. These are {@code graph}'s findings whose raising stages
     * give different details.
     */
    private static List<String> wordedApart(DSLContext dsl, String graph) {
        var d = no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT;
        var g = no.sikt.graphitron.model.Tables.GRAPHITRON_DEFECT_DETAIL;
        var detail = DSL.coalesce(g.DETAIL, DSL.inline(""));
        return dsl.select(d.CODE, d.SOURCE_NAME, d.SOURCE_LINE, d.SOURCE_COLUMN)
            .from(d)
            .leftJoin(g).on(g.GRAPH_NAME.eq(d.GRAPH_NAME), g.PLACE.eq(d.PLACE), g.CODE.eq(d.CODE),
                g.STAGE.eq(d.STAGE))
            .where(d.GRAPH_NAME.eq(graph))
            .groupBy(d.CODE, d.SOURCE_NAME, d.SOURCE_LINE, d.SOURCE_COLUMN, g.PART)
            .having(DSL.countDistinct(detail).gt(1))
            .fetch(r -> r.value1() + " at " + r.value2() + ":" + r.value3() + ":" + r.value4());
    }
}
