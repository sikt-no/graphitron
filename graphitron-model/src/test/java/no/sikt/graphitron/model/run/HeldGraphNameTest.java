package no.sikt.graphitron.model.run;

import no.sikt.graphitron.model.schema.input.SchemaRecipe;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_TYPE_DECLARATION_ENTRY;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Two directories whose graphs have one name, captured into one store: the second replaces the
 * first where the caller says nothing, and is refused with the first untouched where it says so.
 *
 * <p>Two captures of one name are the subject, which the shared graphs of a fact document cannot
 * be, so this opens a store of its own.
 */
class HeldGraphNameTest {

    @Test
    void theNameIsTakenOverUnlessTheCallerRefusesIt(@TempDir Path tmp) throws IOException {
        Path first = project(tmp.resolve("first"), "type First { a: String }\n");
        Path second = project(tmp.resolve("second"), "type Second { a: String }\n");

        try (var store = GraphitronStore.inMemory()) {
            var dsl = store.dsl();
            capture(dsl, first, HeldGraphName.REFUSE);
            assertThat(types(dsl)).as("a name nobody holds").containsExactly("First");

            assertThatThrownBy(() -> capture(dsl, second, HeldGraphName.REFUSE))
                .isInstanceOf(GraphNameHeldException.class)
                .hasMessageContainingAll("'shared'", first.toString(), second.toString());
            assertThat(types(dsl)).as("the refused capture wrote nothing").containsExactly("First");
            assertThat(baseDir(dsl)).isEqualTo(first.toString());

            Files.writeString(first.resolve("schema.graphqls"), "type Again { a: String }\n");
            capture(dsl, first, HeldGraphName.REFUSE);
            assertThat(types(dsl)).as("the holder's own recapture").containsExactly("Again");

            capture(dsl, second, HeldGraphName.TAKE_OVER);
            assertThat(types(dsl)).containsExactly("Second");
            assertThat(baseDir(dsl)).isEqualTo(second.toString());
        }
    }

    private static Path project(Path directory, String schema) throws IOException {
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("schema.graphqls"), schema);
        return directory;
    }

    private static void capture(DSLContext dsl, Path directory, HeldGraphName held) {
        var config = SubjectConfig.of(new SchemaRecipe(directory.resolve("pom.xml"),
            List.of(SchemaRecipe.Binding.pattern("*.graphqls")), List.of("graphqls")), null);
        ModelCapture.capture(dsl, new GraphIdentity("shared", directory), config, List.of(), null,
            LocalDateTime.now(), null, held);
    }

    private static List<String> types(DSLContext dsl) {
        var t = GRAPHQL_AST_TYPE_DECLARATION_ENTRY;
        return dsl.selectDistinct(t.NAME).from(t)
            .where(t.GRAPH_NAME.eq("shared")).and(t.NAME.in("First", "Second", "Again")).fetch(t.NAME);
    }

    private static String baseDir(DSLContext dsl) {
        return dsl.select(STORE_GRAPH.BASE_DIR).from(STORE_GRAPH)
            .where(STORE_GRAPH.GRAPH_NAME.eq("shared")).fetchOne(STORE_GRAPH.BASE_DIR);
    }
}
