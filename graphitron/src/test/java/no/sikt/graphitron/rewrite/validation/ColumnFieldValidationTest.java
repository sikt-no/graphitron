package no.sikt.graphitron.rewrite.validation;

import no.sikt.graphitron.model.diagnostics.ValidationError;
import no.sikt.graphitron.rewrite.model.ChildField.ColumnBackedField;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;

import static no.sikt.graphitron.rewrite.TestFixtures.filmTable;
import static no.sikt.graphitron.rewrite.validation.FieldValidationTestHelper.schema;
import static no.sikt.graphitron.rewrite.validation.FieldValidationTestHelper.validate;
import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;

@UnitTier
class ColumnFieldValidationTest {

    enum Case {

        RESOLVED_IMPLICIT("no @field — column name defaults to the GraphQL field name",
            new ColumnBackedField("Film", "title", null, List.of(new ColumnRef("TITLE", "", "")), new no.sikt.graphitron.rewrite.model.CallSiteCompaction.Direct()),
            List.of()),

        RESOLVED_EXPLICIT("@field(name:) overrides the column name",
            new ColumnBackedField("Film", "title", null, List.of(new ColumnRef("FILM_TITLE", "", "")), new no.sikt.graphitron.rewrite.model.CallSiteCompaction.Direct()),
            List.of());

        private final String description;
        private final GraphitronField field;
        private final List<String> errors;

        Case(String description, GraphitronField field, List<String> errors) {
            this.description = description;
            this.field = field;
            this.errors = errors;
        }

        @Override public String toString() { return description; }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Case.class)
    void columnFieldValidation(Case tc) {
        GraphitronType parentType = new GraphitronType.TableType(tc.field.parentTypeName(), null, filmTable());
        assertThat(validate(schema(parentType, tc.field.name(), tc.field)))
            .extracting(ValidationError::message)
            .containsExactlyInAnyOrderElementsOf(tc.errors);
    }
}
