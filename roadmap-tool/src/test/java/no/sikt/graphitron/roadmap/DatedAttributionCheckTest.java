package no.sikt.graphitron.roadmap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pins the dated-attribution contract: each shape of an attribution is a finding in each habitat,
 * a role statement, the guidance review mark, a Java string literal and the history are not, a
 * file's count is held to its ceiling from both sides, and a habitat that yields nothing fails.
 */
class DatedAttributionCheckTest {

    @TempDir
    Path root;

    /** A root reaching every habitat with one clean file each, so only what a case adds is found. */
    private void cleanTree() throws IOException {
        write("CLAUDE.md", "Alf and Filip decide.\n");
        write(".claude/agents/architect.md", "Cite the page.\n");
        write(".claude/skills/build/SKILL.md", "Build it.\n");
        write("docs/architecture/page.adoc", "= Page\n\nA rule.\n");
        write("module/src/main/java/A.java", "class A {}\n");
    }

    private void write(String path, String content) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private List<String> found() throws IOException {
        return DatedAttributionCheck.scan(root).findings().stream()
            .map(f -> f.file() + ":" + f.line())
            .toList();
    }

    @Test
    void eachShapeIsAFindingOnAPage() throws IOException {
        cleanTree();
        write("docs/architecture/page.adoc", String.join("\n",
            "A rule (Alf, 2026-11-14).",
            "Another (ruled by Filip).",
            "A third (ruled 2026-11-10).",
            "Replacing the 2026-11-23 ruling.",
            "Alf: \"It seems so.\"",
            ""));

        assertThat(found()).containsExactly(
            "docs/architecture/page.adoc:1", "docs/architecture/page.adoc:2",
            "docs/architecture/page.adoc:3", "docs/architecture/page.adoc:4",
            "docs/architecture/page.adoc:5");
    }

    @Test
    void anAttributionWrappedAcrossLinesIsFoundAtItsFirstLine() throws IOException {
        cleanTree();
        write("docs/architecture/page.adoc", "= Page\n\nA rule holds (Alf,\n2026-11-14).\n");

        assertThat(found()).containsExactly("docs/architecture/page.adoc:3");
    }

    @Test
    void aRoleStatementAndANameInAnotherSentenceFromTheDateAreNot() throws IOException {
        cleanTree();
        write("docs/architecture/page.adoc",
            "Alf and Filip decide. The format is 2026-11-14 in ISO form.\n");

        assertThat(found()).isEmpty();
    }

    @Test
    void theGuidanceReviewMarkIsADataFormat() throws IOException {
        cleanTree();
        write("module/src/main/resources/defects/CODE.adoc", "// reviewed: Alf 2026-11-19\nThe guidance.\n");
        write("module/src/main/resources/schema.sql",
            "COMMENT ON COLUMN t.c IS 'as the first line marks it (// reviewed: Alf 2026-11-19), stripped';\n");

        assertThat(found()).isEmpty();
    }

    @Test
    void javaIsScannedInItsCommentsOnly() throws IOException {
        cleanTree();
        write("module/src/test/java/T.java", String.join("\n",
            "/** A rule (Alf, 2026-11-14). */",
            "class T {",
            "    String s = \"(Alf, 2026-11-14)\";",
            "    String b = \"\"\"",
            "        (Filip, 2026-11-20)",
            "        \"\"\";",
            "    // and (Filip, 2026-11-20)",
            "}",
            ""));

        assertThat(found()).containsExactly("module/src/test/java/T.java:1", "module/src/test/java/T.java:7");
    }

    @Test
    void theDdlIsScannedInItsCommentsAndStringsAlike() throws IOException {
        cleanTree();
        write("module/src/main/resources/schema.sql",
            "-- a rule (Alf, 2026-11-14)\nCOMMENT ON TABLE t IS 'a rule (Filip, 2026-11-20)';\n");

        assertThat(found()).containsExactly(
            "module/src/main/resources/schema.sql:1", "module/src/main/resources/schema.sql:2");
    }

    @Test
    void theHistoryAndOtherWorktreesAreNotScanned() throws IOException {
        cleanTree();
        write("roadmap/item.md", "Alf, 2026-11-14: \"a ruling\"\n");
        write(".claude/worktrees/x/docs/page.adoc", "(Alf, 2026-11-14)\n");

        assertThat(found()).isEmpty();
    }

    @Test
    void aFileIsHeldToItsCeilingFromBothSides() throws IOException {
        cleanTree();
        write("docs/architecture/page.adoc", "(Alf, 2026-11-14) and (Filip, 2026-11-20).\n");
        var result = DatedAttributionCheck.scan(root);

        assertThat(DatedAttributionCheck.compare(result, Map.of("docs/architecture/page.adoc", 2))).isEmpty();
        assertThat(DatedAttributionCheck.compare(result, Map.of("docs/architecture/page.adoc", 1)))
            .first().asString().contains("against a ceiling of 1");
        assertThat(DatedAttributionCheck.compare(result, Map.of("docs/architecture/page.adoc", 3)))
            .singleElement().asString().contains("lower it").contains("2 docs/architecture/page.adoc");
        assertThat(DatedAttributionCheck.compare(result,
                Map.of("docs/architecture/page.adoc", 2, "docs/architecture/gone.adoc", 1)))
            .singleElement().asString().contains("remove its line");
    }

    @Test
    void aFindingWithNoCeilingFailsTheRun() throws IOException {
        cleanTree();
        write("docs/architecture/page.adoc", "(Alf, 2026-11-14)\n");

        assertThatThrownBy(() -> DatedAttributionCheck.run(List.of(root.toString())))
            .isInstanceOf(BuildFailure.class);
    }

    @Test
    void aCleanTreePasses() throws IOException {
        cleanTree();

        assertThat(DatedAttributionCheck.run(List.of(root.toString()))).isZero();
    }

    @Test
    void aHabitatYieldingNoFileFails() throws IOException {
        cleanTree();
        Files.delete(root.resolve(".claude/agents/architect.md"));

        assertThat(DatedAttributionCheck.scan(root).empty()).containsExactly(".claude/agents");
        assertThatThrownBy(() -> DatedAttributionCheck.run(List.of(root.toString())))
            .isInstanceOf(BuildFailure.class);
    }
}
