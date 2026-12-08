package no.sikt.graphitron.model.config;

import no.sikt.graphitron.model.run.OutputCoordinates;
import no.sikt.graphitron.model.schema.input.SchemaInput;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunContextTest {

    @Test
    void schemaInputsList_isImmutable() {
        var mutable = new ArrayList<SchemaInput>();
        mutable.add(SchemaInput.named("/a"));
        var ctx = ctx(mutable);

        assertThatThrownBy(() -> ctx.schemaInputs().add(SchemaInput.named("/b")))
            .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void mutatingPassedList_doesNotAffectContext() {
        var mutable = new ArrayList<SchemaInput>();
        mutable.add(SchemaInput.named("/a"));
        var ctx = ctx(mutable);

        mutable.add(SchemaInput.named("/b"));

        assertThat(ctx.schemaInputs()).hasSize(1);
    }

    @Test
    void maxAllowedPageSize_defaultsToNoMaximum() {
        assertThat(ctx(List.of()).maxAllowedPageSize()).isEmpty();
        assertThat(ctx(List.of()).withMaxAllowedPageSize(null).maxAllowedPageSize()).isEmpty();
    }

    @Test
    void maxAllowedPageSize_acceptsOne() {
        assertThat(ctx(List.of()).withMaxAllowedPageSize(OptionalInt.of(1)).maxAllowedPageSize())
            .hasValue(1);
    }

    @Test
    void maxAllowedPageSize_rejectsZeroAndNegative() {
        assertThatThrownBy(() -> ctx(List.of()).withMaxAllowedPageSize(OptionalInt.of(0)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("maxAllowedPageSize must be at least 1 (was: 0)");
        assertThatThrownBy(() -> ctx(List.of()).withMaxAllowedPageSize(OptionalInt.of(-5)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("(was: -5)");
    }

    /**
     * Where a run writes is derived from the packages it carries: a generating run declares its
     * coordinates, and a validate-only run, which carries the inert package in place of one,
     * declares none rather than the sentinel.
     */
    @Test
    void aGeneratingRunDeclaresItsCoordinatesAndAValidateOnlyRunNone() {
        Path out = Path.of("out");
        assertThat(new RunContext(List.of(), out, "g", out, "gen.code", "gen.jooq")
                .declaredOutputCoordinates())
            .contains(new OutputCoordinates("gen.code", "gen.jooq", out,
                out.resolve("generated-resources-graphitron")));
        assertThat(new RunContext(List.of(), out, "g", out, RunContext.NO_OUTPUT_PACKAGE, "gen.jooq")
                .declaredOutputCoordinates())
            .as("the inert output package").isEmpty();
        assertThat(new RunContext(List.of(), out, "g", out, "gen.code", RunContext.NO_OUTPUT_PACKAGE)
                .declaredOutputCoordinates())
            .as("the inert jOOQ package").isEmpty();
    }

    private static RunContext ctx(List<SchemaInput> schemaInputs) {
        return new RunContext(
            schemaInputs, Path.of(""), "RunContextTest", Path.of(""), "pkg", "jooq");
    }
}
