package no.sikt.graphitron.rewrite.generators;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.TestFixtures;
import no.sikt.graphitron.rewrite.model.LookupResolution;
import no.sikt.graphitron.rewrite.model.CallSiteExtraction;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.FieldWrapper;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.JoinStep;
import no.sikt.graphitron.rewrite.model.OrderBySpec;
import no.sikt.graphitron.rewrite.model.ParticipantRef;
import no.sikt.graphitron.rewrite.model.QueryField;
import no.sikt.graphitron.rewrite.model.ReturnTypeRef;
import no.sikt.graphitron.model.jooq.TableRef;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static no.sikt.graphitron.rewrite.TestFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;

/**
 * Unit tests for {@link TypeFetcherGenerator}. Tests verify structural properties of the
 * generated TypeSpec (method names, return types, parameter signatures), not the generated code
 * body. Code correctness is verified by compiling and executing the generated output in the
 * {@code graphitron-sakila-example} module.
 */
@UnitTier
class TypeFetcherGeneratorTest {

    private static final TableRef FILM_TABLE = filmTable();

    private static GraphitronField columnField(String name, String columnName, String javaName, String columnClass) {
        return TestFixtures.columnField("Film", name, columnName, javaName, columnClass);
    }



    // ===== Class structure =====

    @Test
    void generate_classNameIsTypeNamePlusFetchers() {
        var spec = TypeFetcherGenerator.generateTypeSpec("Film", null, List.of());
        assertThat(spec.name()).isEqualTo("FilmFetchers");
    }

    @Test
    void generate_hasNoWiringMethod() {
        // Fetcher registration bodies are emitted by FetcherRegistrationsEmitter, not TypeFetcherGenerator.
        var spec = TypeFetcherGenerator.generateTypeSpec("Film", null, List.of());
        assertThat(spec.methodSpecs()).extracting(MethodSpec::name).doesNotContain("wiring");
    }

    // ===== ColumnField with null parentTable → classifier invariant violated (D4) =====

    @Test
    void columnField_nullParentTable_throwsIllegalState() {
        assertThatThrownBy(() ->
            TypeFetcherGenerator.generateTypeSpec("Film", null,
                List.of(columnField("title", "title", "TITLE", "java.lang.String"))))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("classifier invariant violated");
    }

    // ===== ColumnField with parentTable → reified into a named source-only read method =====

    @Test
    void columnFetcher_withParentTable_reifiesPerFieldMethod() {
        var spec = TypeFetcherGenerator.generateTypeSpec("Film", FILM_TABLE,
            List.of(columnField("title", "title", "TITLE", "java.lang.String")));
        assertThat(spec.methodSpecs()).extracting(MethodSpec::name)
            .contains("title");
    }

    @Test
    void columnFetcher_withParentTable_reifiesExactlyTheReadMethod() {
        // The column read is the only method on the class; the registration wraps the
        // reference in LightFetcher (asserted at the pipeline tier).
        var spec = TypeFetcherGenerator.generateTypeSpec("Film", FILM_TABLE,
            List.of(columnField("title", "title", "TITLE", "java.lang.String")));
        assertThat(spec.methodSpecs()).extracting(MethodSpec::name).containsExactly("title");
    }

    // ===== QueryTableField =====

    // No per-variant isNotStub tests here:
    // GeneratorCoverageTest.everyGraphitronFieldLeafHasAKnownDispatchStatus's four-way partition
    // guarantees any leaf in IMPLEMENTED_LEAVES or the producer-derived projected bucket does not route through stub(f).

    // ===== @splitQuery TableField =====




    // ===== QueryTableField with OrderBySpec.Argument → orderBy helper method =====


    // ===== Connection fetchers =====
    //
    // None here. A connection producer names the class its field's type builds from the store's
    // answer for the field, which a hand-built field list has none of, so every connection shape
    // is pinned where it is generated from a captured graph: the class each producer builds by the
    // connection-classes fact document's claim, and the producers'
    // paging, cursors, counts and batching by ConnectionProducersExecutionTest and the
    // *Connection_* execution tests in graphitron-sakila-example's GraphQLQueryTest.

    // ===== QueryTableInterfaceField =====


    // ===== Cross-table participant fields =====
    //
    // A cross-table participant field is projected as a discriminator-gated correlated subselect
    // capped at one row, gated on the type-scoped selection-set check (Type.field at any depth).
    // No generator-tier test asserts that body: the lowering is pinned as data in
    // LauncherCommandsPipelineTest, and the row semantics in RootFieldExecutionTest (root) and
    // GraphQLQueryTest (batched child), per the code-string ban in the testing guide. The fixture below feeds the discriminator
    // qualification tests in the next section.


    // ===== discriminator qualifies off the FROM table instance, not the @table directive =====
    //
    // The discriminator column must qualify to the table jOOQ renders in the FROM clause, produced
    // by the table instance's own getQualifiedName(). Qualifying off the verbatim @table(name:)
    // directive string diverges from the rendered FROM token whenever the
    // directive name differs in case or schema, so Postgres rejects the query with
    // "missing FROM-clause entry". These fixtures give the base a deliberately mismatched directive
    // name distinct from both the jOOQ-derived local variable (filmTable) and the column (FILM_TYPE),
    // so a regression back to directive-string qualification surfaces as that literal, which the
    // final assertion forbids.



    @Test
    void graphitronContextHelper_notEmittedWhenNoBodyReferencesIt() {
        // Negative direction of the invariant: if no emitter records a graphitronContext
        // request, the helper is not emitted. ColumnField on a table-backed parent emits no
        // method (wired via FetcherRegistrationsEmitter / ColumnFetcher), so nothing requests
        // the helper.
        var spec = TypeFetcherGenerator.generateTypeSpec("Film", FILM_TABLE,
            List.of(columnField("title", "title", "TITLE", "java.lang.String")));
        assertThat(spec.methodSpecs())
            .as("no emitted methods → no graphitronContext helper")
            .extracting(MethodSpec::name)
            .doesNotContain("graphitronContext");
    }
}
