package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.diagnostics.Diagnostics;
import no.sikt.graphitron.lsp.parsing.DirectivePolicy;
import no.sikt.graphitron.lsp.state.FileSnapshot;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Census-aware validation for known directives. Cleans-vs-typo test
 * matrix per directive plus the "no false positives on neutral schema"
 * sanity check.
 *
 * <p>Every value arm reads the fact store, so each case reads a fact document's graph: the
 * {@code sql_} arms the generated jOOQ catalog, the {@code code_} arms the classpath corpus, the
 * {@code @node} and member arms what the document's schema declares. A case's buffer is written
 * against the document it reads, since a member name resolves against the scope the store gives the
 * buffer's own type and field.
 */
class DiagnosticsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * The census document: the catalog, the classpath corpus, {@code Film} bound to {@code film},
     * {@code FilmNode} a node over it, and {@code FilmReferrer} a union of table-bound types that are
     * not nodes.
     */
    private static final String KEYS = StoreFixture.CENSUS;
    /** {@code Missing} bound to a table the catalog does not have. */
    private static final String SPELLING = "defects/entry-defect-table-spelling";
    /** {@code FilmCard}, which a producer grounds on the {@code TitleRecord} record. */
    private static final String BACKINGS = "scenarios/producer-backing-shapes";
    /** A graph that declares no catalog: the classpath is read, no generated model is. */
    private static final String NO_CATALOG = "scenarios/result-handed-record";
    /** Paths and {@code @defaultOrder} sites whose scope is the table they land on. */
    private static final String UNITS = "scenarios/projection-unit";
    /** {@code Film.nowhere}, whose path names a table the catalog lacks. */
    private static final String TARGET_COLUMNS = "defects/field-target-column";
    /** A discriminated interface's participant reaching film down a key, and no node anywhere. */
    private static final String PARTICIPANTS = "scenarios/participant-fields";
    /** {@code Occupant}, a union whose members are node types. */
    private static final String POLYMORPHIC_IDS = "scenarios/node-id-instruction-polymorphic";
    /** A graph declaring {@code @tag(name: String!)} itself, no federation link bringing it in. */
    private static final String AUTHORED_TAG = "scenarios/minted-tag-intersection";
    /** A graph whose federation link imports {@code @key} and {@code @inaccessible}. */
    private static final String FEDERATION_LINK = "scenarios/voucher-accept-mixed-key";
    /** A graph whose federation link imports {@code @key} alone. */
    private static final String FEDERATION_KEY = "scenarios/federation-key-inferred-bare";
    /** A graph declaring {@code @auth(role: String!, policy: Policy)} and its input type. */
    private static final String AUTHORED_INPUT = "scenarios/authored-directive-input-argument";

    /**
     * The classes the class-name, method and scalar arms name, all in the corpus. {@code SHELF} declares
     * one method taking nothing; {@code CARRIERS} declares two taking named parameters and,
     * deliberately, no {@code missing}; {@code FIELDS} declares lifters; {@code NAMELESS} was compiled
     * without {@code -parameters}; {@code SCALARS} declares a scalar constant of the consumer's own.
     */
    private static final String SHELF = "no.sikt.graphitron.rewrite.test.services.FilmShelfService";
    private static final String CARRIERS = "no.sikt.graphitron.rewrite.test.services.FilmCarrierService";
    private static final String FIELDS = "no.sikt.graphitron.rewrite.test.extensions.FilmFields";
    private static final String NAMELESS = "no.sikt.graphitron.rewrite.test.nameless.NamelessService";
    private static final String SCALARS = "no.sikt.graphitron.rewrite.test.scalars.Scalars";

    @Test
    void unknownTableNameProducesError() {
        var file = file("""
            type Foo @table(name: "MISSING") {
                bar: Int
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("MISSING").contains("table");
        assertThat(diags.get(0).getSeverity()).isEqualTo(DiagnosticSeverity.Error);
    }

    @Test
    void knownTableNameProducesNoError() {
        var file = file("""
            type Film @table(name: "film") {
                bar: Int
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void unknownColumnNameProducesError() {
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @field(name: "TYPO")
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("TYPO").contains("column");
    }

    @Test
    void javaFieldNameProducesNoError() {
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @field(name: "TITLE")
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void sqlColumnNameProducesNoDiagnostic() {
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @field(name: "title")
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    /**
     * The {@code @table} is the typo, not the {@code @field}, and only the real mistake is reported.
     * Nothing suppresses the second one: a binding that resolves to no table scopes the type to
     * nothing, so there is no column list for the member name to be absent from. Read against a graph
     * whose {@code Missing} is bound to that same unknown table, because the subject is what the store
     * makes of the binding.
     */
    @Test
    void unknownColumnButUnknownTableSuppressesDuplicateField() {
        var file = file("""
            type Missing @table(name: "no_such_table") {
                bar: Int @field(name: "anything")
            }
            """);

        var diags = compute(file, SPELLING);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("no_such_table");
    }

    @Test
    void unknownRecordComponentProducesError() {
        // Two answers meet here and neither is an SDL directive on the buffer. That the parent resolves to a class, and which class, is
        // the store's: a producer in the document's graph grounds FilmCard on a corpus record. What
        // the class offers is the census's, so the accept line is the compiler's record header rather
        // than a list this fixture wrote, and the word the message uses for the member comes from the
        // arm the relation chose for the class.
        var file = file("""
            type FilmCard {
                bar: Int @field(name: "TYPO")
            }
            """);

        var diags = compute(file, BACKINGS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage())
            .contains("TYPO").contains("component").contains(RECORD);
    }

    @Test
    void knownRecordComponentProducesNoError() {
        var file = file("""
            type FilmCard {
                bar: Int @field(name: "title")
            }
            """);

        var diags = compute(file, BACKINGS);

        assertThat(diags).isEmpty();
    }

    // ===== @field(name:) member validation inside extend type X { ... } =====

    @Test
    void unknownColumnInsideTypeExtensionProducesError() {
        // The AST node DeclarationKind.enclosing returns is the extension; member validation resolves
        // what the parent type's members answer to by type name, so even though @table lives on the
        // definition in another file, the diagnostic fires.
        var file = file("""
            extend type Film {
                bar: Int @field(name: "MISSING")
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("MISSING").contains("column");
    }

    @Test
    void knownColumnInsideTypeExtensionProducesNoError() {
        var file = file("""
            extend type Film {
                bar: Int @field(name: "title")
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void unknownReferenceKeyProducesError() {
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @reference(path: [{key: "NOPE"}])
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("NOPE").contains("foreign key");
    }

    @Test
    void knownReferenceKeyProducesNoError() {
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @reference(path: [{key: "FILM__FILM_LANGUAGE_ID_FKEY"}])
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void knownReferenceKeyMatchesCaseInsensitively() {
        // Mirrors JooqCatalog.findForeignKey(name, source), which the runtime
        // resolver uses with equalsIgnoreCase. The LSP must not flag a
        // lowercased FK name the generator would accept.
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @reference(path: [{key: "film__film_language_id_fkey"}])
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void referenceKeyResolvesUnderTheSqlConstraintName() {
        // The census carries both namespaces a key can be named in, and the generator resolves either,
        // so an author who wrote the SQL constraint name is not red-squiggled for it. The projection
        // carried only the generated constant, so this was a false positive on a name the build accepts
        // and the completion arm on this very coordinate offers.
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @reference(path: [{key: "film_language_id_fkey"}])
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void schemaQualifiedReferenceKeyProducesNoError() {
        // A valid key: may carry a leading schema qualifier ("multischema_a.note_event_fk").
        // The qualifier scopes to the declaring schema rather than being stripped and forgotten, which
        // is how the generator's own resolver reads it.
        var file = file("""
            type Foo @table(name: "note") {
                bar: Int @reference(path: [{key: "multischema_a.note_event_fk"}])
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void schemaQualifiedReferenceKeyUnderTheWrongSchemaProducesError() {
        // dup_gizmo_fk is declared in multischema_a only. Under the projection the qualifier was
        // stripped and the bare name matched, so a key named under a schema that does not declare it
        // was waved through; the census carries the declaring schema, so the qualifier binds.
        var file = file("""
            type Foo @table(name: "gizmo") {
                bar: Int @reference(path: [{key: "multischema_b.dup_gizmo_fk"}])
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("multischema_b.dup_gizmo_fk");
    }

    @Test
    void aCensusWithNoCatalogDefersOnEveryCatalogName() {
        // The consumer's generated model is not there yet: no table resolves, no key resolves, and
        // nothing they wrote is wrong about a catalog nobody has generated. The same argument the
        // class arm defers on, on the other census. Both names are misspelled, and either would be
        // reported against a graph that has a catalog, as unknownTableNameProducesError and
        // unknownReferenceKeyProducesError show.
        var file = file("""
            type Foo @table(name: "flim") {
                bar: Int @reference(path: [{key: "film_langauge_id_fkey"}])
            }
            """);

        assertThat(compute(file, NO_CATALOG)).isEmpty();
    }

    @Test
    void schemaQualifiedReferenceKeyWithUnknownBareNameStillProducesError() {
        // A qualified spelling must not swallow a genuinely unknown key: no constraint of that name is
        // declared under that schema, and the message echoes the full author value.
        var file = file("""
            type Foo @table(name: "note") {
                bar: Int @reference(path: [{key: "multischema_a.NOPE"}])
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("multischema_a.NOPE").contains("foreign key");
    }

    @Test
    void aTablesOwnPrimaryKeyIsNotAnUnknownKey() {
        // The identity join a same-table field writes names the table's primary key; whether the
        // build admits it there is the classifier's rule, not a question of whether the name exists.
        var known = file("""
            type Film @table(name: "film") {
                bar: Int @reference(path: [{key: "film_pkey"}])
                baz: Int @reference(path: [{key: "FILM_PKEY"}])
            }
            """);
        assertThat(compute(known, KEYS)).isEmpty();

        var misspelled = file("""
            type Film @table(name: "film") {
                bar: Int @reference(path: [{key: "film_pkye"}])
            }
            """);
        var diags = compute(misspelled, KEYS);
        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("film_pkye");
    }

    @Test
    void unknownReferenceTableProducesError() {
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @reference(path: [{table: "MISSING"}])
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("MISSING");
    }

    // ===== @field(name:) on @reference path field validates against terminal table =====

    @Test
    void outputTableWithReferencePathValidatesAgainstTerminalTable() {
        // The named column lives on the path's terminal table, language, and not on film, so that
        // is the table the check runs against and a clean schema raises nothing.
        var file = file("""
            type Film @table(name: "film") {
                languageName: String @reference(path: [{key: "film_language_id_fkey"}]) @field(name: "NAME")
            }
            """);

        assertThat(compute(file, UNITS)).isEmpty();
    }

    @Test
    void unresolvedReferencePathColumnSilentOnLspSide() {
        // The path names a table the catalog does not have, so it reaches nothing and there is no
        // table to check the column against. The report that names the real problem is the one to
        // leave standing; a second one blaming the enclosing type's own table would name the wrong
        // end of the join.
        var file = file("""
            type Film @table(name: "film") {
                nowhere: String @field(name: "TYPO") @reference(path: [{table: "no_such_table"}])
            }
            """);

        assertThat(compute(file, TARGET_COLUMNS)).noneMatch(d -> d.getMessage().contains("Unknown column"));
    }

    // ===== @field(name:) on a @table-interface participant cross-table reference =====
    //              validates against the @reference terminal table, not the participant's @table

    @Test
    void participantCrossTableReferenceValidatesAgainstTerminalTable() {
        // Single-table-interface participant: the enclosing @table is "content" but the field
        // reaches a column on "film" through a single-hop @reference. "RATING" exists on "film"
        // but not on "content"; validation targets the terminal table, so a schema that builds
        // clean raises no false-positive "Unknown column 'RATING' on table 'content'."
        var file = file("""
            type FilmContent implements Content @table(name: "content") @discriminator(value: "FILM") {
                rating: MpaaRating @reference(path: [{key: "content_film_id_fkey"}]) @field(name: "RATING")
            }
            """);

        assertThat(compute(file, PARTICIPANTS)).isEmpty();
    }

    @Test
    void participantCrossTableReferenceBogusColumnCitesTerminalTable() {
        // The wrong-table message is the user-visible bug: a bogus column must be reported
        // against the terminal table ("film"), never the participant's own @table ("content").
        var file = file("""
            type FilmContent implements Content @table(name: "content") @discriminator(value: "FILM") {
                rating: MpaaRating @reference(path: [{key: "content_film_id_fkey"}]) @field(name: "NOPE")
            }
            """);
        var diags = compute(file, PARTICIPANTS);

        assertThat(diags).anyMatch(d -> d.getMessage().contains("Unknown column 'NOPE' on table 'film'"));
        assertThat(diags).noneMatch(d -> d.getMessage().contains("on table 'content'"));
    }

    // ===== @defaultOrder(fields: [{name:}]) validates against the element table =====

    @Test
    void defaultOrderFieldNameValidatesAgainstElementTable() {
        // The enclosing @table is "category"; the list field navigates to "film". "TITLE"
        // exists on the element table, so a valid @defaultOrder column raises no diagnostic.
        var file = file("""
            type Category @table(name: "category") {
                films: [Film!]! @reference(path: [{table: "film_category"}, {table: "film"}])
                    @defaultOrder(fields: [{name: "TITLE"}])
            }
            """);

        assertThat(compute(file, UNITS)).isEmpty();
    }

    @Test
    void defaultOrderFieldNameBogusColumnCitesElementTable() {
        // A bogus @defaultOrder column must be reported against the element table ("film"),
        // never the enclosing type's @table ("category"): the ordering column lives where the
        // field navigates to, and the site's resolved scope says so.
        var file = file("""
            type Category @table(name: "category") {
                films: [Film!]! @reference(path: [{table: "film_category"}, {table: "film"}])
                    @defaultOrder(fields: [{name: "NOPE"}])
            }
            """);
        var diags = compute(file, UNITS);

        assertThat(diags).anyMatch(d -> d.getMessage().contains("Unknown column 'NOPE' on table 'film'"));
        assertThat(diags).noneMatch(d -> d.getMessage().contains("on table 'category'"));
    }

    @Test
    void defaultOrderFieldNameBesideAPathIsSilent() {
        // Beside a path: the name is a column of the table the path lands on (language), which the
        // field's own scope (film) does not answer, so the editor says nothing rather than checking
        // it against the wrong table: NAME, valid on language and not on film, is not reported.
        // The same name without a path is still checked against film.
        var file = file("""
            type Category @table(name: "category") {
                filmsByOriginalLanguage: [Film!]! @reference(path: [{table: "film_category"}, {table: "film"}])
                    @defaultOrder(fields: [{name: "NAME", path: [{key: "film_original_language_id_fkey"}]}])
                films: [Film!]! @reference(path: [{table: "film_category"}, {table: "film"}])
                    @defaultOrder(fields: [{name: "NAME"}])
            }
            """);

        assertThat(compute(file, UNITS))
            .singleElement()
            .satisfies(d -> assertThat(d.getMessage()).contains("Unknown column 'NAME' on table 'film'"));
    }

    @Test
    void emptyArgumentValueProducesNoError() {
        // Mid-edit state: cursor sits in an empty quoted value. We
        // suggest completions but do not yelp at the empty string.
        var file = file("""
            type Foo @table(name: "") {
                bar: Int @field(name: "")
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void diagnosticRangeCoversTheArgumentValueWithQuotes() {
        var file = file("""
            type Foo @table(name: "MISSING") {
                bar: Int
            }
            """);

        var diags = compute(file, KEYS);

        var d = diags.get(0);
        // The reported range should sit on line 0 of the source.
        assertThat(d.getRange().getStart().getLine()).isZero();
        // Range covers the quoted token (start before opening quote, end after).
        assertThat(d.getRange().getStart().getCharacter())
            .isLessThan(d.getRange().getEnd().getCharacter());
    }

    @Test
    void unknownServiceClassProducesError() {
        var file = file("""
            type Query {
                x: Int @service(service: {className: "com.example.Missing", method: "foo"})
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        // The message states the census's scope and leaves the cause open: the store cannot
        // tell a typo from a real class in an undeclared jar, and "not found on the compile
        // classpath" would be false for the latter, which the codegen loader does resolve.
        assertThat(diags.get(0).getMessage())
            .contains("com.example.Missing")
            .contains("census covers this module and its declared dependencies")
            .doesNotContain("Not found on the compile classpath");
    }

    @Test
    void unknownConditionClassProducesError() {
        var file = file("""
            type Query {
                x: Int @condition(condition: {className: "com.example.Missing", method: "foo"})
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("Missing");
    }

    @Test
    void recordClassName_carveOut_producesNoUnknownClassError() {
        // @record is deprecated and ignored — its className binds no class, so an unresolvable
        // className raises no "Unknown class" diagnostic (the carve-out gates on the enclosing
        // directive name). The same coordinate under @enum/@service still validates.
        var file = file("""
            input FooInput @record(record: {className: "com.example.Missing"}) {
                bar: Int
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void knownServiceClassProducesNoError() {
        // shelf takes no parameters, so this also pins that no -parameters warning fires for one.
        var file = file("""
            type Query {
                x: Int @service(service: {className: "%s", method: "shelf"})
            }
            """.formatted(SHELF));

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void unknownMethodOnKnownClassProducesError() {
        var file = file("""
            type Query {
                x: Int @service(service: {className: "%s", method: "missing"})
            }
            """.formatted(CARRIERS));

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("missing").contains("FilmCarrierService");
    }

    @Test
    void unknownMethodOnKnownConditionClassProducesError() {
        var file = file("""
            type Query {
                x: Int @condition(condition: {className: "%s", method: "missing"})
            }
            """.formatted(CARRIERS));

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("missing").contains("FilmCarrierService");
    }

    /**
     * Which directives' method slots the method arm validates: those naming a live invocation, and
     * not {@code @record} / {@code @enum}, whose class reference wraps a type rather than a method.
     */
    @Test
    void onlyDirectivesNamingALiveInvocationHaveTheirMethodValidated() {
        assertThat(DirectivePolicy.bindsLiveMethod("externalField")).isTrue();
        assertThat(DirectivePolicy.bindsLiveMethod("reference")).isTrue();
        assertThat(DirectivePolicy.bindsLiveMethod("record")).isFalse();
        assertThat(DirectivePolicy.bindsLiveMethod("enum")).isFalse();
    }

    @Test
    void knownMethodOnKnownClassProducesNoError() {
        var file = file("""
            type Query {
                x: Int @service(service: {className: "%s", method: "filmsByIds"})
            }
            """.formatted(CARRIERS));

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void methodWithNullParameterNamesProducesParametersWarning() {
        // The only overload of `list` takes one parameter and carries no name for it, which is what
        // a class compiled without -parameters records, so no overload of the name has names to offer.
        var file = file("""
            type Query {
                x: Int @service(service: {className: "%s", method: "list"})
            }
            """.formatted(NAMELESS));

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getSeverity()).isEqualTo(DiagnosticSeverity.Warning);
        assertThat(diags.get(0).getMessage()).contains("-parameters");
    }

    @Test
    void unknownExternalFieldClassProducesError() {
        var file = file("""
            type Foo {
                bar: Int @externalField(reference: {className: "com.example.Missing"})
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("Missing").contains("class");
    }

    @Test
    void unknownEnumClassProducesError() {
        var file = file("""
            enum Foo @enum(enumReference: {className: "com.example.Missing"}) { A B }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("Missing");
    }

    @Test
    void unknownReferencePathConditionClassProducesError() {
        var file = file("""
            type Foo {
                bar: Int @reference(path: [{condition: {className: "com.example.Missing", method: "foo"}}])
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("Missing");
    }

    @Test
    void knownExternalFieldClassProducesNoError() {
        var file = file("""
            type Foo {
                bar: Int @externalField(reference: {className: "%s", method: "title"})
            }
            """.formatted(FIELDS));

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void emptyExternalReferencesSuppressesUnknownClassDiagnostic() {
        // Pre-`mvn compile` state: the scanner has nothing yet. Reporting
        // every reference as unknown in that state would be noise.
        var file = file("""
            type Query {
                x: Int @service(service: {className: "com.example.RealService", method: "foo"})
            }
            """);

        var diags = computeWithoutClasspath(file);

        assertThat(diags).isEmpty();
    }

    @Test
    void unknownDirectiveProducesWarning() {
        // A captured graph declaring no @tabel: the typo lands in the warn arm because the
        // definitions the graph holds rule out the "the author declared it" branch. The verdict is
        // against what the graph last captured, with no freshness gate over it, so a buffer whose
        // schema will not parse reports here rather than falling silent.
        var file = file("""
            type Foo @tabel(name: "film") {
                bar: Int
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("@tabel").contains("Unknown directive");
        assertThat(diags.get(0).getSeverity()).isEqualTo(DiagnosticSeverity.Warning);
    }

    @Test
    void unknownDirectiveSilencedBeforeAnyCapture() {
        // Pre-build state: nothing has been captured, so the graph holds no directive definitions
        // to judge a name against. Silence avoids punishing the user for a typo that may well be
        // their own `@auth` / `@key` / similar, declared in a schema no capture has read yet.
        var file = file("""
            type Foo @tabel(name: "film") {
                bar: Int
            }
            """);

        assertThat(computeWithoutStore(file)).isEmpty();
    }

    @Test
    void userDeclaredDirectiveSilencedByItsOwnDeclaration() {
        // Canonical motivating case: federation directives, @auth-style guards and the rest are
        // declarations in the consumer's own schema, so capture holds them exactly as it holds
        // graphitron's, and the arm silences instead of pelting one warning per use.
        // The graph declares @tag itself and links no federation that would bring it in.
        var diags = compute(file("""
            directive @tag(name: String!) repeatable on FIELD_DEFINITION | OBJECT
            type Query {
                films: [Film!] @asConnection @tag(name: "public")
            }
            """), AUTHORED_TAG);

        assertThat(diags).isEmpty();
    }

    @Test
    void directivesTheFederationLinkBringsInAreKnown() {
        // The live report: under an authored federation link the generator accepted @key and @tag
        // and the editor called both unknown, judging against the definitions documents write. The
        // composed vocabulary holds what the link brings in, so neither of the two this link
        // imports is flagged.
        var diags = compute(file("""
            extend schema @link(url: "https://specs.apollo.dev/federation/v2.10", import: ["@key", "@inaccessible"])
            type Enrolment @table(name: "vouched_enrolment") @key(fields: "orgId caseId") {
                personId: Int! @field(name: "person_id") @inaccessible
            }
            """), FEDERATION_LINK);

        assertThat(diags).isEmpty();
    }

    @Test
    void aFederationDirectiveIsCheckedAgainstItsOwnArguments() {
        // The arguments come with the vocabulary: a name @key does not declare is flagged as it would
        // be on a directive a document defines.
        var diags = compute(file("""
            extend schema @link(url: "https://specs.apollo.dev/federation/v2.10", import: ["@key"])
            type Pairing @key(feilds: "id") {
                id: ID!
            }
            """), FEDERATION_KEY);

        assertThat(diags).extracting(org.eclipse.lsp4j.Diagnostic::getMessage)
            .anySatisfy(message -> assertThat(message).contains("feilds"));
    }

    @Test
    void specBuiltinDirectivesAreNotFlagged() {
        // @deprecated is a GraphQL spec built-in; it appears in user
        // schemas but not in graphitron's bundled directives.graphqls.
        // The unknown-directive validator skips spec built-ins.
        var file = file("""
            type Film @table(name: "film") {
                old: Int @deprecated(reason: "use new")
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void unknownTopLevelArgProducesWarning() {
        var file = file("""
            type Foo @table(neme: "film") {
                bar: Int
            }
            """);

        var diags = compute(file, KEYS);

        // No required-arg miss because @table(name:) is optional.
        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage())
            .contains("'neme'").contains("Unknown argument").contains("@table");
        assertThat(diags.get(0).getSeverity()).isEqualTo(DiagnosticSeverity.Warning);
    }

    @Test
    void unknownNestedInputFieldProducesWarning() {
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @reference(path: [{tabel: "x"}])
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage())
            .contains("'tabel'").contains("ReferenceElement");
        assertThat(diags.get(0).getSeverity()).isEqualTo(DiagnosticSeverity.Warning);
    }

    @Test
    void missingRequiredArgProducesWarning() {
        // @field(name: String!) — the name arg is required.
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @field
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage())
            .contains("Missing required argument").contains("'name'").contains("@field");
        assertThat(diags.get(0).getSeverity()).isEqualTo(DiagnosticSeverity.Warning);
    }

    @Test
    void presentRequiredArgProducesNoWarning() {
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @field(name: "TITLE")
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    // @scalarType(scalar:) diagnostics.

    @Test
    void scalarType_malformedReference_producesError() {
        var file = file("""
            scalar Money @scalarType(scalar: "NoDotsHere")
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getSeverity()).isEqualTo(DiagnosticSeverity.Error);
        assertThat(diags.get(0).getMessage())
            .contains("NoDotsHere")
            .contains("fully.qualified.Class.FIELD");
    }

    @Test
    void scalarType_trailingDot_producesError() {
        var file = file("""
            scalar Money @scalarType(scalar: "%s.")
            """.formatted(SCALARS));

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("fully.qualified.Class.FIELD");
    }

    @Test
    void scalarType_unknownClass_producesError() {
        var file = file("""
            scalar Money @scalarType(scalar: "com.example.Missing.MONEY")
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getSeverity()).isEqualTo(DiagnosticSeverity.Error);
        assertThat(diags.get(0).getMessage())
            .contains("com.example.Missing")
            .contains("@scalarType");
    }

    @Test
    void scalarType_knownClass_producesNoDiagnostic() {
        var file = file("""
            scalar Money @scalarType(scalar: "%s.MONEY")
            """.formatted(SCALARS));

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void scalarType_emptyValueProducesNoDiagnostic() {
        // Mid-edit state: empty quoted value. Completion fires, diagnostics
        // stay quiet so the user is not yelled at while still typing.
        var file = file("""
            scalar Money @scalarType(scalar: "")
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void scalarType_emptyExternalReferencesSuppressesUnknownClass() {
        // Pre-`mvn compile` state: scanner saw nothing. Reporting every
        // reference as unknown would be noise; defer to the build-tier
        // resolver. Mirrors the @service / @condition class-name policy.
        var file = file("""
            scalar Money @scalarType(scalar: "com.example.Missing.MONEY")
            """);

        var diags = computeWithoutClasspath(file);

        assertThat(diags).isEmpty();
    }

    // ---- Arg validation on user-declared directives, which is the same walk over the same rows. ----

    @Test
    void userDirectiveUnknownTopLevelArg_warns() {
        // @auth(rle: "admin") against a graph that declares @auth(role: String!, policy: Policy).
        // Warns on `rle`. The typo also leaves `role` absent, so the required-arg arm fires a second
        // warning, which is the same pair graphitron's own directives produce on the same shape.
        var diags = compute(file("""
            type Query {
                customers: [String!]! @auth(rle: "admin")
            }
            """), AUTHORED_INPUT);

        assertThat(diags).hasSize(2);
        assertThat(diags).extracting(d -> d.getMessage())
            .anyMatch(m -> m.contains("'rle'") && m.contains("Unknown argument") && m.contains("@auth"))
            .anyMatch(m -> m.contains("Missing required argument") && m.contains("'role'"));
        assertThat(diags).allMatch(d -> d.getSeverity() == DiagnosticSeverity.Warning);
    }

    @Test
    void userDirectiveMissingRequiredArg_warns() {
        var diags = compute(file("""
            type Query {
                customers: [String!]! @auth
            }
            """), AUTHORED_INPUT);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage())
            .contains("Missing required argument").contains("'role'").contains("@auth");
        assertThat(diags.get(0).getSeverity()).isEqualTo(DiagnosticSeverity.Warning);
    }

    @Test
    void userDirectivePresentRequiredArg_silent() {
        var diags = compute(file("""
            type Query {
                customers: [String!]! @auth(role: "admin")
            }
            """), AUTHORED_INPUT);

        assertThat(diags).isEmpty();
    }

    /**
     * The asymmetry the two validators carried is gone with them: only the bundled one descended
     * into object literals, the projection of user directives holding argument names and no input
     * shapes. One relation describes both populations, so an author's own input type nests exactly
     * as {@code ReferenceElement} does.
     */
    @Test
    void userDirectiveUnknownNestedInputField_warns() {
        var diags = compute(file("""
            type Query {
                films: [Film!]! @auth(role: "admin", policy: {scpe: "all"})
            }
            """), AUTHORED_INPUT);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("'scpe'").contains("'Policy'");
        assertThat(diags.get(0).getSeverity()).isEqualTo(DiagnosticSeverity.Warning);
    }

    @Test
    void userDirectiveArgsUnjudgedBeforeAnyCapture() {
        // No capture, no definitions, no verdict: the typo is silent until the graph has been read,
        // which is the same deferral the value arms take on an empty census.
        var file = file("""
            type Query {
                customers: [String!]! @auth(rle: "admin")
            }
            """);

        assertThat(computeWithoutStore(file)).isEmpty();
    }

    // @node(keyColumns:) and @nodeId(typeName:) diagnostics.

    @Test
    void nodeKeyColumns_unknownElement_producesError() {
        // One valid element, one typo'd element. Exactly one diagnostic,
        // on the typo'd element node — the leaf walk fans the list out
        // into per-element leaves and CatalogColumnBinding dispatches on
        // each independently.
        var file = file("""
            type FilmNode implements Node @table(name: "film") @node(keyColumns: ["TITLE", "MISSING"]) {
                id: ID
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("MISSING").contains("column");
        assertThat(diags.get(0).getSeverity()).isEqualTo(DiagnosticSeverity.Error);
    }

    @Test
    void nodeKeyColumns_allValid_producesNoError() {
        var file = file("""
            type FilmNode implements Node @table(name: "film") @node(keyColumns: ["FILM_ID", "TITLE"]) {
                id: ID
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void nodeLegacyKeyColumns_unknownElement_producesError() {
        // The legacy list binds as keyColumns does: each element is checked against the table.
        var file = file("""
            type FilmNode implements Node @table(name: "film") @node(legacyKeyColumns: ["FILM_ID", "MISSING"]) {
                id: ID
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("MISSING").contains("column");
        assertThat(diags.get(0).getSeverity()).isEqualTo(DiagnosticSeverity.Error);
    }

    @Test
    void nodeIdTypeName_unknownType_producesError() {
        var file = file("""
            type Query {
                x(id: ID @nodeId(typeName: "Missing")): Int
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("Missing").contains("@node");
        assertThat(diags.get(0).getSeverity()).isEqualTo(DiagnosticSeverity.Error);
    }

    @Test
    void nodeIdTypeName_knownNodeType_producesNoError() {
        var file = file("""
            type Query {
                x(id: ID @nodeId(typeName: "FilmNode")): Int
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).isEmpty();
    }

    @Test
    void nodeIdTypeName_polymorphicContainer_producesNoError() {
        // The keyset the diagnostic reads is the node declarations plus the containers with at least
        // one table-bound node-type member, so the value a @service slot may write to take the id of
        // any implementation carries no squiggle. Without this the editor would refuse every
        // polymorphic slot in a consumer's schema while the build accepted it. The sibling case
        // below is this one's control: a container with no node members draws the diagnostic, so
        // the silence here is the keyset admitting the container rather than a store that answered
        // nothing. Occupant's members, Film and Actor, are both node types over their tables.
        var file = file("""
            type Query {
                x(id: ID @nodeId(typeName: "Occupant")): Int
            }
            """);

        var diags = compute(file, POLYMORPHIC_IDS);

        assertThat(diags).isEmpty();
    }

    @Test
    void nodeIdTypeName_containerWithNoNodeMembers_stillFlagsTheReference() {
        // The other half of the same widening: a container is a legal value because of what its
        // members are, so one whose members are node types over nothing is refused exactly as an
        // undeclared type is. The two flags on the membership relation decide it, and this case is
        // what keeps the arm from admitting every interface and union in the document. FilmReferrer's
        // members, Inventory and Content, are bound to tables and are not node types, in a graph that
        // does declare one.
        var file = file("""
            type Query {
                x(id: ID @nodeId(typeName: "FilmReferrer")): Int
            }
            """);

        var diags = compute(file, KEYS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("FilmReferrer").contains("@node");
        assertThat(diags.get(0).getSeverity()).isEqualTo(DiagnosticSeverity.Error);
    }

    @Test
    void nodeIdTypeName_graphDeclaringNoNodeType_stillFlagsTheReference() {
        // A graph whose SDL declares no @node type is not a graph nobody has built: capture writes
        // every @node it sees, so no rows means the schema declares none and the build will reject
        // this reference. The projection could not tell those apart and deferred on both.
        var file = file("""
            type Query {
                x(id: ID @nodeId(typeName: "Missing")): Int
            }
            """);

        var diags = compute(file, PARTICIPANTS);

        assertThat(diags).hasSize(1);
        assertThat(diags.get(0).getMessage()).contains("Missing").contains("@node");
    }

    private static FileSnapshot file(String source) {
        return WorkspaceFileTestSupport.snapshot(source);
    }

    /**
     * Test-only forwarder that omits the URI and validator report, over {@code path}'s graph. Every
     * test in this class exercises the SDL-only directive walks; the validator slice is covered by
     * {@link ValidatorDiagnosticsTest}. Threading an empty URI and an empty validation report
     * here keeps the call sites focused on the directive arm under test without committing
     * production callers to a backward-compat overload.
     */
    private static List<org.eclipse.lsp4j.Diagnostic> compute(FileSnapshot file, String path) {
        return FACTS.read(path, graph ->
            Diagnostics.compute(BundledVocabulary.get(FACTS), "", file, Optional.of(graph.handle())));
    }

    /** The same walk with no store at all, which is what a session before its first build sees. */
    private static List<org.eclipse.lsp4j.Diagnostic> computeWithoutStore(FileSnapshot file) {
        return Diagnostics.compute(BundledVocabulary.get(FACTS), "", file);
    }

    /**
     * The walk over a graph captured with the catalog and no classpath at all: the state before a
     * consumer's first compile, when the class census holds nothing. No fact document is read over
     * an empty classpath, so this one graph is captured inline.
     */
    private static List<org.eclipse.lsp4j.Diagnostic> computeWithoutClasspath(FileSnapshot file) {
        return compute(file, "scenarios/no-classpath");
    }

    /** The record a producer grounds {@code FilmCard} on, whose components the class-backed cases resolve against. */
    private static final String RECORD = "no.sikt.graphitron.rewrite.test.backing.TitleRecord";

}
