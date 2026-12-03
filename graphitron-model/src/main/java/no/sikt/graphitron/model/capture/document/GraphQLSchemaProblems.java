package no.sikt.graphitron.model.capture.document;

import graphql.language.SourceLocation;
import no.sikt.graphitron.model.schema.SchemaError;
import no.sikt.graphitron.model.schema.SchemaLoader;
import no.sikt.graphitron.model.schema.input.LoadingRewrites;
import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.GRAPHQL_SCHEMA_PROBLEM;

/**
 * Records what went wrong when the documents were read and made into a schema, as the toolchain
 * this graph is built with stated it: graphql-java, the federation link processor and the
 * configured loading rewrites.
 *
 * <p>One relation for all four stages, the stage a column. Parsing a file, merging the files,
 * composing them as the generator does and building a schema of the result are not four questions
 * a reader has, and none of it is re-derived: computing any of these checks from the declaration
 * entries would be a second implementation of a validation the toolchain already runs.
 *
 * <p>A file the parser rejected reaches nothing else. It contributes no entries, so this is the
 * only relation that can say it was read, which is what the site columns are for.
 *
 * <p>Absence is success, and it is load-bearing: no rows means the corpus made a schema, so asking
 * whether it is sound is a count. It says nothing about anchors, which come from the entries and
 * stand whether or not the corpus builds.
 *
 * <p>Staged per graph and stage. Whether a problem is raised depends on the whole document set, so
 * an edit to one file can retire a problem that names another, and no per-file scope could find
 * it: each writer stages every problem its stages raised, deletes its stages' rows the stage lacks,
 * and merges the stage in, so a problem raised again as it was is not written at all.
 */
public final class GraphQLSchemaProblems {

    private GraphQLSchemaProblems() {}

    /** The parse stage's own name, which no enum carries: the parser fails before a stage does. */
    private static final String PARSE_STAGE = "PARSE";

    /**
     * The loading rewrites' stage, between the reduce and the assembly. Named here rather than on
     * {@link SchemaError.Stage}, whose constants are graphql-java's stages: a rewrite refusal is
     * graphitron's own, and it does not travel as a {@link SchemaError}.
     */
    private static final String REWRITE_STAGE = "REWRITE";

    /**
     * The stages the assembling gatherer owns, in the order they run, which is the slice its prune
     * reaches. Named rather than read off {@link SchemaError.Stage}, which does not carry
     * {@link #REWRITE_STAGE}: a stage missing here is one whose fixed refusal is never deleted.
     */
    private static final List<String> ASSEMBLED_STAGES = List.of(
        SchemaError.Stage.REGISTRY.name(), REWRITE_STAGE, SchemaError.Stage.ASSEMBLY.name());

    /**
     * A problem reduced to what is recorded of it, so two of them can be compared. One shape for
     * every stage: a syntax failure and a build refusal are different objects in
     * graphql-java's vocabulary and the same four facts here, which is what lets them share the
     * relation.
     */
    private record Problem(String stage, String errorClass, String message, String sourceName,
                           Integer line, Integer column) {}

    /**
     * Makes {@code graph}'s parse-stage problems be exactly the sources this reading could not
     * parse. Written by the gatherer that ran the parser, which is the only thing that sees a
     * syntax failure at all.
     */
    public static void writeParsed(DSLContext dsl, String graph,
                                   List<SchemaLoader.SyntaxFailure> failures) {
        var seen = new ArrayList<Problem>();
        failures.forEach(failure -> seen.add(parseProblem(failure)));
        write(dsl, graph, seen, List.of(PARSE_STAGE));
    }

    /**
     * Makes {@code graph}'s merge-, rewrite- and assembly-stage problems be exactly what those three
     * refused, in the order the stages ran. Written by the gatherer that assembles, each row naming
     * its own stage.
     *
     * <p>The rewrite refusal is an input of its own rather than one more {@link SchemaError}: it is
     * graphitron's verdict in graphitron's words, and at most one, the composition stopping at the
     * first.
     */
    public static void writeAssembled(DSLContext dsl, String graph, List<SchemaError> merged,
                                      Optional<LoadingRewrites.Refusal> rewrite,
                                      List<SchemaError> assembled) {
        var seen = new ArrayList<Problem>();
        merged.forEach(error -> seen.add(stageProblem(error)));
        rewrite.ifPresent(refusal -> seen.add(rewriteProblem(refusal)));
        assembled.forEach(error -> seen.add(stageProblem(error)));
        write(dsl, graph, seen, ASSEMBLED_STAGES);
    }

