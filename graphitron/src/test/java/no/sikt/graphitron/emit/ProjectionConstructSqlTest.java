package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.Condition;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The SQL a {@code @construct} under a table parent adds to its parent's statement, each fragment run
 * alone against PostgreSQL over the seeded rows: the column filling each slot, read back as the
 * construct's fetcher reads it, by the component's Java type, and the occurrence's absence flag. Read
 * from the {@code scenarios/construct-slot} fact document: under Film the language slot is filled from
 * the nullable {@code original_language_id} and the label from {@code title}, under Language from
 * {@code language_id} and the {@code char(20)} {@code name}. OwnerStub is absent where any column filling
 * its key is null, LanguageStub where all its columns are. The oracle is each row's own columns, read
 * directly.
 */
@ExecutionTier
class ProjectionConstructSqlTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "constructsql";

    private record Read(Map<String, ProjectionQuery.Unit> units, ConstructEmission constructs) {}

    private static Read read;
    private static EmittedCodeHarness harness;
    private static Class<?> fragments;

    @BeforeAll
    static void compile() throws Exception {
        read = FACTS.read("scenarios/construct-slot", graph -> new Read(ProjectionQuery.read(graph.handle()),
            ConstructEmission.read(graph.handle())));
        var type = TypeSpec.classBuilder("Fragments").addModifiers(Modifier.PUBLIC, Modifier.FINAL);
        for (var unit : read.units().values()) {
            var table = ClassName.bestGuess(unit.table().tableClassName());
            for (var arm : unit.arms()) {
                if (!arm.construct()) continue;
                String occurrence = unit.type() + "_" + arm.chain().getLast();
                type.addMethod(MethodSpec.methodBuilder("absent_" + occurrence)
                    .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                    .returns(Condition.class)
                    .addParameter(table, "table")
                    .addStatement("return $L", ProjectionEmitter.absenceCondition(arm))
                    .build());
                for (var slot : arm.slots()) {
                    type.addMethod(MethodSpec.methodBuilder("slot_" + occurrence + "_" + slot.slot())
                        .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                        .returns(ParameterizedTypeName.get(ClassName.get(Field.class), WildcardTypeName.subtypeOf(Object.class)))
                        .addParameter(table, "table")
                        .addStatement("return $L", ProjectionEmitter.slotColumn(slot))
                        .build());
                }
            }
        }
        var compiled = new HashMap<String, TypeSpec>();
        compiled.put(PACKAGE + ".Fragments", type.build());
        harness = EmittedCodeHarness.compileStrictly(compiled);
        fragments = harness.load(PACKAGE + ".Fragments");
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @Test
    @DisplayName("under Film each slot reads the column its mapping names, as the component's Java type, null where the column is")
    void filmSlots() throws Exception {
        for (var film : TestDatabase.dsl().select(Tables.FILM.FILM_ID, Tables.FILM.ORIGINAL_LANGUAGE_ID, Tables.FILM.TITLE)
                .from(Tables.FILM).where(Tables.FILM.FILM_ID.between(1, 5)).fetch()) {
            var row = Tables.FILM.FILM_ID.eq(film.value1());
            assertThat(slot(Tables.FILM, row, "Film_originalLanguage_language_id", "LanguageStub", "language_id"))
                .as("film %d", film.value1()).isEqualTo(film.value2());
            assertThat(slot(Tables.FILM, row, "Film_originalLanguage_label", "LanguageStub", "label"))
                .as("film %d", film.value1()).isEqualTo(film.value3());
            assertThat(slot(Tables.FILM, row, "Film_originalOwner_language_id", "OwnerStub", "language_id"))
                .as("film %d", film.value1()).isEqualTo(film.value2());
        }
    }

    @Test
    @DisplayName("under Language a char(n) column fills its slot with the padding the column holds")
    void languageSlotsKeepTheColumnsPadding() throws Exception {
        for (var language : TestDatabase.dsl().select(Tables.LANGUAGE.LANGUAGE_ID, Tables.LANGUAGE.NAME)
                .from(Tables.LANGUAGE).where(Tables.LANGUAGE.LANGUAGE_ID.between(1, 3)).fetch()) {
            var row = Tables.LANGUAGE.LANGUAGE_ID.eq(language.value1());
            assertThat(slot(Tables.LANGUAGE, row, "Language_stub_language_id", "LanguageStub", "language_id"))
                .isEqualTo(language.value1());
            assertThat(slot(Tables.LANGUAGE, row, "Language_stub_label", "LanguageStub", "label"))
                .isEqualTo(language.value2())
                .satisfies(label -> assertThat((String) label).hasSize(20));
        }
    }

    @Test
    @DisplayName("ANY: the owner stub is absent exactly where the column filling its key is null")
    void anyIsAbsentWhereTheKeyIsNull() throws Exception {
        for (var film : TestDatabase.dsl().select(Tables.FILM.FILM_ID, Tables.FILM.ORIGINAL_LANGUAGE_ID)
                .from(Tables.FILM).where(Tables.FILM.FILM_ID.between(1, 5)).fetch()) {
            assertThat(absent(Tables.FILM, Tables.FILM.FILM_ID.eq(film.value1()), "Film_originalOwner"))
                .as("film %d", film.value1()).isEqualTo(film.value2() == null);
        }
        assertThat(film4OriginalLanguage()).as("the seeded film with no original language").isNull();
    }

    @Test
    @DisplayName("ALL: the language stub is present while any column filling it is not null")
    void allIsPresentWhileAColumnHoldsAValue() throws Exception {
        assertThat(film4OriginalLanguage()).isNull();
        assertThat(absent(Tables.FILM, Tables.FILM.FILM_ID.eq(4), "Film_originalLanguage"))
            .as("film 4: no original language, a title").isFalse();
        assertThat(absent(Tables.FILM, Tables.FILM.FILM_ID.eq(1), "Film_originalLanguage")).isFalse();
    }

    @Test
    @DisplayName("over non-null columns neither mode is ever absent")
    void nonNullColumnsAreNeverAbsent() throws Exception {
        for (int id = 1; id <= 3; id++) {
            var row = Tables.LANGUAGE.LANGUAGE_ID.eq(id);
            assertThat(absent(Tables.LANGUAGE, row, "Language_stub")).isFalse();
            assertThat(absent(Tables.LANGUAGE, row, "Language_owner")).isFalse();
        }
    }

    private static Integer film4OriginalLanguage() {
        return TestDatabase.dsl().select(Tables.FILM.ORIGINAL_LANGUAGE_ID).from(Tables.FILM)
            .where(Tables.FILM.FILM_ID.eq(4)).fetchOne(Tables.FILM.ORIGINAL_LANGUAGE_ID);
    }

    /** The slot fragment run alone over the one row {@code where} picks, read by the component's Java type. */
    private static Object slot(Table<?> table, Condition where, String fragment, String type, String slot) throws Exception {
        var field = (Field<?>) method("slot_" + fragment).invoke(null, table);
        Record record = TestDatabase.dsl().select(field.as("v")).from(table).where(where).fetchOne();
        var javaType = Class.forName(read.constructs().types().get(type).component(slot).javaType());
        return record.get("v", javaType);
    }

    /** The absence fragment run alone over the one row {@code where} picks. */
    private static Boolean absent(Table<?> table, Condition where, String occurrence) throws Exception {
        var condition = (Condition) method("absent_" + occurrence).invoke(null, table);
        return TestDatabase.dsl().select(DSL.field(condition).as("a")).from(table).where(where).fetchOne("a", Boolean.class);
    }

    private static Method method(String name) {
        for (var m : fragments.getMethods()) {
            if (m.getName().equals(name)) return m;
        }
        throw new IllegalStateException("no fragment " + name);
    }
}
