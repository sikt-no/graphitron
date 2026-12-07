package no.sikt.graphitron.rewrite.validation;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.ParameterizedTypeName;
import no.sikt.graphitron.model.diagnostics.ValidationError;
import no.sikt.graphitron.rewrite.model.AliasOwner;
import no.sikt.graphitron.rewrite.model.ChildField.ComputedField;
import no.sikt.graphitron.rewrite.model.FieldWrapper;
import no.sikt.graphitron.rewrite.model.ParamSource;
import no.sikt.graphitron.rewrite.model.ReturnTypeRef;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.TestFixtures;
import no.sikt.graphitron.rewrite.model.MethodRef;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;

import static no.sikt.graphitron.rewrite.validation.FieldValidationTestHelper.validate;
import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;

@UnitTier
class ComputedFieldValidationTest {

    private static final MethodRef DUMMY_METHOD = TestFixtures.staticOnlyMethodRef(
        "com.example.Ext", "fullTitle",
        ParameterizedTypeName.get(ClassName.get("org.jooq", "Field"), ClassName.get(String.class)),
        List.of(new MethodRef.Param.Typed("table", "com.example.tables.Film", new ParamSource.Table(new ParamSource.Table.TableSlot.Wildcard()))));

    enum Case implements ValidatorCase {

        NO_PATH("no @reference — no lift condition: passes validation now that ComputedField is implemented",
            new ComputedField("Film", "fullTitle", null,
                new ReturnTypeRef.ScalarReturnType("Film", new FieldWrapper.Single(true)),
                List.of(),
                DUMMY_METHOD, AliasOwner.shared(), no.sikt.graphitron.rewrite.model.AliasScope.rowOwner()),
            List.of());

        private final String description;
        private final GraphitronField field;
        private final List<String> errors;

        Case(String description, GraphitronField field, List<String> errors) {
            this.description = description;
            this.field = field;
            this.errors = errors;
        }

        @Override public GraphitronField field() { return field; }
        @Override public List<String> errors() { return errors; }
        @Override public String toString() { return description; }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Case.class)
    void computedFieldValidation(Case tc) {
        assertThat(validate(tc.field()))
            .extracting(ValidationError::message)
            .containsExactlyInAnyOrderElementsOf(tc.errors());
    }
}
