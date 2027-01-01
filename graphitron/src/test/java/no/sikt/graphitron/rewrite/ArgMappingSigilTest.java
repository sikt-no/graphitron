package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import no.sikt.graphitron.model.grammar.ArgMappingSigil;
import no.sikt.graphitron.model.selection.GraphQLSelectionParseException;

/**
 * Unit-tier pin for {@link ArgMappingSigil}, the shared owner of how an argMapping divides into
 * entries and of its sigil vocabulary: the division ({@link ArgMappingSigil#entries}), what a sigil
 * binds to and the rejections ({@link ArgMappingSigil#binding}). {@code ArgBindingMap.parseArgMapping},
 * which reads its bindings and its overrides off the same entries, is pinned here too. Which directive gives a sigil
 * a meaning is the store's, pinned by its fact documents.
 */
@UnitTier
class ArgMappingSigilTest {

    // ===== entries: what stands between two commas =====

    @Test
    void nullBlankAndTrailingCommas_writeNoEntry() {
        assertThat(ArgMappingSigil.entries(null)).isEmpty();
        assertThat(ArgMappingSigil.entries("  \n ")).isEmpty();
        assertThat(ArgMappingSigil.entries("a: b,, ,\n c: d.e ,")).containsExactly(
            new ArgMappingSigil.Entry("a", "b"), new ArgMappingSigil.Entry("c", "d.e"));
    }

    @Test
    void twoEntriesWithNoCommaBetween_doNotParse() {
        for (String raw : new String[] {"a: x b: y", "title: title title: title", "a: $session b: y", "a: $context.k b: y",
                "$a: x b: y", "$tenant: x b: y", "a: x\n b: y, c: z"}) {
            assertThatThrownBy(() -> ArgMappingSigil.entries(raw)).as(raw)
                .isInstanceOf(GraphQLSelectionParseException.class)
                .hasMessageContaining("writes more than one entry; separate entries with a comma");
            assertThat(ArgBindingMap.parseArgMapping(raw)).as(raw)
                .isInstanceOf(ArgBindingMap.ParsedArgMapping.ParseError.class);
        }
    }

    @Test
    void aParameterNamedWithADollar_isAnEntryLikeAnyOther() {
        assertThat(ArgMappingSigil.entries("$foo: input.id, $tenant: input.id"))
            .containsExactly(new ArgMappingSigil.Entry("$foo", "input.id"), new ArgMappingSigil.Entry("$tenant", "input.id"));
        assertThat(ok("$foo: input.id, $tenant: input.id").overrides())
            .containsExactlyEntriesOf(Map.of("$foo", List.of("input", "id")));
        assertThatThrownBy(() -> ArgMappingSigil.entries("$foo: a..b"))
            .isInstanceOf(GraphQLSelectionParseException.class);
    }

    @Test
    void aComment_saysNothing_andItsCommaDividesNothing() {
        assertThat(ArgMappingSigil.entries("a: x, # first, then: this\n b: $session # last\n, c: \"# no comment\""))
            .containsExactly(new ArgMappingSigil.Entry("a", "x"), new ArgMappingSigil.Entry("b", "$session"),
                new ArgMappingSigil.Entry("c", "\"# no comment\""));
    }

    @Test
    void anEntryNamingNoJavaParameter_doesNotParse() {
        assertThatThrownBy(() -> ArgMappingSigil.entries(": $session"))
            .isInstanceOf(GraphQLSelectionParseException.class);
    }

    // ===== binding: what a sigil binds to =====

    @Test
    void everySigil_readsToItsBinding_andBackToWhatWasWritten() {
        var expected = Map.ofEntries(
            Map.entry("$session", new ArgMappingSigil.Binding.SessionHandle()),
            Map.entry("$session.userId", new ArgMappingSigil.Binding.SessionMember("userId")),
            Map.entry("$source.actor_id", new ArgMappingSigil.Binding.SourceColumn("actor_id")),
            Map.entry("$result", new ArgMappingSigil.Binding.ResultRoot()),
            Map.entry("$result.a.b", new ArgMappingSigil.Binding.ResultPath(List.of("a", "b"))),
            Map.entry("$error", new ArgMappingSigil.Binding.ErrorRoot()),
            Map.entry("$error.__typename", new ArgMappingSigil.Binding.ErrorPath(List.of("__typename"))),
            Map.entry("$scope.responseKey", new ArgMappingSigil.Binding.ScopeMember("responseKey")),
            Map.entry("$parentKeys", new ArgMappingSigil.Binding.ParentKeys()));
        expected.forEach((rhs, binding) -> {
            assertThat(ArgMappingSigil.binding(rhs)).isEqualTo(binding);
            assertThat(ArgMappingSigil.binding(rhs).raw()).isEqualTo(rhs);
        });
    }

    @Test
    void aSigilInAShapeItDoesNotTake_isRefusedNamingTheForm() {
        refuses(ArgMappingSigil::deepSessionPathMessage, "$session.a.b", "$session.");
        refuses(ArgMappingSigil::malformedErrorPathMessage, "$error.", "$error.a..b");
        refuses(ArgMappingSigil::malformedContextKeyMessage, "$context.", "$context.a.b");
        refuses(ArgMappingSigil::unknownSigilMessage, "$handle", "$source", "$source.", "$source.a.b", "$parentKeys.x");
    }

