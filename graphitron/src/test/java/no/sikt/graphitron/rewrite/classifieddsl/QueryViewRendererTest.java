package no.sikt.graphitron.rewrite.classifieddsl;

import no.sikt.graphitron.model.test.FactDocuments;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A check for {@link QueryViewRenderer}: a query selects a closure of a fixture read over the scenario
 * engine's directive declarations and the anchor layout, and the renderer regenerates real SDL for it, pruned to the selected fields
 * (job 3) with the prelude's own directives stripped (job 2) but real Graphitron directives retained.
 *
 * <p>Two closure expansions are exercised below: the input-object closure from a kept field's
 * arguments, and fragment selection (inline {@code ... on Type} and a bare top-level
 * {@code fragment on Type}) for the polymorphic and type-display cases. Leaf vocabulary (scalars,
 * enums) is referenced by name but never expanded.
 */
@PipelineTier
class QueryViewRendererTest {

    private static final QueryViewRenderer.Prelude FACTS =
        QueryViewRenderer.Prelude.of(FactDocuments.prelude());

    /** A fixture rendered as a document pulling in the anchor layout's query root, which it extends. */
    private static String render(String fixture, String selection) {
        return QueryViewRenderer.render(FACTS,
            FactDocuments.buildingBlocks().get("layouts/anchor").sdl() + "\n" + fixture, selection);
    }

    private static final String FIXTURE = """
        extend type Query {
          film: Film
          actor: Actor
        }

        type Film @table(name: "film") {
          title: String
          releaseYear: Int @field(name: "release_year")
        }

        type Actor @table(name: "actor") {
          firstName: String @field(name: "first_name")
        }

        extend schema @assertContains(relation: "graphitron_tabletype", rows: \"""
          type_name, table_name
          Film,      film
          \""")
        """;

    @Test
    void rendersSelectedFieldsWithThePreludesDirectivesStripped() {
        String out = render(FIXTURE, "{ film { releaseYear } }");

        // Job 1 (import what's relevant): the selected closure (Query entry + Film) is rendered, and a
        // real Graphitron type directive (@table) survives.
        assertThat(out).contains("type Query");
        assertThat(out).contains("type Film");
        assertThat(out).contains("releaseYear");
        assertThat(out).contains("@table");

        // Job 2 (strip the prelude's directives): the fact document's assertion never prints, but a
        // real Graphitron directive on a rendered field (@field) survives regeneration.
        assertThat(out).doesNotContain("assertContains");
        assertThat(out).contains("@field");

        // Job 3 (bound the snippet): a sibling field of a rendered type (Film.title) is pruned to the
        // selection, the unselected root field (Query.actor) is dropped, and a sibling type the query
        // never reached (Actor) is not dragged in.
        assertThat(out).doesNotContain("title");
        assertThat(out).doesNotContain("actor");
        assertThat(out).doesNotContain("type Actor");
    }

    @Test
    void mutationInputObjectIsExpandedFromTheFieldArgument() {
        String out = render("""
            type Film @table(name: "film") { title: String }
            input FilmInput { title: String }
            type Mutation {
              createFilm(in: FilmInput!): Film @mutation(typeName: INSERT)
            }
            """, "mutation { createFilm { title } }");

        assertThat(out)
            .as("the @mutation field renders with its real directive and input argument")
            .contains("createFilm(in: FilmInput!): Film")
            .contains("@mutation(typeName: INSERT)");
        assertThat(out)
            .as("the input object reached from the argument is emitted in full")
            .contains("input FilmInput");
    }

    @Test
    void everyInputObjectFromAMutationsArgumentsRenders() {
        String out = render("""
            interface Node { id: ID! }
            type Film implements Node @table(name: "film") @node { id: ID! @nodeId title: String }
            type FilmPayload { film: Film }
            input FilmKeyInput { filmId: Int! @field(name: "film_id") }
            input FilmUpdateInput { filmId: Int! @field(name: "film_id") title: String }
            input FilmTitleInput { title: String @field(name: "title") }
            input FilmCreateInput { title: String }
            type Mutation {
              updateFilm(in: FilmUpdateInput!): Film @mutation(typeName: UPDATE)
              deleteFilm(in: FilmKeyInput!): ID @mutation(typeName: DELETE, table: "film")
              deleteFilmsBroadcast(in: FilmTitleInput!): ID
                @mutation(typeName: DELETE, multiRow: true, table: "film")
              createFilmPayload(in: FilmCreateInput!): FilmPayload @mutation(typeName: INSERT, table: "film")
            }
            """, "mutation { updateFilm { title } deleteFilm createFilmPayload { film { title } } }");

        assertThat(out)
            .as("each selected mutation pulls in exactly its own argument's input object")
            .contains("input FilmUpdateInput")
            .contains("input FilmKeyInput")
            .contains("input FilmCreateInput")
            .contains("filmId: Int!");
        assertThat(out)
            .as("an input object no selected mutation references is not dragged in")
            .doesNotContain("FilmTitleInput");
    }

