package no.sikt.graphitron.model.capture.code;

import no.sikt.graphitron.model.rules.RuleText;
import no.sikt.graphitron.model.sink.BindBatch;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Rows;
import org.jooq.Table;
import org.jooq.impl.DSL;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import static no.sikt.graphitron.model.Tables.CODE_CLASS;
import static no.sikt.graphitron.model.Tables.CODE_CLASS_DECLARED_SUPERTYPE;
import static no.sikt.graphitron.model.Tables.CODE_ENTRY_VERSION;
import static no.sikt.graphitron.model.Tables.CODE_READ_SLOT;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.val;

/**
 * The writer of {@code code_entry_version}: for each classpath entry, a count moved every time the
 * code gatherer writes a row of the entry's {@code code_class}, {@code code_class_declared_supertype} or
 * {@code code_read_slot}.
 *
 * <p>What a derivation over those rows records and compares, rather than when an entry was read: an
 * entry is opened, or its stamp verified, far more often than its classes change, and a count only
 * the writes move says whether they did. Compared as an equal value, never as later or earlier, so
 * two captures' instants are never set against each other. Moved by every write the code gatherer
 * makes of the two relations, a prune or a merge for the entries a reading opened, the rows added
 * for a session handle, and the classes a reading's prune of the entry's class files took by
 * cascade.
 */
final class EntryVersions {

    private EntryVersions() {}

    /**
     * The relations a version is kept of, which are the ones the anchor stages derive from: the class
     * relations {@link GraphClasses} and {@link ClassExits} read, and the read slots {@link SlotNames}
     * reads.
     */
    static final List<Table<?>> VERSIONED = List.of(CODE_CLASS, CODE_CLASS_DECLARED_SUPERTYPE, CODE_READ_SLOT);

    /** The names of the class relations among {@link #VERSIONED}, the versions a classpath's classes record. */
    static final List<String> CLASS_RELATIONS = List.of(nameOf(CODE_CLASS), nameOf(CODE_CLASS_DECLARED_SUPERTYPE));

    /** The name a relation's versions are kept under, as the store declares it. */
    static String nameOf(Table<?> relation) {
        return relation.getName().toLowerCase(Locale.ROOT);
    }

    /**
     * The entries whose rows of {@code relation} a prune of {@code slice} on {@code identity} and a
     * merge of its stage on every one of {@code columns} would write: a stored row the stage lacks,
     * and a staged row the store does not hold as it is. Asked before either runs, so a row the prune
     * of another relation takes by cascade counts here too.
     */
    static Set<String> moving(DSLContext dsl, Table<?> relation, List<? extends Field<?>> identity,
                              List<? extends Field<?>> columns, Condition slice) {
        var source = relation.field("SOURCE_NAME", String.class);
        var stage = RuleText.staged(relation);
        var moving = new TreeSet<String>();
        if (slice != null) {
            moving.addAll(dsl.selectDistinct(source).from(relation)
                .where(slice)
                .andNotExists(DSL.selectOne().from(stage.as("s")).where(RuleText.sameRow(identity, relation, "s")))
                .fetch(source));
        }
        Field<String> staged = DSL.field(DSL.name("s", source.getName()), String.class);
        moving.addAll(dsl.selectDistinct(staged).from(stage.as("s"))
            .whereNotExists(DSL.selectOne().from(relation).where(RuleText.sameRow(columns, relation, "s")))
            .fetch(staged));
        return moving;
    }

    /** Moves the version of {@code relation}'s rows of each of {@code sources}, a first one being 1. */
    static void move(DSLContext dsl, Table<?> relation, Collection<String> sources) {
        if (sources.isEmpty()) {
            return;
        }
        var v = CODE_ENTRY_VERSION;
        String name = nameOf(relation);
        String[] bound = sources.toArray(String[]::new);
        // The held ones first, so an entry the insert below adds is not moved twice.
        dsl.update(v).set(v.VERSION, v.VERSION.plus(inline(1L)))
            .where(v.RELATION_NAME.eq(name))
            .and(no.sikt.graphitron.model.boot.SqliteStore.among(v.SOURCE_NAME, bound))
            .execute();
        var rows = sources.stream().collect(Rows.toRowList(
            source -> val(source, v.SOURCE_NAME),
            source -> val(name, v.RELATION_NAME),
            source -> val(1L, v.VERSION)));
        BindBatch.execute(dsl, rows, markers ->
            dsl.insertInto(v, v.SOURCE_NAME, v.RELATION_NAME, v.VERSION)
                .values(markers)
                .onDuplicateKeyIgnore());
    }
}
