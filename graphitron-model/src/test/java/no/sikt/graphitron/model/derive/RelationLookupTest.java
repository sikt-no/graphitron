package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.test.ScratchSchema;
import no.sikt.graphitron.model.test.StageRuleFiles;
import no.sikt.graphitron.model.test.StageRuleFiles.RuleFile;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What {@link RelationLookup} answers, over the store's own schema and rule files, by readers that
 * are known rather than by full lists, which every new rule would change. One store serves every
 * case, since an answer leaves the schema as it found it.
 */
@DisplayName("who writes and who reads a relation, or a column of it")
class RelationLookupTest {

    private static final String BINDINGS =
        "graphitron-model/src/main/resources/no/sikt/graphitron/model/graphitron/occurrence-bindings/";

    /** This module alone: the others may be compiling beside this test. */
    private static final List<Path> THIS_MODULE = List.of(Path.of("").toAbsolutePath());

    private static ScratchSchema schema;
    private static List<RuleFile> files;

    @BeforeAll
    static void openStore() {
        schema = ScratchSchema.open();
        files = StageRuleFiles.all();
        schema.define("CREATE TABLE asked (a INT PRIMARY KEY, b INT, c INT GENERATED ALWAYS AS (b + 1), CHECK (b > 0))");
        schema.define("CREATE TABLE referring (a INT REFERENCES asked (a))");
        schema.define("CREATE VIEW upon_it AS SELECT a, b AS renamed FROM asked");
        schema.define("CREATE VIEW upon_that AS SELECT renamed FROM upon_it");
        schema.define("CREATE VIEW not_the_column AS SELECT a FROM upon_it");
    }

    @AfterAll
    static void closeStore() {
        schema.close();
    }

    @Test
    @DisplayName("a column's readers are the rules that read it, not every rule reading its relation")
    void aColumnsReaders() {
        String reading = BINDINGS + "graphitron_occurrence_binding_table_rule.sql";
        var column = ask("graphitron_occurrence_binding.kind");
        var relation = ask("graphitron_occurrence_binding");

        assertThat(column.readers()).contains(reading);
        assertThat(relation.readers()).contains(reading).containsAll(column.readers())
            .hasSizeGreaterThan(column.readers().size() + column.possible().size());
        assertThat(column.broken()).isEmpty();
    }

    @Test
    @DisplayName("a rule spelling the column unqualified in a subquery is possible, since it prepares without it")
    void aBareColumnIsPossible() {
        assertThat(ask("code_graph_classpath.classpath_id").possible())
            .anyMatch(path -> path.endsWith("/graphitron_session_handle_rule.sql"));
    }

    @Test
    @DisplayName("a rule reading the relation, and the column only through a view, is no reader of the column")
    void aViewBetweenIsNotTheRelation() {
        var made = List.of(
            rule("direct", "SELECT t.b FROM asked t"),
            rule("through_a_view", "SELECT t.a, v.renamed FROM asked t JOIN upon_it v ON v.a = t.a"));

        var answer = RelationLookup.ask(schema.dsl(), "asked.b", THIS_MODULE, made);

        assertThat(answer.readers()).containsExactlyInAnyOrder("view upon_it", path("direct"));
        assertThat(answer.possible()).isEmpty();
        assertThat(RelationLookup.ask(schema.dsl(), "asked", THIS_MODULE, made).readers())
            .containsExactlyInAnyOrder("view upon_it", path("direct"), path("through_a_view"));
    }

    @Test
    @DisplayName("a view's column is answered for as a table's is")
    void aViewsColumn() {
        var answer = RelationLookup.ask(schema.dsl(), "upon_it.renamed", THIS_MODULE,
            List.of(rule("reads_the_view", "SELECT renamed FROM upon_it")));

        assertThat(answer.readers()).containsExactlyInAnyOrder("view upon_that", path("reads_the_view"));
        assertThat(answer.writers()).anyMatch(line -> line.startsWith("a view"));
    }

    @Test
    @DisplayName("a rule that does not prepare as it stands is broken, and no reader")
    void aBrokenRuleIsNamed() {
        var answer = RelationLookup.ask(schema.dsl(), "asked.b", THIS_MODULE,
            List.of(rule("broken", "SELECT b, misspelt FROM asked")));

        assertThat(answer.broken()).containsExactly(path("broken"));
        assertThat(answer.text()).contains("Broken", path("broken"), "Not seen: ");
        assertThat(answer.readers()).containsExactly("view upon_it");
    }