    @Test
    void unionRendersThroughInlineFragments() {
        String out = render("""
            type Film @table(name: "film") { title: String }
            type Actor @table(name: "actor") { firstName: String @field(name: "FIRST_NAME") }
            union FilmOrActor = Film | Actor
            type FilmActor @table(name: "film_actor") { related: FilmOrActor }
            extend type Query { filmActor: FilmActor }
            """, "{ filmActor { related { ... on Film { title } ... on Actor { firstName } } } }");

        assertThat(out)
            .as("the union declaration and both fragment-selected members render")
            .contains("union FilmOrActor = Film | Actor")
            .contains("related: FilmOrActor")
            .contains("title: String")
            .contains("firstName: String");
    }

    @Test
    void relayNodeRendersInterfaceAndScalarArgumentWithoutExpandingTheScalar() {
        String out = render("""
            interface Node { id: ID! }
            type Film implements Node @table(name: "film") @node { id: ID! @nodeId title: String }
            extend type Query {
              "Relay's own entry point: one global id at a time."
              node(id: ID!): Node
            }
            """, "{ node(id: \"1\") { ... on Film { id title } } }");

        assertThat(out)
            .as("the polymorphic root, its scalar argument, and the interface declaration render. "
                + "The field and its argument are matched separately because AstPrinter breaks the "
                + "argument list onto its own line once the field carries a description")
            .contains("\"Relay's own entry point: one global id at a time.\"")
            .contains("id: ID!): Node")
            .contains("interface Node")
            .contains("type Film implements Node");
        assertThat(out)
            .as("a scalar argument type is named but not expanded as a definition")
            .doesNotContain("scalar ID");
    }

    @Test
    void topLevelFragmentDisplaysAnOutputTypeNoQueryReaches() {
        String out = render("""
            enum Severity { LOW HIGH }
            type ExtraFieldError @error(handlers: [{handler: GENERIC, className: "java.lang.IllegalArgumentException"}]) {
              path: [String!]!
              message: String!
              severity: Severity!
            }
            type Film @table(name: "film") { title: String }
            input FilmInput { filmId: Int! @field(name: "film_id") title: String @field(name: "title") }
            type SakPayload {
              film: Film
              errors: [ExtraFieldError]
            }
            type Mutation {
              sak(in: FilmInput!): SakPayload @mutation(typeName: UPDATE, table: "film")
            }
            """, "fragment e on ExtraFieldError { path message severity }");

        assertThat(out)
            .as("the @error type renders directly from a fragment on it, real directive kept")
            .contains("type ExtraFieldError @error")
            .contains("path: [String!]!");
        assertThat(out)
            .as("an enum the fixture declares and the excerpt names renders too: a leaf the "
                + "excerpt mentions and never shows is what closure honesty forbids")
            .contains("enum Severity");
    }

    @Test
    void aFieldsOwnDescriptionSurvivesRegeneration() {
        String out = render("""
            extend type Query { film: Film }

            type Film @table(name: "film") {
              "The film's display title."
              title: String
            }
            """, "{ film { title } }");

        assertThat(out)
            .as("a description a document writes on a coordinate reaches the rendered block, which is "
                + "what makes the document the one home for the prose")
            .contains("\"The film's display title.\"")
            .contains("title: String");
    }

    @Test
    void aTypesOwnDescriptionSurvivesRegeneration() {
        String out = render("""
            extend type Query { film: Film }

            "A film in the catalog."
            type Film @table(name: "film") {
              title: String
            }
            """, "{ film { title } }");

        assertThat(out)
            .as("a type description renders on the pruned type, so a document can say what a type is")
            .contains("\"A film in the catalog.\"")
            .contains("type Film @table");
    }

    @Test
    void aFixtureWithoutDescriptionsRendersNone() {
        String out = render(FIXTURE, "{ film { releaseYear } }");

        // The no-regression pin: a fixture that describes nothing renders no description, so no block
        // string appears and no rendered line is a bare SDL description (a leading quoted string). The
        // only quotes in this excerpt are directive argument values (@table(name: "film")), which never
        // start a line.
        assertThat(out).doesNotContain("\"\"\"");
        assertThat(out.lines().map(String::strip))
            .as("no line in a description-free excerpt is a bare SDL description string")
            .noneMatch(line -> line.startsWith("\""));
        assertThat(out)
            .contains("type Film @table")
            .contains("releaseYear: Int @field");
    }

    @Test
    void lookupKeyScalarArgumentRendersWithoutInputExpansion() {
        String out = render("""
            type Customer @table(name: "customer") { firstName: String @field(name: "FIRST_NAME") }
            type Store @table(name: "store") {
              customers(customer_id: ID! @lookupKey): [Customer]! @splitQuery
            }
            extend type Query { store: Store }
            """, "{ store { customers { firstName } } }");

        assertThat(out)
            .as("the @lookupKey scalar argument and @splitQuery field render")
            .contains("customers(customer_id: ID! @lookupKey)")
            .contains("@splitQuery");
        assertThat(out)
            .as("a scalar @lookupKey argument pulls in no input object")
            .doesNotContain("input ");
    }
}
