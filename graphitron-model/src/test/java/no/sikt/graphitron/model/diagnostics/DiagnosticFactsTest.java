package no.sikt.graphitron.model.diagnostics;

import graphql.language.SourceLocation;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.FactStores;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.compile.CompileDiagnostic;
import no.sikt.graphitron.model.compile.CompileRound;
import no.sikt.graphitron.model.derive.ClaimConflicts;
import no.sikt.graphitron.model.lint.LintFix;
import no.sikt.graphitron.model.lint.LintRule;
import no.sikt.graphitron.model.schema.SchemaLoader;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import no.sikt.graphitron.model.schema.SdlVerdicts;
import no.sikt.graphitron.model.test.CapturedStore;
import static no.sikt.graphitron.model.test.FactWriters.buildWarningFacts;
import static no.sikt.graphitron.model.test.FactWriters.compileFacts;
import static no.sikt.graphitron.model.test.FactWriters.rejectionFacts;
import static no.sikt.graphitron.model.Tables.BUILD_WARNING_NO_RULE;
import static no.sikt.graphitron.model.Tables.DIAGNOSTIC;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_CLAIM;
import static no.sikt.graphitron.model.Tables.JAVAC_DIAGNOSTIC;
import static no.sikt.graphitron.model.Tables.LINT_FINDING_FIX;
import static no.sikt.graphitron.model.Tables.LINT_FINDING_FIX_EDIT;
import static no.sikt.graphitron.model.Tables.LINT_FINDING_REPORTED_LOCATION;
import static no.sikt.graphitron.model.Tables.REJECTION_VALIDATION_ERROR;
import static no.sikt.graphitron.model.Tables.REJECTION_VALIDATION_ERROR_DIRECTIVE;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The diagnostic relations' content anchors and derived-column pins, asserted where the DDL
 * says they live: the loaders' typed columns against hand-written expectations (the same
 * snapshot reduced two ways, at the loaders' cadence), and the {@code diagnostic} union view's
 * derived columns against the Java spellings they restate. The parity pins here are the ones
 * the design names: {@code actionable} against the deferred-versus-rest predicate the LSP
 * severity projection documents, the compile arm's {@code severity} against
 * {@link CompileDiagnostic#severity()}, the compile sentinels normalising to the uniform NULL
 * absent bucket, and the pilot arm's rendered {@code message} against the report's own. The file
 * axis has its own pin here too, and it is a property rather than a parity: no arm stores or
 * projects a URI, so no spelling is computed in these relations at all.
 *
 * <p>The loaders write into a graph of their own in a store lent from the pool; what a capture
 * puts on the surface is read from the fact documents, claimed in {@code defects/claims-conflict},
 * {@code defects/entry-defect-write-rules} and {@code defects/base-less-extension}, and checked
 * across every document's graph in {@link DiagnosticSurfaceTest}.
 */
class DiagnosticFactsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String GRAPH = "DiagnosticFactsTest";

    /** The document whose {@code @service} beside a {@code @nodeId} the claim conflict case reads. */
    private static final String CONFLICTS = "defects/claims-conflict";

    /** A stubbed leaf class for a deferred rejection to name, spelled with its enclosing class. */
    private record ComputedField() {}

    @TempDir
    Path tmp;

    @Test
    @DisplayName("the residue's typed columns transcribe each rejection arm's own data")
    void residueTypedColumnsTranscribeTheRejections() {
        FACTS.lend(null, List.of(), lent -> {
            DSLContext dsl = lent.dsl();
            String graphName = lent.graphName();
            String source = lent.directory().resolve("s.graphqls").toString();
            var loc = new SourceLocation(3, 5, source);
            var errors = List.of(
                ValidationError.forField("Film.id",
                    Rejection.unknownColumn("column 'id' could not be resolved", "id", List.of("film_id")), loc),
                ValidationError.forType("Film",
                    Rejection.directiveConflict(List.of("splitQuery", "routine"), "conflict"), loc),
                ValidationError.forField("Film.texts",
                    Rejection.deferred("computed fields are not generated yet", ComputedField.class), loc),
                ValidationError.forField("Film.title",
                    new ReflectionError.ParameterNamesMissing("com.example.Titles", "title"), loc),
                new ValidationError(null, Rejection.invalidSchema("schema-wide"), null));
            rejectionFacts(dsl, graphName, lent.directory()).write(errors);

            var rows = dsl.selectFrom(REJECTION_VALIDATION_ERROR)
                .where(REJECTION_VALIDATION_ERROR.GRAPH_NAME.eq(graphName))
                .orderBy(REJECTION_VALIDATION_ERROR.ORDINAL)
                .fetch();
            assertThat(rows).hasSize(5);

            var unknown = rows.get(0);
            assertThat(unknown.getKind()).isEqualTo("AUTHOR_ERROR");
            assertThat(unknown.getVariant()).isEqualTo("Rejection.AuthorError.UnknownName");
            assertThat(unknown.getAttemptKind()).isEqualTo("COLUMN");
            assertThat(unknown.getAttempt()).isEqualTo("id");
            assertThat(unknown.getTypeName()).isEqualTo("Film");
            assertThat(unknown.getFieldName()).isEqualTo("id");
            assertThat(unknown.getFile()).isEqualTo(source);
            assertThat(unknown.getSourceLine()).isEqualTo(3);
            assertThat(unknown.getSourceColumn()).isEqualTo(5);
            assertThat(unknown.getMessage()).startsWith("Field 'Film.id': column 'id'");

            var conflict = rows.get(1);
            assertThat(conflict.getVariant()).isEqualTo("Rejection.InvalidSchema.DirectiveConflict");
            assertThat(conflict.getKind()).isEqualTo("INVALID_SCHEMA");
            assertThat(conflict.getFieldName()).isNull();
            assertThat(dsl.selectFrom(REJECTION_VALIDATION_ERROR_DIRECTIVE)
                .where(REJECTION_VALIDATION_ERROR_DIRECTIVE.GRAPH_NAME.eq(graphName),
                    REJECTION_VALIDATION_ERROR_DIRECTIVE.ERROR_ORDINAL.eq(conflict.getOrdinal()))
                .orderBy(REJECTION_VALIDATION_ERROR_DIRECTIVE.POSITION)
                .fetch(r -> r.getDirective()))
                .as("the child keeps the rejection's own order; the sorted render is the view's")
                .containsExactly("splitQuery", "routine");

            var deferred = rows.get(2);
            assertThat(deferred.getKind()).isEqualTo("DEFERRED");
            assertThat(deferred.getStubKey()).isEqualTo("DiagnosticFactsTest.ComputedField");

            var coded = rows.get(3);
            assertThat(coded.getVariant()).isEqualTo("ReflectionError.ParameterNamesMissing");
            assertThat(coded.getLspCode()).isEqualTo(new ReflectionError.ParameterNamesMissing("C", "m").lspCode());

            var schemaWide = rows.get(4);
            assertThat(schemaWide.getTypeName()).isNull();
            assertThat(schemaWide.getFieldName()).isNull();
            assertThat(schemaWide.getFile()).isNull();
            assertThat(schemaWide.getSourceLine()).isNull();
            return null;
        });
    }

    @Test
    @DisplayName("the view's rejection-arm derivations restate the Java spellings")
    void viewDerivationsMatchTheJavaSpellings() {
        FACTS.lend(null, List.of(), lent -> {
            DSLContext dsl = lent.dsl();
            String graphName = lent.graphName();
            String source = lent.directory().resolve("s.graphqls").toString();
            var loc = new SourceLocation(3, 5, source);
            var errors = List.of(
                ValidationError.forField("Film.id",
                    Rejection.structural("author error"), loc),
                ValidationError.forType("Film",
                    Rejection.directiveConflict(List.of("splitQuery", "routine"), "conflict"), loc),
                ValidationError.forField("Film.texts", Rejection.deferred("later"), loc));
            rejectionFacts(dsl, graphName, lent.directory()).write(errors);
            var rows = dsl.selectFrom(DIAGNOSTIC)
                .where(DIAGNOSTIC.GRAPH_NAME.eq(graphName))
                .orderBy(DIAGNOSTIC.COORDINATE)
                .fetch();
            assertThat(rows).hasSize(3);

            // actionable is the deferred-versus-rest CASE over kind, the same predicate the LSP
            // severity projection documents ("Deferred is Error rather than Warning"): exactly
            // the DEFERRED row is not actionable, and every rejection row is severity error.
            assertThat(rows).allSatisfy(row -> {
                assertThat(row.getSeverity()).isEqualTo("error");
                assertThat(row.getSource()).isEqualTo("schema");
                assertThat(row.getActionable()).isEqualTo(!"DEFERRED".equals(row.getKind()));
            });
            assertThat(rows.stream().filter(r -> !r.getActionable()).count()).isEqualTo(1);

            var conflict = rows.stream()
                .filter(r -> "Rejection.InvalidSchema.DirectiveConflict".equals(r.getVariant())).findFirst().orElseThrow();
            assertThat(conflict.getCoordinate()).isEqualTo("Film");

            // The directives are rows under the error's key rather than a column on the surface,
            // which is what lets this read ask membership instead of comparing a joined set.
            assertThat(dsl.select(REJECTION_VALIDATION_ERROR_DIRECTIVE.DIRECTIVE)
                    .from(REJECTION_VALIDATION_ERROR_DIRECTIVE)
                    .join(REJECTION_VALIDATION_ERROR)
                    .on(REJECTION_VALIDATION_ERROR.GRAPH_NAME
                            .eq(REJECTION_VALIDATION_ERROR_DIRECTIVE.GRAPH_NAME),
                        REJECTION_VALIDATION_ERROR.ORDINAL
                            .eq(REJECTION_VALIDATION_ERROR_DIRECTIVE.ERROR_ORDINAL))
                    .where(REJECTION_VALIDATION_ERROR.GRAPH_NAME.eq(graphName),
                        REJECTION_VALIDATION_ERROR.VARIANT.eq(conflict.getVariant()),
                        REJECTION_VALIDATION_ERROR.TYPE_NAME.eq("Film"))
                    .orderBy(REJECTION_VALIDATION_ERROR_DIRECTIVE.POSITION)
                    .fetch(REJECTION_VALIDATION_ERROR_DIRECTIVE.DIRECTIVE))
                .as("the claiming directives, in the rejection's own order")
                .containsExactly("splitQuery", "routine");

            assertThat(conflict.getFile()).isEqualTo(source);
            return null;
        });
    }

    @Test
    @DisplayName("the warning arms split on the sealed arm, suppression-filtered list in, emit order kept")
    void warningArmsSplitOnTheSealedArm() {
        FACTS.lend(null, List.of(), lent -> {
            DSLContext dsl = lent.dsl();
            String graphName = lent.graphName();
            String source = lent.directory().resolve("s.graphqls").toString();
            var loc = new SourceLocation(2, 1, source);
            var rule = LintRule.REDUNDANT_RECORD_DIRECTIVE;
            var warnings = List.<BuildWarning>of(
                BuildWarning.LintFinding.of("located finding", loc, rule),
                new BuildWarning.NoRule("advisory", loc),
                BuildWarning.LintFinding.of("whole-build finding", null, rule));
            buildWarningFacts(dsl, graphName, lent.directory()).write(warnings);
            var rows = dsl.selectFrom(DIAGNOSTIC)
                .where(DIAGNOSTIC.GRAPH_NAME.eq(graphName))
                .orderBy(DIAGNOSTIC.MESSAGE)
                .fetch();
            assertThat(rows).hasSize(3);
            assertThat(rows).allSatisfy(row -> {
                assertThat(row.getSeverity()).isEqualTo("warning");
                assertThat(row.getSource()).isEqualTo("schema");
                assertThat(row.getActionable()).isTrue();
                assertThat(row.getKind()).isNull();
            });
            var advisory = rows.stream()
                .filter(r -> "advisory".equals(r.getMessage())).findFirst().orElseThrow();
            assertThat(advisory.getLintRule())
                .as("the advisory arm is precisely the warnings no rule tags")
                .isNull();
            var located = rows.stream()
                .filter(r -> "located finding".equals(r.getMessage())).findFirst().orElseThrow();
            assertThat(located.getLintRule()).isEqualTo(rule.id());
            assertThat(located.getFile()).isEqualTo(source);
            var wholeBuild = rows.stream()
                .filter(r -> "whole-build finding".equals(r.getMessage())).findFirst().orElseThrow();
            assertThat(wholeBuild.getFile())
                .as("a whole-build finding sits in the stated NULL absent bucket")
                .isNull();
            return null;
        });
    }

    @Test
    @DisplayName("an engine rule's finding is the capture's, so the load writes none of it")
    void engineFindingsAreNotLoaded() {
        FACTS.lend(null, List.of(), lent -> {
            DSLContext dsl = lent.dsl();
            String graphName = lent.graphName();
            var loc = new SourceLocation(2, 1, lent.directory().resolve("s.graphqls").toString());
            buildWarningFacts(dsl, graphName, lent.directory()).write(List.of(
                BuildWarning.LintFinding.of("engine finding", loc, LintRule.TYPE_NAMES_PASCAL_CASE)));
            assertThat(dsl.fetchCount(DIAGNOSTIC, DIAGNOSTIC.GRAPH_NAME.eq(graphName)))
                .as("the lint-findings stage wrote it already, with its message and fix")
                .isZero();
            return null;
        });
    }

    @Test
    @DisplayName("a fix-bearing finding stores its edits in the rule's order; a fix-less one stores none")
    void fixRowsCarryTheRulesOwnEditOrder() {
        FACTS.lend(null, List.of(), lent -> {
            DSLContext dsl = lent.dsl();
            String graphName = lent.graphName();
            String source = lent.directory().resolve("s.graphqls").toString();
            var rule = LintRule.REDUNDANT_RECORD_DIRECTIVE;
            // Written later-span-first, which is what makes the position column the rule's order
            // rather than a sort of the spans.
            var fix = new LintFix("drop the suffixes", List.of(
                new LintFix.Edit(new SourceLocation(5, 16, source), new SourceLocation(5, 22, source), "y"),
                new LintFix.Edit(new SourceLocation(5, 3, source), new SourceLocation(5, 9, source), "x")));
            var warnings = List.<BuildWarning>of(
                new BuildWarning.LintFinding("fixable", new SourceLocation(5, 3, source), rule,
                    java.util.Optional.of(fix)),
                BuildWarning.LintFinding.of("not fixable", new SourceLocation(6, 1, source), rule));
            buildWarningFacts(dsl, graphName, lent.directory()).write(warnings);
            var fixes = dsl.selectFrom(LINT_FINDING_FIX)
                .where(LINT_FINDING_FIX.GRAPH_NAME.eq(graphName))
                .fetch();
            assertThat(fixes).as("only the fix-bearing finding has a fix row").hasSize(1);
            assertThat(fixes.getFirst().getDescription()).isEqualTo("drop the suffixes");
            assertThat(fixes.getFirst().getPlace())
                .as("the fix hangs off its own finding, placed at its emit ordinal")
                .isEqualTo("report:0");
            var edits = dsl.selectFrom(LINT_FINDING_FIX_EDIT)
                .where(LINT_FINDING_FIX_EDIT.GRAPH_NAME.eq(graphName))
                .orderBy(LINT_FINDING_FIX_EDIT.POSITION)
                .fetch();
            assertThat(edits).extracting(r -> r.getStartColumn()).containsExactly(16, 3);
            assertThat(edits).extracting(r -> r.getEndColumn()).containsExactly(22, 9);
            assertThat(edits).extracting(r -> r.getReplacement()).containsExactly("y", "x");
            assertThat(edits).allSatisfy(r -> {
                assertThat(r.getStartLine()).isEqualTo(5);
                assertThat(r.getEndLine()).isEqualTo(5);
            });
            return null;
        });
    }

    @Test
    @DisplayName("the compile arm projects javac's verdict and normalises its sentinels")
    void compileArmProjectsSeverityAndNormalisesSentinels() {
        var located = new CompileDiagnostic("/gen/A.java", 12, 7, "ERROR",
            "compiler.err.cant.resolve", "cannot find symbol");
        var note = new CompileDiagnostic("/gen/A.java", 3, 1, "NOTE", null, "a note");
        var unlocated = new CompileDiagnostic("(no source)", -1, -1, "WARNING", null, "unchecked");
        FACTS.lend(null, List.of(), lent -> {
            DSLContext dsl = lent.dsl();
            String graphName = lent.graphName();
            compileFacts(dsl, graphName, lent.directory())
                .write(new CompileRound(false, List.of(located, note, unlocated)));
            var rows = dsl.selectFrom(DIAGNOSTIC)
                .where(DIAGNOSTIC.GRAPH_NAME.eq(graphName), DIAGNOSTIC.SOURCE.eq("compile"))
                .orderBy(DIAGNOSTIC.MESSAGE)
                .fetch();
            assertThat(rows).hasSize(3);
            for (var diagnostic : List.of(located, note, unlocated)) {
                var row = rows.stream()
                    .filter(r -> diagnostic.message().equals(r.getMessage())).findFirst().orElseThrow();
                assertThat(row.getSeverity())
                    .as("the view's CASE restates CompileDiagnostic.severity()")
                    .isEqualTo(diagnostic.severity());
                assertThat(row.getLspCode()).isEqualTo(diagnostic.code());
                assertThat(row.getActionable()).isTrue();
                assertThat(row.getKind()).isNull();
            }
            var sentinel = rows.stream()
                .filter(r -> "unchecked".equals(r.getMessage())).findFirst().orElseThrow();
            assertThat(sentinel.getFile())
                .as("javac's (no source) sentinel normalises to the uniform NULL absent bucket")
                .isNull();
            assertThat(sentinel.getSourceLine()).isNull();
            assertThat(sentinel.getSourceColumn()).isNull();
            var locatedRow = rows.stream()
                .filter(r -> "cannot find symbol".equals(r.getMessage())).findFirst().orElseThrow();
            assertThat(locatedRow.getFile()).isEqualTo("/gen/A.java");
            assertThat(locatedRow.getSourceLine()).isEqualTo(12);
            return null;
        });
    }

    /**
     * The row's coordinate and code are claimed in the document; what is asked here is a join and
     * a comparison with the report, which no claim states.
     */
    @Test
    @DisplayName("a claim conflict's row names the report's directives and the canonical file spelling")
    void claimConflictRowNamesTheReportsDirectives() {
        FACTS.read(CONFLICTS, graph -> {
            DSLContext dsl = graph.handle().dsl();
            String graphName = graph.handle().graphName();
            var report = ClaimConflicts.detect(dsl, graphName).violations().stream()
                .filter(v -> "Film.serviceAndNodeId".equals(v.coordinate()))
                .toList();
            assertThat(report).extracting(v -> v.message())
                .containsExactly("Field 'Film.serviceAndNodeId': @service, @nodeId are mutually exclusive");

            var ec = GRAPHITRON_ENTRY_DEFECT_CLAIM;
            var c = GRAPHITRON_CLAIM;
            var da = GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED;
            var directives = multiset(select(da.DIRECTIVE_NAME)
                    .from(ec)
                    .join(c).on(c.GRAPH_NAME.eq(ec.GRAPH_NAME), c.COORDINATE.eq(ec.COORDINATE),
                        c.KIND.eq(ec.KIND), c.CLAIMER.eq(ec.CLAIMER))
                    .join(da).on(da.GRAPH_NAME.eq(c.GRAPH_NAME), da.SOURCE_NAME.eq(c.SOURCE_NAME),
                        da.SOURCE_LINE.eq(c.SOURCE_LINE), da.SOURCE_COLUMN.eq(c.SOURCE_COLUMN))
                    .where(ec.GRAPH_NAME.eq(DIAGNOSTIC.GRAPH_NAME), ec.SOURCE_NAME.eq(DIAGNOSTIC.FILE),
                        ec.SOURCE_LINE.eq(DIAGNOSTIC.SOURCE_LINE),
                        ec.SOURCE_COLUMN.eq(DIAGNOSTIC.SOURCE_COLUMN),
                        ec.CODE.eq(DIAGNOSTIC.DEFECT_CODE)))
                .convertFrom(r -> r.map(x -> x.value1()));
            var rows = dsl.select(DIAGNOSTIC.FILE, directives)
                .from(DIAGNOSTIC)
                .where(DIAGNOSTIC.GRAPH_NAME.eq(graphName),
                    DIAGNOSTIC.COORDINATE.eq("Film.serviceAndNodeId"),
                    DIAGNOSTIC.DEFECT_CODE.eq(ClaimConflicts.CONFLICT))
                .fetch();
            assertThat(rows).hasSize(1);
            var row = rows.getFirst();
            assertThat(row.value2())
                .as("the claims under the defect were written by the directives the report names")
                .containsExactlyInAnyOrder("service", "nodeId");
            assertThat(row.value1())
                .as("the entry-defect arm projects capture's own source name, one spelling with "
                    + "the loaded arms and no conversion between them")
                .isEqualTo(report.getFirst().location().getSourceName())
                .endsWith("claims-conflict.graphqls");
            return null;
        });
    }

    /**
     * The parse stage's verdict, the one the SDL toolchain's arm cannot be shown from a document:
     * assembly's is claimed on the surface in {@code defects/base-less-extension}. The file axis is
     * asserted on this arm's row too, as {@link #noFileColumnSpellsAUri} asserts it on the loaders'.
     */
    @Test
    @DisplayName("the parser stage's verdict reaches the surface, its variant a pinned spelling")
    void parserStageVariantIsAPinnedSpelling() throws IOException {
        // A file that will not parse ends the reading at the parse, so the dangling reference beside
        // it, an assembly refusal, is never read.
        Path broken = tmp.resolve("broken.graphqls");
        Files.writeString(broken, "type Extra { id: ID! }\nstrayTokenHere\n");
        Path dangling = tmp.resolve("dangling.graphqls");
        Files.writeString(dangling, "type Query { gone: Nope }\n");

        var read = SchemaLoader.parsePerSource(List.of(SchemaSource.file(broken), SchemaSource.file(dangling)));
        var verdicts = SdlVerdicts.of(read);
        assertThat(verdicts.syntaxFailures()).hasSize(1);

        // A capture that fails at the parse cannot be a pool document, so it reads into a store of its own.
        try (var store = FactStores.inMemory()) {
            DSLContext dsl = store.dsl();
            assertThatThrownBy(() -> CapturedStore.capture(dsl, new GraphIdentity(GRAPH, tmp),
                    CapturedStore.corpusOf(List.of(broken, dangling), tmp), null))
                .isInstanceOf(SchemaParseException.class);
            var rows = dsl.selectFrom(DIAGNOSTIC)
                .where(DIAGNOSTIC.GRAPH_NAME.eq(GRAPH), DIAGNOSTIC.SOURCE.eq("schema"))
                .fetch();
            assertThat(rows).as("the reading ended at the parse, so the parser's is the one verdict")
                .hasSize(1);

            // The view reads the parse stage's variant off the same error_class column as the
            // other two stages. It used to spell InvalidSyntaxException as a literal, on the claim
            // that the stage has one way to refuse; it has several, that name being a base class
            // whose subclasses the parser throws, and this fixture provokes one of them. So what
            // is pinned is that the projection is graphql-java's own class name for this refusal,
            // read off the exception rather than restated, plus the family it belongs to.
            var parseFailure = read.failures().getFirst();
            assertThat(parseFailure.cause())
                .isInstanceOf(graphql.parser.InvalidSyntaxException.class);
            String parserVariant = parseFailure.cause().getClass().getSimpleName();
            var parserRow = rows.stream()
                .filter(row -> parserVariant.equals(row.getVariant()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                    "the parse stage's variant should be " + parserVariant));
            assertThat(parserRow.getSeverity()).isEqualTo("error");
            assertThat(parserRow.getActionable()).isTrue();
            assertThat(parserRow.getFile())
                .as("the parse stage's row projects its stored source name, one spelling with "
                    + "every other arm")
                .isEqualTo(broken.toString());
            assertThat(parserRow.getSourceLine()).isEqualTo(2);
            assertThat(parserRow.getMessage())
                .as("the row carries the parser's own words, explanatory clause included")
                .isEqualTo(verdicts.syntaxFailures().getFirst().verbatimMessage())
                .contains("not been consumed");
            assertEveryFileIsAPath(dsl, GRAPH, 1);
        }
    }

    /**
     * The file axis is a path wherever it is stored and wherever the view projects one, so nothing
     * in these relations computes a spelling and the two wires that name a document by URI render one
     * at their own boundary. Stated over rows, here for the three loaders, which share a graph; the
     * entry arm and the SDL toolchain's assembly stage are asserted over every document's graph in
     * {@link DiagnosticSurfaceTest}, and the parse stage in {@link #parserStageVariantIsAPinnedSpelling},
     * since no one build both refuses a source at the parser and reaches javac with it.
     */
    @Test
    @DisplayName("no file column, and no projection of one, spells a file as a URI")
    void noFileColumnSpellsAUri() {
        FACTS.lend(null, List.of(), lent -> {
            DSLContext dsl = lent.dsl();
            String graphName = lent.graphName();
            var loc = new SourceLocation(3, 5, lent.directory().resolve("s.graphqls").toString());
            rejectionFacts(dsl, graphName, lent.directory()).write(List.of(ValidationError.forField("Film.id",
                Rejection.unknownColumn("column 'id' could not be resolved", "id",
                    List.of("film_id")), loc)));
            buildWarningFacts(dsl, graphName, lent.directory()).write(List.of(
                BuildWarning.LintFinding.of("finding", loc, LintRule.REDUNDANT_RECORD_DIRECTIVE),
                new BuildWarning.NoRule("advisory", loc)));
            compileFacts(dsl, graphName, lent.directory()).write(new CompileRound(false, List.of(
                new CompileDiagnostic("/gen/A.java", 12, 7, "ERROR", null, "cannot find symbol"))));
            assertEveryFileIsAPath(dsl, graphName, 4);
            return null;
        });
    }

    // ===== Helpers =====

    /**
     * Every file {@code graphName} holds, gathered from the four columns the arms write and from the
     * view's own {@code file}, and asserted to be a path. The row count is asserted alongside so the
     * case cannot pass by seeding nothing.
     */
    private static void assertEveryFileIsAPath(DSLContext dsl, String graphName, int expectedViewRows) {
        var files = new java.util.ArrayList<String>();
        files.addAll(dsl.select(REJECTION_VALIDATION_ERROR.FILE).from(REJECTION_VALIDATION_ERROR)
            .where(REJECTION_VALIDATION_ERROR.GRAPH_NAME.eq(graphName))
            .fetch(REJECTION_VALIDATION_ERROR.FILE));
        files.addAll(dsl.select(LINT_FINDING_REPORTED_LOCATION.FILE).from(LINT_FINDING_REPORTED_LOCATION)
            .where(LINT_FINDING_REPORTED_LOCATION.GRAPH_NAME.eq(graphName))
            .fetch(LINT_FINDING_REPORTED_LOCATION.FILE));
        files.addAll(dsl.select(BUILD_WARNING_NO_RULE.FILE).from(BUILD_WARNING_NO_RULE)
            .where(BUILD_WARNING_NO_RULE.GRAPH_NAME.eq(graphName)).fetch(BUILD_WARNING_NO_RULE.FILE));
        files.addAll(dsl.select(JAVAC_DIAGNOSTIC.FILE).from(JAVAC_DIAGNOSTIC)
            .where(JAVAC_DIAGNOSTIC.GRAPH_NAME.eq(graphName)).fetch(JAVAC_DIAGNOSTIC.FILE));
        var view = dsl.selectFrom(DIAGNOSTIC).where(DIAGNOSTIC.GRAPH_NAME.eq(graphName)).fetch();
        assertThat(view).hasSize(expectedViewRows);
        files.addAll(view.map(row -> row.getFile()));
        assertThat(files.stream().filter(java.util.Objects::nonNull).toList())
            .as("the file axis is a path wherever it is stored or projected; a wire that names a "
                + "document by URI renders one at its own boundary")
            .isNotEmpty()
            .allSatisfy(file -> assertThat(file).doesNotStartWith("file:"));
    }
}