    @Test
    @DisplayName("the keys, checks and generated columns using the name are found")
    void whatReferencesIt() {
        assertThat(ask("asked.b").references()).hasSize(2).contains("generated column c")
            .anyMatch(line -> line.startsWith("check of asked"));
        assertThat(ask("asked.a").references()).containsExactlyInAnyOrder(
            "primary key of asked (a)", "foreign key of referring (a) to asked");
        assertThat(ask("asked").references()).containsExactly("foreign key of referring (a) to asked");
    }

    @Test
    @DisplayName("the classes naming a relation and a column are found, a record's accessor among them")
    void theClassesThatNameIt() {
        assertThat(ask("store_graph_progress").classes().get("graphitron-model"))
            .contains("no.sikt.graphitron.model.sink.Progress", "no.sikt.graphitron.model.boot.StoreReader")
            .noneMatch(name -> name.startsWith("no.sikt.graphitron.model.tables"));
        assertThat(ask("store_graph_progress.time_spent_ms").classes().getOrDefault("graphitron-model", Set.of()))
            .doesNotContain("no.sikt.graphitron.model.sink.Progress");
        assertThat(ask("store_graph_progress.finished").classes().get("graphitron-model"))
            .contains("no.sikt.graphitron.model.sink.Progress");
    }

    @Test
    @DisplayName("a module not compiled, or changed since, is named")
    void aModuleTheClassesCannotSpeakFor(@TempDir Path root) throws IOException {
        Path uncompiled = Files.createDirectories(root.resolve("uncompiled/src/main/java")).resolve("../../..").normalize();
        Path changed = root.resolve("changed");
        Files.createDirectories(changed.resolve("target/classes"));
        Files.createDirectories(changed.resolve("src/main/java"));
        String self = RelationLookup.class.getName().replace('.', '/') + ".class";
        try (var in = RelationLookup.class.getClassLoader().getResourceAsStream(self)) {
            Files.copy(in, changed.resolve("target/classes/A.class"));
        }
        var source = Files.writeString(changed.resolve("src/main/java/A.java"), "class A {}");
        Files.setLastModifiedTime(source, FileTime.fromMillis(Long.MAX_VALUE / 1_000_000));

        assertThat(RelationLookup.ask(schema.dsl(), "asked", List.of(changed, uncompiled), List.of()).unread())
            .hasSize(2)
            .anyMatch(line -> line.startsWith("uncompiled is not compiled"))
            .anyMatch(line -> line.startsWith("changed has changed"));
    }

    @Test
    @DisplayName("the stages writing it are named with their classes, and the owner where no stage writes it")
    void whoWritesIt() {
        assertThat(ask("graphitron_occurrence_binding").writers())
            .anyMatch(line -> line.startsWith("stage graphitron/occurrence-bindings (" + OccurrenceBindings.class.getName()));
        assertThat(ask("sql_column").writers())
            .anyMatch(line -> line.startsWith("owner jooq ("))
            .noneMatch(line -> line.startsWith("stage "))
            .anyMatch(line -> line.startsWith("the owner's own capture may write it"));
        assertThat(ask("meta_stage").writers()).contains("filled by graphitron-model.sql itself");
    }

    @Test
    @DisplayName("a name the store does not hold is refused with those that contain it")
    void anUnknownNameIsRefused() {
        assertThatThrownBy(() -> ask("occurrence_binding")).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("no relation occurrence_binding").hasMessageContaining("graphitron_occurrence_binding_member");
        assertThatThrownBy(() -> ask("store_graph_progress.started")).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("no column store_graph_progress.started").hasMessageContaining("last_started");
    }

    @Test
    @DisplayName("an answer leaves every schema, and the session's current one, as they were")
    void theSchemaIsLeftAsItWas() {
        var before = declared();
        ask("graphitron_occurrence_binding.kind");
        ask("upon_it.renamed");
        assertThat(declared()).isEqualTo(before);
    }

    private static List<String> declared() {
        return schema.dsl().resultQuery("""
            SELECT CURRENT_SCHEMA || ' ' || table_schema || '.' || table_name || '.' || column_name || ' '
                || data_type || ' ' || COALESCE(remarks, '')
            FROM information_schema.columns ORDER BY table_schema, table_name, ordinal_position
            """).fetchInto(String.class);
    }

    private static RelationLookup.Answer ask(String name) {
        return RelationLookup.ask(schema.dsl(), name, THIS_MODULE, files);
    }

    private static RuleFile rule(String name, String text) {
        return new RuleFile("made", "up", name, text);
    }

    private static String path(String rule) {
        return "graphitron-model/src/main/resources/no/sikt/graphitron/model/made/up/" + rule + ".sql";
    }
}
