package no.sikt.graphitron.lsp;

import io.github.treesitter.jtreesitter.Point;
import no.sikt.graphitron.lsp.references.BindingReferences;
import no.sikt.graphitron.lsp.state.FileSnapshot;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.Location;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Find-references from inside a directive argument: the cursor names a table, column, class, method
 * or foreign key, and the answer is every coordinate in the captured schema binding the same thing.
 *
 * <p>The population is the store's, so the schema that matters is the captured one rather than the
 * buffer the cursor sits in. The buffer here is a fact document's own rendered file, opened under
 * the name the store holds it by, as a dev session opens a file its last build captured; where a
 * case needs a spelling the document does not hold, the buffer is that file with one edit, which
 * the capture does not see. Every expectation is a line of the rendered file, found by its text.
 *
 * <p>Reads {@code scenarios/field-key-row} for the tables, classes, methods and keys, and
 * {@code defects/field-target-column}, whose {@code graphitron_occurrence_column} claim states the
 * fields reading film's title, for the column.
 */
class BindingReferencesTest {

    private static final String KEY_ROW = StoreFixture.CENSUS;
    private static final String TARGET_COLUMN = "defects/field-target-column";

    private static final String SVC_FQN = "no.sikt.graphitron.rewrite.test.services.FilmService";
    private static final String LANGUAGE_KEY = "film_language_id_fkey";
    private static final String CATEGORY_KEY = "category_parent_category_id_fkey";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * Both types bound to the table answer, the cursor's own among them, and a type bound to another
     * does not.
     */
    @Test
    void everyTypeBoundToTheSameTableIsListed() {
        var doc = RenderedDocument.of(FACTS, KEY_ROW);
        int film = doc.lineOf("type Film @table");

        var uses = referencesTo(doc, doc.text(), film, "\"film\"");

        assertThat(uses).extracting(BindingReferencesTest::line)
            .as("Film and FilmNode, never Language")
            .containsExactly(film, doc.lineOf("type FilmNode implements Node @table"));
    }

    /**
     * A differently cased spelling of the same table finds the same sites. The match is on the
     * table a spelling resolves to rather than on the string, and the resolution is the census
     * reader's, the same one the jump and the completions use.
     */
    @Test
    void aDifferentlyCasedSpellingOfTheSameTableFindsTheSameSites() {
        var doc = RenderedDocument.of(FACTS, KEY_ROW);
        int film = doc.lineOf("type Film @table");

        var plain = referencesTo(doc, doc.text(), film, "\"film\"");
        var shouted = referencesTo(doc, doc.edited(film, "\"film\"", "\"FILM\""), film, "\"FILM\"");

        assertThat(shouted).isNotEmpty().isEqualTo(plain);
    }

    /**
     * The explicit binding and the field whose own name matches the column are both uses. The
     * generator reads them the same way, so an author asking what maps to this column gets both.
     */
    @Test
    void anImplicitNameMatchCountsAsABindingOfTheColumn() {
        var doc = RenderedDocument.of(FACTS, TARGET_COLUMN);
        int name = doc.lineOf("name: String @field(name: \"TITLE\")");

        var uses = referencesTo(doc, doc.text(), name, "\"TITLE\"");

        assertThat(uses).extracting(BindingReferencesTest::line)
            .as("Film.title matching by name, Film.name's @field binding, and Details.title read on film")
            .containsExactly(doc.lineAfter("type Film @table", "title: String"), name,
                doc.lineAfter("type Details", "title: String"));
    }

    @Test
    void everyCoordinateNamingTheClassIsListed() {
        var doc = RenderedDocument.of(FACTS, KEY_ROW);
        int titleUppercase = doc.lineOf("titleUppercase: String @service");

        var uses = referencesTo(doc, doc.text(), titleUppercase, SVC_FQN);

        assertThat(uses).extracting(BindingReferencesTest::line)
            .as("every @service site names the class, whichever method it calls")
            .containsExactly(titleUppercase,
                doc.lineAfter("type Film @table", "languageByService: Language @service"),
                doc.lineAfter("type Film @table", "castMembers: [FilmActor!]! @service"),
                doc.lineAfter("type FilmNode", "languageByService: Language @service"),
                doc.lineAfter("type FilmNode", "castMembers: [FilmActor!]! @service"));
    }

    /** The method narrows the class population to the sites that call this one. */
    @Test
    void theMethodNarrowsTheClassPopulation() {
        var doc = RenderedDocument.of(FACTS, KEY_ROW);
        int castMembers = doc.lineAfter("type Film @table", "castMembers: [FilmActor!]! @service");

        var uses = referencesTo(doc, doc.text(), castMembers, "\"castMembersByFilm\"");

        assertThat(uses).extracting(BindingReferencesTest::line)
            .as("only the sites calling castMembersByFilm, not those calling languageByService")
            .containsExactly(castMembers,
                doc.lineAfter("type FilmNode", "castMembers: [FilmActor!]! @service"));
    }

