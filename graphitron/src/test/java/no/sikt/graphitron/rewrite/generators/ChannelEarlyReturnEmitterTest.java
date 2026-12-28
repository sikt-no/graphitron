package no.sikt.graphitron.rewrite.generators;

import graphql.language.SourceLocation;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.rewrite.model.GraphitronType.ErrorType;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Emitter unit-tier test for {@link ChannelEarlyReturnEmitter}. Renders
 * {@code CodeBlock.toString()} to anchor the structural intent (the validator-pre-step early
 * return) without pinning the full generated body.
 */
@UnitTier
class ChannelEarlyReturnEmitterTest {

    private static final String OUTPUT_PACKAGE = "com.example.gen";
    private static final TypeName OUTCOME_OF_RECORD = ParameterizedTypeName.get(
        ClassName.get(OUTPUT_PACKAGE + ".schema", "Outcome"),
        ClassName.get("com.example", "SakRecord"));

    @Test
    void earlyReturn_wrapsViolationsLocalInErrorList() {
        var code = ChannelEarlyReturnEmitter.emit(OUTCOME_OF_RECORD, "violations", OUTPUT_PACKAGE)
            .toString();

        assertThat(code)
            .contains("newResult()")
            .contains("ErrorList<>(violations)")
            .contains("build()");
    }

    private static ErrorType anyErrorType() {
        return new ErrorType("NotFound", new SourceLocation(1, 1),
            List.of(new ErrorType.ExceptionHandler(new ErrorType.ExceptionClass.ClasspathClass("java.lang.RuntimeException"),
                Optional.empty(), new no.sikt.graphitron.rewrite.model.GraphitronType.ErrorType.ClientMessage.FromSource())), List.of());
    }
}