    /** The relation's key, and its columns in the order a problem is staged. */
    private static final List<Field<?>> KEY = List.of(GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME,
        GRAPHQL_SCHEMA_PROBLEM.STAGE, GRAPHQL_SCHEMA_PROBLEM.ORDINAL);
    private static final List<Field<?>> COLUMNS = List.of(GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME,
        GRAPHQL_SCHEMA_PROBLEM.STAGE, GRAPHQL_SCHEMA_PROBLEM.ORDINAL, GRAPHQL_SCHEMA_PROBLEM.ERROR_CLASS,
        GRAPHQL_SCHEMA_PROBLEM.MESSAGE, GRAPHQL_SCHEMA_PROBLEM.SOURCE_NAME, GRAPHQL_SCHEMA_PROBLEM.SOURCE_LINE,
        GRAPHQL_SCHEMA_PROBLEM.SOURCE_COLUMN);

    /**
     * Makes {@code stages}' rows be {@code seen}, numbered within each stage.
     *
     * <p>Distinct because the same problem said twice is not two problems. One missing type
     * referenced five times raises five errors whose sentences are byte-identical, the message
     * naming the absent type and the type that reached for it but never the field, and
     * graphql-java locating all five at the enclosing declaration. How many references there were
     * is a count over the entries.
     *
     * <p>Grouped by stage before it is numbered, because the ordinal is per stage: a caller passing
     * two stages' problems gets each numbered from zero, and a caller passing one leaves the other
     * alone. The prune is scoped to the stages the caller owns rather than to what it wrote, which
     * is the difference that matters: a stage with nothing to say this reading has to clear last
     * reading's rows, and a stage that wrote nothing appears nowhere in the rows. Naming the stages
     * is also what keeps one writer from reclaiming another's, so the two faces can be called
     * independently and in either order.
     */
    private static void write(DSLContext dsl, String graph, List<Problem> seen, List<String> stages) {
        var t = GRAPHQL_SCHEMA_PROBLEM;
        var byStage = new LinkedHashMap<String, List<Problem>>();
        seen.stream().distinct().forEach(problem ->
            byStage.computeIfAbsent(problem.stage(), stage -> new ArrayList<>()).add(problem));
        var rows = new ArrayList<Object[]>();
        byStage.forEach((stage, problems) -> {
            for (int i = 0; i < problems.size(); i++) {
                var problem = problems.get(i);
                rows.add(new Object[] {graph, stage, i, problem.errorClass(), problem.message(),
                    problem.sourceName(), problem.line(), problem.column()});
            }
        });
        RuleText.fill(dsl, t, KEY, COLUMNS, rows);
        RuleText.prune(dsl, t, KEY, t.STAGE.in(stages), graph);
        RuleText.merge(dsl, t, KEY, KEY, COLUMNS, graph);
    }

    /**
     * A rejected source as a row. The file is taken from the reader rather than from the location,
     * the parser having reported no location for some of what it refuses, and the message is the
     * parser's own rather than the attributed one-liner, which repeats coordinates these columns
     * already carry.
     */
    private static Problem parseProblem(SchemaLoader.SyntaxFailure failure) {
        var at = failure.location();
        return new Problem(PARSE_STAGE, failure.cause().getClass().getSimpleName(),
            failure.verbatimMessage(), failure.sourceName(), line(at), column(at));
    }

    /** A refusal from either document-wide stage as a row, its stage named by its own enum. */
    private static Problem stageProblem(SchemaError error) {
        var at = error.location();
        return new Problem(error.stage().name(), error.errorClass(), error.message(),
            at == null ? null : at.getSourceName(), line(at), column(at));
    }

    /**
     * A refusal of the loading rewrites as a row: the variant's name as the class, a bare name like
     * graphql-java's and told apart from them by the stage, and the sentence the build fails with.
     */
    private static Problem rewriteProblem(LoadingRewrites.Refusal refusal) {
        var at = refusal.location();
        return new Problem(REWRITE_STAGE, refusal.name(), refusal.message(), refusal.sourceName(),
            line(at), column(at));
    }

    private static Integer line(SourceLocation at) {
        return at == null ? null : at.getLine();
    }

    private static Integer column(SourceLocation at) {
        return at == null ? null : at.getColumn();
    }
}