    /** A path hop is located at the name it wrote, not at the application holding the path. */
    @Test
    void aPathHopKeyedOnTheConstraintIsListed() {
        var doc = RenderedDocument.of(FACTS, KEY_ROW);
        int languageSplit = doc.lineOf("languageSplit: Language @splitQuery");
        var hops = List.of(languageSplit,
            doc.lineAfter("type Language @table", "films: [Film!]! @splitQuery"),
            doc.lineAfter("type FilmBoxDetails", LANGUAGE_KEY),
            doc.lineAfter("type FilmSplitDetails", LANGUAGE_KEY),
            doc.lineAfter("type FilmDetailsCarrier", LANGUAGE_KEY));

        var uses = referencesTo(doc, doc.text(), languageSplit, LANGUAGE_KEY);

        assertThat(uses).extracting(BindingReferencesTest::line)
            .containsExactlyElementsOf(hops.stream().sorted().toList());
        assertThat(uses).extracting(BindingReferencesTest::character)
            .as("the key's own string, not the @reference")
            .containsExactlyElementsOf(hops.stream().sorted()
                .map(line -> doc.column(line, "\"" + LANGUAGE_KEY + "\"")).toList());
    }

    /**
     * Each step naming a table is a use of its own, at the line it was written: a step several lines
     * into its path is listed where the author wrote it, never at the {@code @reference} holding it.
     * A path naming one key at two steps is two uses, each on its own line.
     */
    @Test
    void eachStepNamingTheTableIsListedWhereItWasWritten() {
        var doc = RenderedDocument.of(FACTS, KEY_ROW);
        int actor = doc.lineOf("type Actor @table");
        int actors = doc.lineOf("actors: [Actor!]! @splitQuery");
        String conditionedStep = "method: \"filmToFilmActor\"}}, {table: \"actor\"}";
        int conditioned = doc.lineAfter("type Film @table", conditionedStep);
        int handedConditioned = doc.lineAfter("type FilmDetailsCarrier", conditionedStep);

        var uses = referencesTo(doc, doc.text(), actor, "\"actor\"");

        assertThat(uses).extracting(BindingReferencesTest::line)
            .as("Film.actors' step, Film.conditionedActors' step on its path's third line, the @table,"
                + " and the handed twin FilmDetailsCarrier.conditionedActors' step, never the @reference on "
                + doc.lineAfter("type Film @table", "conditionedActors: [Actor!]!"))
            .containsExactly(actors, conditioned, actor, handedConditioned);
        assertThat(uses).filteredOn(use -> line(use) != actor)
            .extracting(BindingReferencesTest::character)
            .as("each step at its own string")
            .containsExactly(doc.column(actors, "\"actor\""), doc.column(conditioned, "\"actor\""),
                doc.column(handedConditioned, "\"actor\""));

        int parent = doc.lineOf(" parent: Category @splitQuery");
        int grandparent = doc.lineOf("grandparent: Category @splitQuery");
        int handedParent = doc.lineAfter("type CategoryCarrier", " parent: Category");
        int handedChildren = doc.lineAfter("type CategoryCarrier", " children: [Category!]!");
        var keyed = referencesTo(doc, doc.text(), parent, CATEGORY_KEY);

        assertThat(keyed).extracting(BindingReferencesTest::line)
            .as("parent, children, both steps of grandparent, and the handed CategoryCarrier's parent"
                + " and children")
            .containsExactly(parent, doc.lineOf("children: [Category!]! @splitQuery"), grandparent,
                grandparent + 1, handedParent, handedChildren);
        assertThat(keyed).filteredOn(use -> line(use) == grandparent + 1)
            .extracting(BindingReferencesTest::character)
            .containsExactly(doc.column(grandparent + 1, "\"" + CATEGORY_KEY + "\""));
    }

    /**
     * A name the census does not hold is not a target, so the answer is empty rather than every site
     * that happens to spell something similar.
     */
    @Test
    void anUnknownTableIsNotASubject() {
        var doc = RenderedDocument.of(FACTS, KEY_ROW);
        int film = doc.lineOf("type Film @table");

        assertThat(referencesTo(doc, doc.edited(film, "\"film\"", "\"MISSING\""), film, "MISSING"))
            .isEmpty();
    }

    /**
     * A cursor outside any directive argument is not this arm's, and it says so with an empty list
     * rather than answering from the enclosing type.
     */
    @Test
    void aCursorOutsideADirectiveIsNotThisArms() {
        var doc = RenderedDocument.of(FACTS, KEY_ROW);

        assertThat(referencesTo(doc, doc.text(), doc.lineOf("type Film @table"), "Film"))
            .isEmpty();
    }

    private static int line(Location use) {
        return use.getRange().getStart().getLine();
    }

    private static int character(Location use) {
        return use.getRange().getStart().getCharacter();
    }

    private static List<Location> referencesTo(RenderedDocument doc, String buffer, int line, String token) {
        var file = WorkspaceFileTestSupport.snapshot(buffer);
        List<Location> uses = FACTS.read(doc.path(), graph -> BindingReferences.compute(
            BundledVocabulary.get(FACTS), file, graph.handle(), pointAt(file, line, token), false));
        assertThat(uses)
            .as("every site is in the document's rendered file")
            .allSatisfy(use -> assertThat(use.getUri()).isEqualTo(doc.uri()));
        return uses;
    }

    private static Point pointAt(FileSnapshot file, int line, String token) {
        String source = new String(file.source(), StandardCharsets.UTF_8);
        var lines = source.split("\n", -1);
        int col = lines[line].indexOf(token);
        if (col < 0) {
            throw new AssertionError("token '" + token + "' not on line " + line + ": " + lines[line]);
        }
        return new Point(line, col + Math.max(1, token.length() / 2));
    }
}
