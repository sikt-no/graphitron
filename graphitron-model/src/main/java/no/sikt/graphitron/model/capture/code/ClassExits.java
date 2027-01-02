package no.sikt.graphitron.model.capture.code;

import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.CODE_CLASS;
import static no.sikt.graphitron.model.Tables.CODE_CLASS_DECLARED_SUPERTYPE;
import static no.sikt.graphitron.model.Tables.CODE_CLASS_EXIT;
import static no.sikt.graphitron.model.Tables.CODE_ENTRY_EXIT_READING;
import static no.sikt.graphitron.model.Tables.CODE_ENTRY_VERSION;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SOURCE;
import static no.sikt.graphitron.model.Tables.STORE_SOURCE;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectDistinct;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.substring;
import static org.jooq.impl.DSL.val;

/**
 * The writer of {@code code_class_exit}: for each class of an entry, the names outside the entry its
 * chain of supertypes reaches through the entry's own classes, {@code org.jooq.Record} counted as one
 * wherever the chain names it.
 *
 * <p>The code gatherer's first anchor stage. What it writes is a function of one entry's rows, so it
 * is the entry's and every graph reading the entry shares it; it runs per graph only because a stage
 * does, and derives for the graph's entries whose classes or supertypes were written since their
 * exits were derived, {@code code_entry_exit_reading} against {@code code_entry_version}, compared
 * as equal values. An entry another graph's capture wrote and derived is not derived again here, nor
 * is an entry opened again with its classes as they were.
 *
 * <p>Rounds within each entry over {@code code_class_declared_supertype}, every class naming one of
 * its entry's classes taking on that class's names, until a round adds none. A {@code java.} name is
 * never followed nor kept, the chain being complete there as {@code code_classpath_class.is_jooq_record}
 * says; the test is a prefix compared by {@code SUBSTRING}, since H2 plans a statement holding a
 * {@code LIKE} again at every execution.
 */
public final class ClassExits {

    private ClassExits() {}

    /** The type every jOOQ record is: a name the chain leaves at wherever it names it. */
    private static final String JOOQ_RECORD = "org.jooq.Record";

    /** The package only the platform may define a class in, which ends a chain. */
    private static final String PLATFORM_ONLY = "java.";

    /** Far more rounds than any hierarchy is deep; reaching it means a round stopped converging. */
    private static final int ROUND_LIMIT = 1000;

