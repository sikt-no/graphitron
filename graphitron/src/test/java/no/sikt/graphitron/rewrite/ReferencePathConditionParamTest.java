package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.GraphitronField.UnclassifiedField;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;

/**
 * Reference-path validation, check 2: a path-step {@code @condition} method that <em>concretely</em>
 * types a jOOQ table parameter which does not match the alias the emitter passes it positionally is
 * rejected at classify time. The emitter calls every two-argument condition method as
 * {@code method(sourceAlias, targetAlias)}; a concretely-mistyped parameter would compile to
 * generated Java that javac rejects with an incompatible-types error.
 *
 * <p>The check validates a constraint the author opted into by naming a concrete table; the
 * idiomatic wildcard {@code (Table<?>, Table<?>)} signature stays fully accepted (nothing is
 * assertable about a wildcard slot). Both carriers ({@code On.Predicate} ON-clause and
 * {@code Hop.filter}) and both parameter positions are covered.
 */
@PipelineTier
class ReferencePathConditionParamTest {

    private static final String STUB = "no.sikt.graphitron.rewrite.TestConditionStub";

    private static GraphitronField field(String sdl, String type, String name) {
        return TestSchemaHelper.buildSchema(sdl).field(type, name);
    }

    // ===== Check 2: rejections =====

    @Test
    void conditionOnClause_concreteSourceParamMismatch_isRejected() {
        // Intermediate ON-clause condition: source is `film` (the parent), but the method's
        // parameter 0 is concretely typed `Actor`.
        assertThatThrownBy(() -> field("""
            type Actor @table(name: "actor") { firstName: String }
            type Film @table(name: "film") {
                actors: [Actor!]! @reference(path: [
                    {condition: {className: "%s", method: "intermediateWrongSource"}},
                    {table: "actor"}
                ]) @defaultOrder(primaryKey: true)
            }
            type Query { film: Film }
            """.formatted(STUB), "Film", "actors"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("at parameter 0")
            .hasMessageContaining("CONDITION_NO_OVERLOAD_FOR_PAIR");
    }

    @Test
    void conditionOnClause_terminalConcreteTargetParamMismatch_isRejected() {
        // Chain-ending ON-clause condition: target is the return @table `actor`, but the method's
        // parameter 1 is concretely typed `Film`. The declared target is preferred, so resolution
        // never reads the parameter and without Check 2 this reaches javac.
        assertThatThrownBy(() -> field("""
            type Actor @table(name: "actor") { firstName: String }
            type City @table(name: "city") {
                actor: Actor @reference(path: [
                    {condition: {className: "%s", method: "terminalWrongTarget"}}
                ])
            }
            type Query { city: City }
            """.formatted(STUB), "City", "actor"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("at parameter 1")
            .hasMessageContaining("CONDITION_NO_OVERLOAD_FOR_PAIR");
    }

    @Test
    void whereFilter_concreteParamMismatch_isRejected() {
        // {table:, condition:} whereFilter: the FK hop is film -> film_actor, so the filter's
        // source is `film`, but parameter 0 is concretely typed `Actor`.
        assertThatThrownBy(() -> field("""
            type Actor @table(name: "actor") { firstName: String }
            type Film @table(name: "film") {
                actors: [Actor!]! @reference(path: [
                    {table: "film_actor", condition: {className: "%s", method: "whereFilterWrongSource"}},
                    {table: "actor"}
                ]) @defaultOrder(primaryKey: true)
            }
            type Query { film: Film }
            """.formatted(STUB), "Film", "actors"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("at parameter 0")
            .hasMessageContaining("CONDITION_NO_OVERLOAD_FOR_PAIR");
    }

    // ===== Check 2: happy-path mirrors (no false rejections) =====

    @Test
    void wildcardTableParams_areAccepted() {
        // The idiomatic (Table<?>, Table<?>) signature: nothing is assertable, so the wildcard
        // skip is exercised and the field still classifies.
        var f = field("""
            type Actor @table(name: "actor") { firstName: String }
            type City @table(name: "city") {
                actor: Actor @reference(path: [
                    {condition: {className: "%s", method: "join"}}
                ])
            }
            type Query { city: City }
            """.formatted(STUB), "City", "actor");
        assertThat(f).isNotInstanceOf(UnclassifiedField.class);
    }

    @Test
    void concreteParamsThatMatch_areAccepted() {
        // Terminal condition whose concrete source (City) and target (Actor) parameters both match
        // the aliases the emitter passes.
        var f = field("""
            type Actor @table(name: "actor") { firstName: String }
            type City @table(name: "city") {
                actor: Actor @reference(path: [
                    {condition: {className: "%s", method: "terminalCorrect"}}
                ])
            }
            type Query { city: City }
            """.formatted(STUB), "City", "actor");
        assertThat(f).isNotInstanceOf(UnclassifiedField.class);
    }

    @Test
    void intermediateConcreteParamsThatMatch_areAccepted() {
        // film -> (condition intermediate: Film src, FilmActor tgt) -> actor. Source film matches
        // parameter 0, target film_actor matches parameter 1; classifies.
        var f = field("""
            type Actor @table(name: "actor") { firstName: String }
            type Film @table(name: "film") {
                actors: [Actor!]! @reference(path: [
                    {condition: {className: "%s", method: "intermediate"}},
                    {table: "actor"}
                ]) @defaultOrder(primaryKey: true)
            }
            type Query { film: Film }
            """.formatted(STUB), "Film", "actors");
        assertThat(f).isNotInstanceOf(UnclassifiedField.class);
    }

    // ===== Admitted overload sets at the path-step coordinate =====

    @Test
    void overloadSetAgreeingOnTheTarget_classifiesLikeASingleMethod() {
        // Two declarations arriving at film_actor and departing from two tables. The hop's target is
        // read off the set and the declarations agree on it, so it resolves; the hop's origin is
        // `film`, which one of the two declarations accepts, and per-anchor applicability asks for
        // exactly that. Which declaration javac then selects is javac's business.
        var f = field("""
            type Actor @table(name: "actor") { firstName: String }
            type Film @table(name: "film") {
                actors: [Actor!]! @reference(path: [
                    {condition: {className: "%s", method: "agreeingIntermediate"}},
                    {table: "actor"}
                ]) @defaultOrder(primaryKey: true)
            }
            type Query { film: Film }
            """.formatted(STUB), "Film", "actors");
        assertThat(f).isNotInstanceOf(UnclassifiedField.class);
    }

    @Test
    void overloadSetDisagreeingOnTheTarget_isRejectedAsUnresolvedTarget() {
        // The same admission, a different answer: the hop emits one joined table and the set's
        // second slots name two, so there is nothing for the generator to emit and no consumer call
        // site to defer the choice to. Rejected through the existing unresolved-target path, which
        // is also where a set intending per-branch join topology lands.
        var f = field("""
            type Actor @table(name: "actor") { firstName: String }
            type Film @table(name: "film") {
                actors: [Actor!]! @reference(path: [
                    {condition: {className: "%s", method: "disagreeingIntermediate"}},
                    {table: "actor"}
                ]) @defaultOrder(primaryKey: true)
            }
            type Query { film: Film }
            """.formatted(STUB), "Film", "actors");
        assertThat(f).isInstanceOf(UnclassifiedField.class);
        assertThat(((UnclassifiedField) f).reason())
            .contains("naming different tables")
            .contains("public.actor")
            .contains("public.film_actor");
    }
}
