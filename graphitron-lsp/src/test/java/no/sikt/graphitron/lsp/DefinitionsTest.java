package no.sikt.graphitron.lsp;

import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.lsp.definition.DefinitionTarget;
import no.sikt.graphitron.lsp.definition.Definitions;
import no.sikt.graphitron.lsp.facts.ClasspathMethods;
import no.sikt.graphitron.lsp.hover.Hovers;
import no.sikt.graphitron.lsp.state.FileSnapshot;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.test.FactGraphs;
import org.assertj.core.groups.Tuple;
import org.eclipse.lsp4j.Location;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import io.github.treesitter.jtreesitter.Point;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Goto-definition for known directive arguments: the cursor maps to a {@code Location} on a
 * declaration in the consumer's Java tree.
 *
 * <p>Two families are covered: the jOOQ half ({@code @table} / {@code @field} / {@code @reference})
 * and its fall-throughs (unknown name, unknown table, unknown nested field, source not parsed), and
 * the service half (the class-name / method-name binding directives). Both resolve positions from the
 * fact store's java-source family, joined by the FQNs the census carries.
 *
 * <p>The jumps read {@code scenarios/java-source-declarations}, whose graph names the corpus's and the
 * generated catalog's source roots, so every position is a parse of the real file and every expected
 * line is found in that file rather than written here. The cases that need no parsed source, the
 * fall-throughs and the source-absent arms, read {@code scenarios/field-key-row}, whose graph is
 * captured over the same catalog and corpus and names no source root.
 *
 * <p>One store is this class's own, for two subjects no real file states. The source cadence: a
 * {@code .java} edit moves the doc comment hover renders and the position definition jumps to,
 * together and with no catalog rebuild in between, because one walk writes the family both surfaces
 * read; the refresh after an edit writes {@code java_} rows, which no graph keys. And a source that
 * disagrees with its compiled class about an arity, which is a source edited ahead of its build.
 */
class DefinitionsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** A document whose graph reads the corpus's and the catalog's sources. */
    private static final String PARSED = "scenarios/java-source-declarations";

    /** A document read for its catalog and corpus, with no parsed source beside them. */
    private static final String UNPARSED = StoreFixture.CENSUS;

    /**
     * The store the edited sources are parsed into: the subject of its cases is a source edited
     * apart from its build, and the refresh after an edit writes rows no graph keys.
     */
    @TempDir
    static Path tmp;

    private static StoreFixture edited;

    private static final String SVC_FQN = "no.sikt.graphitron.rewrite.test.services.PriceService";
    /** The service whose source the cadence case edits, which no other case reads. */
    private static final String EDITED_FQN = "no.sikt.graphitron.rewrite.test.services.NamedMemberService";

    private static final JavaSource FILM =
        JavaSource.of(JavaSource.CATALOG, "no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film");
    private static final JavaSource ACTOR =
        JavaSource.of(JavaSource.CATALOG, "no.sikt.graphitron.rewrite.test.jooq.public_.tables.Actor");
    private static final JavaSource LANGUAGE =
        JavaSource.of(JavaSource.CATALOG, "no.sikt.graphitron.rewrite.test.jooq.public_.tables.Language");
    private static final JavaSource KEYS =
        JavaSource.of(JavaSource.CATALOG, "no.sikt.graphitron.rewrite.test.jooq.public_.Keys");
    private static final JavaSource PRICE_SERVICE = JavaSource.of(JavaSource.SERVICES, SVC_FQN);

    /**
     * The one foreign key the {@code @reference(key:)} cases name, in both spellings the resolver
     * accepts: the generated constant and the SQL constraint name it was generated from. Named
     * literally rather than read back, because the point of the second case is that the two are
     * different strings and a reader cannot tell which one a lookup answered otherwise.
     */
    private static final String FK_CONSTANT = "FILM__FILM_LANGUAGE_ID_FKEY";
    private static final String FK_SQL_NAME = "film_language_id_fkey";

    // 0-based lines, as LSP counts them, in the edited store's PriceService written below; line 0
    // is its package declaration.
    private static final int SHIFTED_LINE = 2;
    private static final int PICK_TWO_ARG_LINE = 4;

    @BeforeAll
    static void parseEditedSources() {
        edited = StoreFixture.held().ofClasspath(tmp, ClasspathCorpus.entries());
        // A source ahead of its build: the census carries "shifted" at no arguments and "pick" at
        // none and two, and this source declares "shifted" with one and "pick" with one and two.
        edited.withJavaSource(tmp.resolve("src"), SVC_FQN, """
            public class PriceService {
                public Object shifted(Object a) { return null; }
                public Object pick(Object a) { return null; }
                public Object pick(Object a, Object b) { return null; }
            }
            """);
    }

    @AfterAll
    static void closeStores() {
        edited.close();
    }

    @Test
    void tableDefinitionMapsToTableSourceUri() {
        var file = file("type Film @table(name: \"film\") { title: String }");
        var pos = pointAt(file, 0, "film");

        var loc = compute(file, pos).orElseThrow();
        assertThat(loc.getUri()).endsWith(FILM.relative());
        assertThat(startOf(loc)).isEqualTo(FILM.at("class Film "));
    }

    @Test
    void unknownTableReturnsEmpty() {
        var file = file("type Film @table(name: \"MISSING\") { title: String }");
        var pos = pointAt(file, 0, "MISSING");
        assertThat(unparsed(file, pos)).isEmpty();
    }

    /**
     * Asserted on {@code actor}, which the fixture database declares no comment on, and that is the
     * subject rather than an arbitrary table: at the table grain the database comment wins over the
     * generated class's Javadoc, so on a commented table hover reports the comment and reads nothing
     * the source cadence produced. A commentless table is what leaves the parse as the only thing
     * that can have supplied the text.
     */
    @Test
    void tableHoverReadsTheWalkedGeneratedSource() {
        var file = file("type Actor @table(name: \"actor\") { firstName: String }");
        assertThat(hoverText(file, pointAt(file, 0, "actor")))
            .contains(ACTOR.doc("class Actor "));
    }

    @Test
    void fieldDefinitionMapsToColumnSourcePosition() {
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @field(name: "title")
            }
            """);
        var pos = pointAt(file, 1, "title");

        var loc = compute(file, pos).orElseThrow();
        assertThat(loc.getUri()).endsWith(FILM.relative());
        // The column's own declaration, not the class's.
        assertThat(startOf(loc)).isEqualTo(FILM.at("> TITLE ="));
    }

    @Test
    void referenceKeyMapsToKeysSourceUri() {
        var loc = keyDefinition(FK_CONSTANT).orElseThrow();
        assertThat(loc.getUri()).endsWith(KEYS.relative());
        assertThat(startOf(loc)).isEqualTo(KEYS.at(" " + FK_CONSTANT + " ="));
    }

    @Test
    void referenceKeyResolvesUnderTheSqlConstraintName() {
        // The generator resolves either namespace, and the completion arm offers both, so the jump
        // lands on the same constant whichever one the author wrote.
        var loc = keyDefinition(FK_SQL_NAME).orElseThrow();
        assertThat(loc.getUri()).endsWith(KEYS.relative());
        assertThat(startOf(loc)).isEqualTo(KEYS.at(" " + FK_CONSTANT + " ="));
    }

    @Test
    void referenceTableMapsToTargetTableUri() {
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @reference(path: [{table: "language"}])
            }
            """);
        var pos = pointAt(file, 1, "language");

        var loc = compute(file, pos).orElseThrow();
        assertThat(loc.getUri()).endsWith(LANGUAGE.relative());
    }

    @Test
    void cursorOnDirectiveNameReturnsEmpty() {
        var file = file("type Film @table(name: \"film\") { title: String }");
        // Cursor on the @table directive name token, not on its argument.
        int col = "type Film @t".length();
        assertThat(unparsed(file, new Point(0, col))).isEmpty();
    }

    @Test
    void unknownColumnReturnsEmpty() {
        var file = file("""
            type Film @table(name: "film") {
                title: String @field(name: "MISSING")
            }
            """);
        var pos = pointAt(file, 1, "MISSING");
        assertThat(unparsed(file, pos)).isEmpty();
    }

    @Test
    void tableKnownButSourceNotParsedProducesEmpty() {
        // A known table whose generated source no walk has parsed: the jOOQ half lands on the
        // SourceAbsent arm (a non-jump), the same way the service half does, rather than
        // synthesising a file-head jump.
        var file = file("type Film @table(name: \"film\") { title: String }");
        var pos = pointAt(file, 0, "film");
        assertThat(unparsed(file, pos)).isEmpty();
    }

    @Test
    void aSessionWithNoStoreAccessJumpsNowhere() {
        // Every arm here ends in a declaration position, and the store is where those live, so a
        // language server nobody handed store access to declines once rather than per arm.
        var file = file("type Film @table(name: \"film\") { title: String }");
        var pos = pointAt(file, 0, "film");
        assertThat(Definitions.compute(BundledVocabulary.get(FACTS), file, Optional.empty(), pos)).isEmpty();
    }

    // ---- Service half: class-name / method-name binding directives ----

    @Test
    void serviceClassNameJumpsToClassDeclaration() {
        var file = file("""
            type Query {
                films: Int @service(service: {className: "no.sikt.graphitron.rewrite.test.services.PriceService", method: "price"})
            }
            """);
        var pos = pointAt(file, 1, "no.sikt.graphitron.rewrite.test.services.PriceService");
        var loc = compute(file, pos).orElseThrow();
        assertThat(loc.getUri()).endsWith(PRICE_SERVICE.relative());
        assertThat(startOf(loc)).isEqualTo(PRICE_SERVICE.at("class PriceService "));
    }

    @Test
    void serviceMethodJumpsToMethodDeclaration() {
        var file = file("""
            type Query {
                films: Int @service(service: {className: "no.sikt.graphitron.rewrite.test.services.PriceService", method: "price"})
            }
            """);
        var pos = pointAt(file, 1, "price");
        var loc = compute(file, pos).orElseThrow();
        assertThat(startOf(loc)).isEqualTo(PRICE_SERVICE.at(" price()"));
    }

    @Test
    void externalFieldMethodJumpsToMethodDeclaration() {
        var file = file("""
            type Foo {
                bar: Int @externalField(reference: {className: "no.sikt.graphitron.rewrite.test.services.PriceService", method: "price"})
            }
            """);
        var pos = pointAt(file, 1, "price");
        var loc = compute(file, pos).orElseThrow();
        assertThat(startOf(loc)).isEqualTo(PRICE_SERVICE.at(" price()"));
    }

    @Test
    void enumReferenceClassNameJumpsToClassDeclaration() {
        var file = file("""
            enum Color @enum(enumReference: {className: "no.sikt.graphitron.rewrite.test.services.PriceService"}) { RED }
            """);
        var pos = pointAt(file, 0, "no.sikt.graphitron.rewrite.test.services.PriceService");
        var loc = compute(file, pos).orElseThrow();
        assertThat(loc.getUri()).endsWith(PRICE_SERVICE.relative());
    }

    @Test
    void conditionMethodJumpsToMethodDeclaration() {
        var file = file("""
            type Foo {
                bar: Int @condition(condition: {className: "no.sikt.graphitron.rewrite.test.services.PriceService", method: "price"})
            }
            """);
        var pos = pointAt(file, 1, "price");
        var loc = compute(file, pos).orElseThrow();
        assertThat(startOf(loc)).isEqualTo(PRICE_SERVICE.at(" price()"));
    }

    @Test
    void recordClassNameReturnsEmptyByCarveOut() {
        // @record is deprecated/ignored; its className binds no class even though the coordinate is
        // shared with @enum.
        var file = file("""
            type Foo @record(record: {className: "no.sikt.graphitron.rewrite.test.services.PriceService"}) { bar: Int }
            """);
        var pos = pointAt(file, 0, "no.sikt.graphitron.rewrite.test.services.PriceService");
        assertThat(unparsed(file, pos)).isEmpty();
    }

    @Test
    void unknownClassNameReturnsEmpty() {
        var file = file("""
            type Foo {
                bar: Int @service(service: {className: "com.example.Missing", method: "price"})
            }
            """);
        var pos = pointAt(file, 1, "com.example.Missing");
        assertThat(unparsed(file, pos)).isEmpty();
    }

    @Test
    void undeclaredCensusArityFallsBackToTheDeclarationOfTheName() {
        // The census carries "shifted" at no arguments; the edited source declares it with one.
        // Jumping to the declaration of the name beats declining over an arity disagreement.
        var file = file("""
            type Foo {
                bar: Int @service(service: {className: "no.sikt.graphitron.rewrite.test.services.PriceService", method: "shifted"})
            }
            """);
        var pos = pointAt(file, 1, "shifted");
        var loc = Definitions.compute(file, edited.handle(), pos).orElseThrow();
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(SHIFTED_LINE);
    }

    @Test
    void aSourceEditMovesHoverAndGotoTogetherWithoutAGeneratorPass() throws IOException {
        Path sourceRoot = tmp.resolve("src");
        edited.withJavaSource(sourceRoot, EDITED_FQN, """
            public class NamedMemberService {
                /** First doc. */
                public Object price(Object table) { return null; }
            }
            """);
        var file = file("""
            type Query {
                films: Int @service(service: {className: "%s", method: "price"})
            }
            """.formatted(EDITED_FQN));
        var methodPos = pointAt(file, 1, "price");

        int lineBefore = Definitions.compute(file, edited.handle(), methodPos).orElseThrow()
            .getRange().getStart().getLine();
        assertThat(hoverText(file, methodPos, edited.handle())).contains("First doc.");

        // Edit the source: new Javadoc, and the method shifts down two lines.
        Path source = sourceRoot.resolve(EDITED_FQN.replace('.', '/') + ".java");
        Files.writeString(source, """
            package no.sikt.graphitron.rewrite.test.services;
            public class NamedMemberService {


                /** Second doc, moved down. */
                public Object price(Object table) { return null; }
            }
            """);
        Files.setLastModifiedTime(source,
            FileTime.fromMillis(Files.getLastModifiedTime(source).toMillis() + 5000));

        // The edited file is re-read and nothing else is. No generator pass runs here and none
        // could: this test holds a store and a parse, and every surface it exercises reads them.
        edited.refreshJavaSources(sourceRoot);

        int lineAfter = Definitions.compute(file, edited.handle(), methodPos).orElseThrow()
            .getRange().getStart().getLine();

        // Hover and goto move together off one edit: the new doc comment and the new line come
        // out of one re-read of the file, so the two cannot disagree about the declaration.
        assertThat(lineAfter).isGreaterThan(lineBefore);
        assertThat(hoverText(file, methodPos, edited.handle())).contains("Second doc, moved down.");
    }

    // ---- Typed outcome (DefinitionTarget): each arm reachable ----

    @Test
    void classTargetLocatedWhenSourceParsed() {
        DefinitionTarget target = FACTS.read(PARSED, graph -> Definitions.classTarget(SVC_FQN, graph.handle()));
        assertThat(target)
            .isInstanceOf(DefinitionTarget.Located.class);
    }

    @Test
    void classTargetSourceAbsentWhenNotParsed() {
        // Known reference (caller guards that), but no source parsed for it: the recoverable "source
        // exists but isn't on a watched root" case lands here.
        DefinitionTarget target = FACTS.read(UNPARSED, graph -> Definitions.classTarget(SVC_FQN, graph.handle()));
        assertThat(target)
            .isInstanceOf(DefinitionTarget.SourceAbsent.class);
    }

    @Test
    void methodTargetLocatedWhenSourceParsed() {
        DefinitionTarget target = FACTS.read(PARSED, graph -> methodTarget("price", graph.handle()));
        assertThat(target)
            .isInstanceOf(DefinitionTarget.Located.class);
    }

    @Test
    void methodTargetPrefersACensusArityTheSourceDeclares() {
        // The census carries "pick" at no arguments and at two; the edited source declares one and
        // two. A fallback consulted per census arity would answer the first (no-argument) entry with
        // the one-argument declaration, so the arities are all tried before any fallback.
        var target = methodTarget("pick", edited.handle());
        assertThat(target).isInstanceOf(DefinitionTarget.Located.class);
        assertThat(((DefinitionTarget.Located) target).location().getRange().getStart().getLine())
            .isEqualTo(PICK_TWO_ARG_LINE);
    }

    @Test
    void methodTargetSourceAbsentWhenNotParsed() {
        DefinitionTarget target = FACTS.read(UNPARSED, graph -> methodTarget("price", graph.handle()));
        assertThat(target)
            .isInstanceOf(DefinitionTarget.SourceAbsent.class);
    }

    /** The arm as its caller reaches it: the overload set read once, then joined to the sources. */
    private static DefinitionTarget methodTarget(String methodName, StoreHandle from) {
        List<ClasspathMethods.Method> overloads = ClasspathMethods.named(from, SVC_FQN, methodName);
        assertThat(overloads).as("census carries %s", methodName).isNotEmpty();
        return Definitions.methodTarget(SVC_FQN, methodName, overloads, from);
    }

    private static Optional<Location> keyDefinition(String spelling) {
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @reference(path: [{key: "%s"}])
            }
            """.formatted(spelling));
        return compute(file, pointAt(file, 1, spelling));
    }

    /** The jump over the document whose graph reads the real sources. */
    private static Optional<Location> compute(FileSnapshot file, Point pos) {
        return FACTS.read(PARSED, graph -> Definitions.compute(file, graph.handle(), pos));
    }

    /** The jump over a document's graph, which holds the catalog and corpus and no parsed source. */
    private static Optional<Location> unparsed(FileSnapshot file, Point pos) {
        return FACTS.read(UNPARSED, graph -> Definitions.compute(file, graph.handle(), pos));
    }

    private static Tuple startOf(Location location) {
        return tuple(location.getRange().getStart().getLine(), location.getRange().getStart().getCharacter());
    }

    /** The hover over the document whose graph reads the real sources. */
    private static String hoverText(FileSnapshot file, Point pos) {
        return FACTS.read(PARSED, graph -> hoverText(file, pos, graph.handle()));
    }

    private static String hoverText(FileSnapshot file, Point pos, StoreHandle store) {
        return Hovers.compute(BundledVocabulary.get(FACTS), file, Optional.of(store), pos, false)
            .orElseThrow().getContents().getRight().getValue();
    }

    private static Point pointAt(FileSnapshot file, int line, String token) {
        String source = new String(file.source(), java.nio.charset.StandardCharsets.UTF_8);
        var lines = source.split("\n");
        int col = lines[line].indexOf(token);
        if (col < 0) {
            throw new AssertionError("token '" + token + "' not on line " + line + ": " + lines[line]);
        }
        return new Point(line, col + Math.max(1, token.length() / 2));
    }

    private static FileSnapshot file(String source) {
        return WorkspaceFileTestSupport.snapshot(source);
    }
}