    /** Derives the exits of every entry of the graph whose classes were written since its exits were. */
    public static void write(DSLContext dsl, String graph, LocalDateTime readAt) {
        var s = STORE_SOURCE;
        var m = STORE_GRAPH_SOURCE;
        var r = CODE_ENTRY_EXIT_READING;
        var classes = CODE_ENTRY_VERSION.as("classes");
        var supertypes = CODE_ENTRY_VERSION.as("supertypes");
        List<String> moved = dsl.select(s.SOURCE_NAME).from(m)
            .join(s).on(s.SOURCE_NAME.eq(m.SOURCE_NAME))
            .leftJoin(r).on(r.SOURCE_NAME.eq(s.SOURCE_NAME))
            .leftJoin(classes).on(versionOf(classes, s.SOURCE_NAME, CODE_CLASS))
            .leftJoin(supertypes).on(versionOf(supertypes, s.SOURCE_NAME, CODE_CLASS_DECLARED_SUPERTYPE))
            .where(m.GRAPH_NAME.eq(graph))
            .and(s.SOURCE_KIND.in("JAR", "DIRECTORY", "PLATFORM"))
            .and(r.SOURCE_NAME.isNull()
                .or(r.CLASS_VERSION.isDistinctFrom(classes.VERSION))
                .or(r.SUPERTYPE_VERSION.isDistinctFrom(supertypes.VERSION)))
            .fetch(s.SOURCE_NAME);
        if (moved.isEmpty()) {
            return;
        }
        String[] sources = moved.toArray(String[]::new);
        var x = CODE_CLASS_EXIT;
        var e = CODE_CLASS_DECLARED_SUPERTYPE;
        var k = CODE_CLASS;
        dsl.deleteFrom(x).where(no.sikt.graphitron.model.boot.SqliteStore.among(x.SOURCE_NAME, sources)).execute();
        // Each class's own supertypes that leave the entry, and the record wherever it is named.
        Condition leaves = e.SUPERTYPE_NAME.eq(inline(JOOQ_RECORD))
            .or(notExists(selectOne().from(k)
                .where(k.SOURCE_NAME.eq(e.SOURCE_NAME))
                .and(k.CLASS_NAME.eq(e.SUPERTYPE_NAME))));
        dsl.insertInto(x, x.SOURCE_NAME, x.CLASS_NAME, x.EXIT_NAME)
            .select(selectDistinct(e.SOURCE_NAME, e.CLASS_NAME, e.SUPERTYPE_NAME).from(e)
                .where(no.sikt.graphitron.model.boot.SqliteStore.among(e.SOURCE_NAME, sources))
                .and(notPlatform(e.SUPERTYPE_NAME))
                .and(leaves))
            .execute();
        // A class naming one of its entry's own classes reaches what that class reaches.
        var y = CODE_CLASS_EXIT.as("y");
        var z = CODE_CLASS_EXIT.as("z");
        for (int rounds = 0; ; rounds++) {
            if (rounds == ROUND_LIMIT) {
                throw new IllegalStateException("code_class_exit did not converge in " + ROUND_LIMIT
                    + " rounds");
            }
            int added = dsl.insertInto(x, x.SOURCE_NAME, x.CLASS_NAME, x.EXIT_NAME)
                .select(selectDistinct(e.SOURCE_NAME, e.CLASS_NAME, y.EXIT_NAME).from(e)
                    .join(y).on(y.SOURCE_NAME.eq(e.SOURCE_NAME)).and(y.CLASS_NAME.eq(e.SUPERTYPE_NAME))
                    .where(no.sikt.graphitron.model.boot.SqliteStore.among(e.SOURCE_NAME, sources))
                    .and(e.SUPERTYPE_NAME.ne(inline(JOOQ_RECORD)))
                    .and(notPlatform(e.SUPERTYPE_NAME))
                    .and(notExists(selectOne().from(z)
                        .where(z.SOURCE_NAME.eq(e.SOURCE_NAME))
                        .and(z.CLASS_NAME.eq(e.CLASS_NAME))
                        .and(z.EXIT_NAME.eq(y.EXIT_NAME)))))
                .execute();
            if (added == 0) {
                break;
            }
        }
        // A class reaching the record is one whatever else its chain leaves at.
        dsl.deleteFrom(x)
            .where(no.sikt.graphitron.model.boot.SqliteStore.among(x.SOURCE_NAME, sources))
            .and(x.EXIT_NAME.ne(inline(JOOQ_RECORD)))
            .and(exists(selectOne().from(z)
                .where(z.SOURCE_NAME.eq(x.SOURCE_NAME))
                .and(z.CLASS_NAME.eq(x.CLASS_NAME))
                .and(z.EXIT_NAME.eq(inline(JOOQ_RECORD)))))
            .execute();
        dsl.deleteFrom(r).where(no.sikt.graphitron.model.boot.SqliteStore.among(r.SOURCE_NAME, sources)).execute();
        dsl.insertInto(r, r.SOURCE_NAME, r.CLASS_VERSION, r.SUPERTYPE_VERSION)
            .select(select(s.SOURCE_NAME, classes.VERSION, supertypes.VERSION).from(s)
                .leftJoin(classes).on(versionOf(classes, s.SOURCE_NAME, CODE_CLASS))
                .leftJoin(supertypes).on(versionOf(supertypes, s.SOURCE_NAME, CODE_CLASS_DECLARED_SUPERTYPE))
                .where(no.sikt.graphitron.model.boot.SqliteStore.among(s.SOURCE_NAME, sources)))
            .execute();
    }

    /** {@code version}'s row of {@code relation}'s rows of the entry {@code source}. */
    private static Condition versionOf(no.sikt.graphitron.model.tables.CodeEntryVersion version,
                                       Field<String> source, org.jooq.Table<?> relation) {
        return version.SOURCE_NAME.eq(source).and(version.RELATION_NAME.eq(EntryVersions.nameOf(relation)));
    }

    /** Whether {@code name} is outside the platform-only package. */
    static Condition notPlatform(Field<String> name) {
        return substring(name, 1, PLATFORM_ONLY.length()).ne(inline(PLATFORM_ONLY));
    }
}
