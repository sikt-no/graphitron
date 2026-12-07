package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.GraphitronField.UnclassifiedField;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;

/**
 * Reference-path validation, check 1: an {@code @reference} path whose terminal hop lands on a table
 * other than the carrier field's return-type {@code @table} would compile to generated Java that javac
 * rejects (the {@code terminalAlias} is fed to a {@code $project} overload typed for the return table).
 * The store refuses it as NO_ROUTE_TO_TARGET, pinned by
 * {@code defects/entry-defect-chain-breaks.graphqls}; these cases pin that a path landing on the
 * return table is not refused.
 *
 * <p>The check is added in {@code BuildContext.parsePath}, reusing the already-resolved terminal
 * {@code JoinStep.HasTargetTable.targetTable()}; it never re-derives the hop kind from the directive
 * element. Both terminal {@code {table:}} and terminal {@code {key:}} author forms collapse to the
 * single resolved-target comparison.
 */
@PipelineTier
class ReferencePathTerminalTargetTest {

    private static GraphitronField field(String sdl, String type, String name) {
        return TestSchemaHelper.buildSchema(sdl).field(type, name);
    }

    @Test
    void terminalKeyHop_landingOnReturnTable_classifies() {
        var f = field("""
            type Language @table(name: "language") { name: String }
            type Film @table(name: "film") {
                language: Language @reference(path: [{key: "film_language_id_fkey"}])
            }
            type Query { film: Film }
            """, "Film", "language");
        assertThat(f).isNotInstanceOf(UnclassifiedField.class);
    }

    @Test
    void terminalTableHop_landingOnReturnTable_classifies() {
        // customer -> address is a single FK, so {table: "address"} resolves uniquely and lands on
        // the return type's @table.
        var f = field("""
            type Address @table(name: "address") { district: String }
            type Customer @table(name: "customer") {
                address: Address @reference(path: [{table: "address"}])
            }
            type Query { customer: Customer }
            """, "Customer", "address");
        assertThat(f).isNotInstanceOf(UnclassifiedField.class);
    }

    @Test
    void multiHop_landingOnReturnTable_classifies() {
        // film -> film_actor -> actor; the terminal hop lands on the actor return table.
        var f = field("""
            type Actor @table(name: "actor") { firstName: String @field(name: "first_name") }
            type Film @table(name: "film") {
                soloActor: Actor @reference(path: [
                    {key: "film_actor_film_id_fkey"},
                    {key: "film_actor_actor_id_fkey"}
                ])
            }
            type Query { film: Film }
            """, "Film", "soloActor");
        assertThat(f).isNotInstanceOf(UnclassifiedField.class);
    }

    @Test
    void midPathDisconnect_isRejected_preExistingBehaviour() {
        var f = field("""
            type Actor @table(name: "actor") { firstName: String @field(name: "first_name") }
            type Film @table(name: "film") {
                broken: Actor @reference(path: [
                    {key: "film_language_id_fkey"},
                    {key: "film_actor_actor_id_fkey"}
                ])
            }
            type Query { film: Film }
            """, "Film", "broken");
        assertThat(f).isInstanceOf(UnclassifiedField.class);
    }
}