    private static void refuses(java.util.function.UnaryOperator<String> message, String... written) {
        for (String rhs : written) {
            assertThatThrownBy(() -> ArgMappingSigil.binding(rhs)).as(rhs)
                .isInstanceOf(GraphQLSelectionParseException.class).hasMessage(message.apply(rhs));
        }
    }

    // ===== parseArgMapping: the bindings beside the overrides =====

    private static ArgBindingMap.ParsedArgMapping.Ok ok(String raw) {
        return (ArgBindingMap.ParsedArgMapping.Ok) ArgBindingMap.parseArgMapping(raw);
    }

    @Test
    void parseArgMapping_carriesBindingsBesideTheOverrides() {
        var ok = ok("inputs: input, identity: $session, kvote: input.kvoteId");
        assertThat(ok.overrides()).containsExactly(
            Map.entry("inputs", List.of("input")), Map.entry("kvote", List.of("input", "kvoteId")));
        assertThat(ok.sigilBindings())
            .containsExactlyEntriesOf(Map.of("identity", new ArgMappingSigil.Binding.SessionHandle()));
    }

    @Test
    void parseArgMapping_passesOverAContextPair_andLosesNoEntryBesideIt() {
        var ok = ok("tenant: $context.tenantId, pMinLength: minLength");
        assertThat(ok.sigilBindings()).isEmpty();
        assertThat(ok.overrides()).containsExactlyEntriesOf(Map.of("pMinLength", List.of("minLength")));
        assertThat(ArgMappingSigil.contextKey("$context.tenantId")).isEqualTo("tenantId");
    }

    @Test
    void parseArgMapping_oneParameterTwice_rejects() {
        for (String raw : new String[] {"identity: someArg, identity: $session", "identity: $session, identity: $session"}) {
            assertThat(ArgBindingMap.parseArgMapping(raw)).isInstanceOfSatisfying(
                ArgBindingMap.ParsedArgMapping.ParseError.class, error ->
                    assertThat(error.message()).contains("duplicate entries for Java parameter 'identity'"));
        }
    }

    // ===== texts: a quoted right-hand side =====

    @Test
    void commaAndDotInsideAText_belongToIt() {
        var entries = ArgMappingSigil.entries("nb: \"Mangelen, finnes. ikke\", nn: \"x\", id: input.id");
        assertThat(entries).containsExactly(
            new ArgMappingSigil.Entry("nb", "\"Mangelen, finnes. ikke\""),
            new ArgMappingSigil.Entry("nn", "\"x\""),
            new ArgMappingSigil.Entry("id", "input.id"));
        assertThat(entries.get(0).literal()).isEqualTo("Mangelen, finnes. ikke");
        assertThat(entries.get(2).literal()).isNull();
    }

    @Test
    void everyJsonEscape_isUndone() {
        assertThat(ArgMappingSigil.literalValue("\"q\\\" b\\\\ s\\/ \\b\\f\\n\\r\\t \\u00e6\""))
            .isEqualTo("q\" b\\ s/ \b\f\n\r\t \u00e6");
        // An escaped quote keeps a comma after it inside the text.
        assertThat(ArgMappingSigil.entries("a: \"x\\\", y\"")).containsExactly(
            new ArgMappingSigil.Entry("a", "\"x\\\", y\""));
    }

    @Test
    void anUnknownEscape_doesNotParse() {
        assertThatThrownBy(() -> ArgMappingSigil.entries("a: \"x\\q\""))
            .isInstanceOf(GraphQLSelectionParseException.class)
            .hasMessageContaining("\\q");
        assertThatThrownBy(() -> ArgMappingSigil.literalValue("\"\\u12\""))
            .isInstanceOf(GraphQLSelectionParseException.class);
    }

    @Test
    void anUnterminatedText_doesNotParse() {
        assertThatThrownBy(() -> ArgMappingSigil.entries("a: \"open, b: input.b"))
            .isInstanceOf(GraphQLSelectionParseException.class)
            .hasMessageContaining("not closed");
        assertThatThrownBy(() -> ArgMappingSigil.entries("a: \"closed\" trailing"))
            .isInstanceOf(GraphQLSelectionParseException.class);
    }

    @Test
    void aBlockStringMappingAcrossLines_readsEachText() {
        var entries = ArgMappingSigil.entries("""

              nb: "Mangelen finnes ikke",
              nn: "Mangelen finst ikkje",
              en: "The deficiency does not exist"
            """);
        assertThat(entries).extracting(ArgMappingSigil.Entry::parameter, ArgMappingSigil.Entry::literal)
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple("nb", "Mangelen finnes ikke"),
                org.assertj.core.groups.Tuple.tuple("nn", "Mangelen finst ikkje"),
                org.assertj.core.groups.Tuple.tuple("en", "The deficiency does not exist"));
    }

    @Test
    void aText_isNoBindingHere() {
        assertThat(ArgBindingMap.parseArgMapping("label: \"x\", id: input.id")).isInstanceOfSatisfying(
            ArgBindingMap.ParsedArgMapping.ParseError.class, error ->
                assertThat(error.message()).isEqualTo(ArgMappingSigil.textMessage("\"x\"")));
    }

    @Test
    void spans_overASingleQuotedStringsEscaping_readAnEscapedQuoteAsAQuote() {
        // A single-quoted GraphQL string as the language server holds it: nb: \"x, y\", b: c
        String escaped = "a: \\\"x, y\\\", b: c";
        assertThat(ArgMappingSigil.spans(escaped, true))
            .containsExactly(new ArgMappingSigil.Span(0, 11), new ArgMappingSigil.Span(12, 17));
    }
}
