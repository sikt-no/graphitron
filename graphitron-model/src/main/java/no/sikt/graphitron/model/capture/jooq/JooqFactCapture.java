package no.sikt.graphitron.model.capture.jooq;

import no.sikt.graphitron.model.sink.Progress;
import no.sikt.graphitron.model.derive.ColumnSpellings;
import no.sikt.graphitron.model.derive.NameMatchedKeys;
import no.sikt.graphitron.model.derive.ReferentialReaches;
import no.sikt.graphitron.model.derive.RowIdentifyingKeys;
import no.sikt.graphitron.model.sink.BindBatch;
import no.sikt.graphitron.model.rules.RuleText;
import no.sikt.graphitron.model.jooq.JooqCatalog;
import no.sikt.graphitron.model.jooq.RecordGetters;
import no.sikt.graphitron.model.capture.code.ClasspathSourceCapture;
import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.read.SourceStamp;
import no.sikt.graphitron.model.sources.Observation;
import org.jooq.DSLContext;
import org.jooq.EnumType;
import org.jooq.Field;
import org.jooq.Record7;
import org.jooq.Row7;
import org.jooq.Rows;
import org.jooq.Schema;
import org.jooq.Select;
import org.jooq.SelectFieldOrAsterisk;
import org.jooq.Table;
import org.jooq.UniqueKey;
import org.jooq.impl.DSL;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN_RECORD_ACCESSOR;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SOURCE;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_ENUM_BINDING;
import static no.sikt.graphitron.model.Tables.SQL_ENUM_BINDING_LITERAL;
import static no.sikt.graphitron.model.Tables.SQL_NUMBER_BINDING;
import static no.sikt.graphitron.model.Tables.SQL_INDEX;
import static no.sikt.graphitron.model.Tables.SQL_INDEX_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_EMBEDDABLE_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_TABLE_FIELD;
import static no.sikt.graphitron.model.Tables.SQL_NODE_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_NODE_LEGACY_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_NODE_LEGACY_KEY_UNREADABLE;
import static no.sikt.graphitron.model.Tables.SQL_NODE_METADATA;
import static no.sikt.graphitron.model.Tables.SQL_NODE_METADATA_UNREADABLE;
import static no.sikt.graphitron.model.Tables.SQL_PRIMARY_KEY;
import static no.sikt.graphitron.model.Tables.SQL_REFERENTIAL_CONSTRAINT;
import static no.sikt.graphitron.model.Tables.SQL_REFERENTIAL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_ROUTINE;
import static no.sikt.graphitron.model.Tables.SQL_ROUTINE_PARAMETER;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static no.sikt.graphitron.model.Tables.SQL_TABLE_RECORD_SUPERTYPE;
import static no.sikt.graphitron.model.Tables.SQL_TABLE_REFERENCE;
import static no.sikt.graphitron.model.Tables.STORE_SOURCE;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.val;
import static org.jooq.impl.SQLDataType.INTEGER;

/**
 * Writes the consumer's database as the generated jOOQ classes describe it.
 *
 * <p>The {@code sql_} family and nothing else: one source of one shape behind one entry point.
 *
 * <p>Keyed on the source rather than on a graph, because a catalog describes one database and
 * several graphs may read it. A source is one schema package as one classpath entry holds it, which
 * {@link #sourceName} spells: two builds of one package, a stale jar and a fresh compile say, are
 * two sources, so neither reading's prune reaches the other's rows. A reading stages what the
 * catalog says, prunes the rows of the sources it opened that it no longer states and merges the
 * rest, writing a row only where it changed, so an unchanged catalog read again writes nothing. The
 * prune is scoped to the sources, so a source that has left the build keeps its rows until the
 * registry drops it.
 *
 * <p>Reads {@link JooqCatalog} directly rather than a consumer-shaped view of it. A view built for
 * one reader carries that reader's narrowings, and a narrowing landing here would become a fact
 * about the consumer's database.
 */
public final class JooqFactCapture {

    private JooqFactCapture() {}

    /** The source kind one schema package of a classpath entry is registered under. */
    private static final String JOOQ_SCHEMA = "JOOQ_SCHEMA";

    /** This gatherer's row in {@code store_graph_progress}. */
    private static final String GATHERER = "jooq";

    /**
     * Makes the {@code sql_} rows of the catalog generated into {@code jooqPackage} be what it now
     * says, then the catalog's own closure over them, the keys a name alone matches; one
     * transaction, its progress recorded by {@link Progress}. The catalog is read through
     * {@code loader}, jOOQ building its tables in static initialisers, and left alone where the entry
     * it is generated into is what it was last read from.
     *
     * <p>The catalog is the one in the entry {@code loader} loads its {@code DefaultCatalog} class
     * from, and only where that entry is one of {@code classpath}'s own: an entry the graph inherits
     * ({@link ClasspathEntry.Origin#TRANSITIVE}) holds no catalog of the graph's, so a graph naming a
     * package only such an entry holds claims no catalog, as does a graph naming none. Either way the
     * graph drops whatever catalog sources it claimed before. A run handed no classpath has said
     * nothing about which entries are its own, the classpath reading reading none of them, so its
     * catalog is the entry the loader reads it from.
     *
     * <p>The catalog's bytes are its entry's, so its stamp is the entry's stamp, decided by
     * {@link ClasspathSourceCapture#entryStamp} on the classpath reading's own terms, with the
     * entry's path beside it: the same classes under another entry are another reading. A catalog
     * left alone is still claimed, and its rows are not pruned, the prune being the reading's. The
     * stamp is written once the reading has committed, so a capture stopped before it leaves the
     * catalog unvouched and the next one reads it again.
     *
     * @param classpath   the graph's entries, inherited ones included, one of which holds the catalog
     * @param observation what a dev session watches; null for a run watching nothing
     * @return whether the catalog was left alone, and what reading it warned of
     */
    public static Reading capture(DSLContext dsl, String graphName, String jooqPackage, ClassLoader loader,
                                  List<ClasspathEntry> classpath, Observation observation) {
        ClasspathEntry entry = jooqPackage == null ? null : entryOf(jooqPackage, loader, classpath);
        if (entry == null) {
            capture(dsl, graphName, null, null);
            return new Reading(jooqPackage == null, List.of());
        }
        String stamp = stampOf(dsl, entry, observation);
        Set<String> current = stamp == null ? Set.of() : vouched(dsl, jooqPackage, stamp);
        if (current.isEmpty()) {
            var jooq = new JooqCatalog(jooqPackage, loader);
            var read = capture(dsl, graphName, jooq, entryName(entry));
            vouch(dsl, read, stamp);
            return new Reading(false, jooq.warnings());
        }
        Progress.started(dsl, graphName, GATHERER);
        // No catalog read, so no sql_ row moved: the name-matched keys, the column spellings, the
        // referential reaches and the keys identifying a row, which read the sql_ family and nothing
        // else, are what the last reading derived.
        dsl.transaction(tx -> {
            dropMembership(tx.dsl(), graphName, current);
            graphSources(tx.dsl(), graphName, List.copyOf(current), false);
        });
        Progress.completed(dsl, graphName, GATHERER);
        return new Reading(true, List.of());
    }

    /**
     * What one capture of the catalog came to.
     *
     * @param unchanged whether the catalog was left alone, or there is none; which package the graph
     *                  names is configuration, and {@code StoreEntries} vouches that
     * @param warnings  what {@link JooqCatalog#warnings} held once it was read; none where it was not
     */
    public record Reading(boolean unchanged, List<String> warnings) {}

    private static Set<String> capture(DSLContext dsl, String graphName, JooqCatalog jooq,
                                       String entryName) {
        Progress.started(dsl, graphName, GATHERER);
        Set<String> read = dsl.transactionResult(tx -> {
            var sources = gather(tx.dsl(), graphName, jooq, entryName);
            NameMatchedKeys.derive(tx.dsl(), sources);
            ColumnSpellings.derive(tx.dsl(), sources);
            ReferentialReaches.derive(tx.dsl(), sources);
            RowIdentifyingKeys.derive(tx.dsl(), sources);
            return sources;
        });
        Progress.completed(dsl, graphName, GATHERER);
        return read;
    }

    /**
     * The name a catalog source is registered under: the classpath entry its classes were read from,
     * as the classpath reading names that entry's own source, then {@code !}, then the schema's
     * generated package. A reactor build's catalog is
     * {@code /work/db/target/classes!com.example.db.public_} and a jar's
     * {@code /home/u/.m2/.../db-1.0.jar!com.example.db.public_}. The entry is half the key because
     * two builds of one package are two catalogs; the package is the other half because one entry
     * carries every schema a codegen run produced, each in a package of its own. One build reachable
     * at two paths is stored twice.
     *
     * <p>A name to join on, never to take apart: the package is {@code sql_schema.schema_package}
     * and the catalog it belongs to {@code sql_schema.catalog_package}.
     */
    static String sourceName(String entryName, String schemaPackage) {
        return entryName + "!" + schemaPackage;
    }

    /** The entry as the classpath reading names its own source of it. */
    private static String entryName(ClasspathEntry entry) {
        return entry.path().toString();
    }

    /**
     * The entry of {@code classpath} the catalog's {@code DefaultCatalog} class is loaded from, where
     * that is one the graph does not inherit. Null where the loader finds no such class, or finds it
     * in an entry the classpath does not name or names as {@link ClasspathEntry.Origin#TRANSITIVE}.
     * An empty classpath classifies nothing, so the entry is the one the loader found.
     */
    private static ClasspathEntry entryOf(String jooqPackage, ClassLoader loader,
                                          List<ClasspathEntry> classpath) {
        String resource = jooqPackage.replace('.', '/') + "/DefaultCatalog.class";
        var url = loader.getResource(resource);
        if (url == null) {
            return null;
        }
        Path root;
        try {
            if ("jar".equals(url.getProtocol())) {
                String spec = url.getPath();
                root = Path.of(java.net.URI.create(spec.substring(0, spec.indexOf("!/"))));
            } else if ("file".equals(url.getProtocol())) {
                root = Path.of(url.toURI());
                for (int i = 0; i < resource.split("/").length; i++) {
                    root = root.getParent();
                }
            } else {
                return null;
            }
        } catch (java.net.URISyntaxException | RuntimeException e) {
            return null;
        }
        Path held = root.toAbsolutePath().normalize();
        if (classpath.isEmpty()) {
            return ClasspathEntry.project(held);
        }
        for (ClasspathEntry entry : classpath) {
            if (entry.path().toAbsolutePath().normalize().equals(held)) {
                return entry.origin() == ClasspathEntry.Origin.TRANSITIVE ? null : entry;
            }
        }
        return null;
    }

    /**
     * The catalog's stamp: the stamp of the entry it is generated into, with that entry's path. Null
     * where the entry cannot be stamped, which reads as changed.
     */
    private static String stampOf(DSLContext dsl, ClasspathEntry entry, Observation observation) {
        String entryStamp = ClasspathSourceCapture.entryStamp(dsl, entry, observation);
        return entryStamp == null ? null : SourceStamp.of((entry.path() + "\u0001" + entryStamp)
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /**
     * The catalog sources last read from the bytes {@code stamp} names, which are one entry's, under
     * the catalog {@code jooqPackage} names: one entry may hold several catalogs.
     */
    private static Set<String> vouched(DSLContext dsl, String jooqPackage, String stamp) {
        var s = STORE_SOURCE;
        var c = SQL_SCHEMA;
        return Set.copyOf(dsl.selectDistinct(s.SOURCE_NAME).from(s)
            .join(c).on(c.SOURCE_NAME.eq(s.SOURCE_NAME))
            .where(s.SOURCE_KIND.eq(JOOQ_SCHEMA), s.STAMP.eq(stamp), c.CATALOG_PACKAGE.eq(jooqPackage))
            .fetch(s.SOURCE_NAME));
    }

    /**
     * Vouches for the catalog sources a committed reading wrote: they are derived from {@code stamp}.
     * A reading with no stamp clears the one they held, which vouched for rows this reading replaced.
     */
    private static void vouch(DSLContext dsl, Set<String> read, String stamp) {
        if (read.isEmpty()) {
            return;
        }
        var s = STORE_SOURCE;
        dsl.update(s).set(s.STAMP, stamp).where(s.SOURCE_NAME.in(read)).execute();
    }

    private static Set<String> gather(DSLContext dsl, String graphName, JooqCatalog jooq, String entryName) {
        List<TableAt> tables = jooq == null ? List.of() : tablesOf(jooq, entryName);
        dropMembership(dsl, graphName, sourceNames(tables));
        if (tables.isEmpty()) {
            return Set.of();
        }
        // The sources whose registry row this reading inserted hold no sql_ row yet, so their slices
        // are inserted where the merge runs, and only the sources held before are pruned and merged.
        var inserted = RuleText.insertable(dsl,
            graphSources(dsl, graphName, tables.stream().map(TableAt::source).distinct().toList(), true));
        // Every level staged, then pruned and merged together; a level derived from another's stage
        // after it.
        schemas(dsl, jooq, tables);
        tables(dsl, tables);
        recordSupertypes(dsl, tables);
        columns(dsl, jooq, tables);
        tableFields(dsl, jooq, tables);
        recordAccessors(dsl, jooq, tables);
        enumBindings(dsl, tables);
        numberBindings(dsl, tables);
        List<ConstraintAt> constraints = constraintsOf(jooq, tables);
        constraints(dsl, constraints);
        constraintColumns(dsl, constraints);
        primaryKeys(dsl, tables);
        referentialConstraints(dsl, jooq, tables);
        referentialConstraintColumns(dsl, jooq, tables);
        tableReferences(dsl);
        indexes(dsl, jooq, tables);
        indexColumns(dsl, jooq, tables);
        embeddableColumns(dsl, jooq, tables);
        List<NodeMetadataAt> nodeMetadata = nodeMetadataOf(jooq, tables);
        nodeMetadata(dsl, nodeMetadata);
        nodeKeyColumns(dsl, nodeMetadata);
        nodeMetadataUnreadable(dsl, nodeMetadata);
        List<NodeLegacyKeyAt> legacyKeys = nodeLegacyKeysOf(jooq, tables, nodeMetadata);
        nodeLegacyKeyColumns(dsl, legacyKeys);
        nodeLegacyKeyUnreadable(dsl, legacyKeys);
        routines(dsl, jooq, tables, entryName);
        prunedAndMerged(dsl, sourceNames(tables), inserted);
        return sourceNames(tables);
    }

    // --------------------------------------------------------------- what a row is written about

    /**
     * One table of the generated model, with the parts every row about it repeats. Its source is
     * the schema package it was generated into, {@link JooqCatalog#schemaPackageOf}, in the entry
     * the catalog was read from, as {@link #sourceName} spells the two. Its schema's {@code Tables}
     * class is the one it was enumerated through, which {@code sql_schema} records.
     */
    private record TableAt(String source, String schema, String name, Table<?> table,
                           String jooqName, String tablesClassFqn) {}

    /** One constraint of one table, and the columns it names in key order. */
    private record ConstraintAt(TableAt at, String name, String type, String jooqName,
                                Integer keyPosition, List<String> columns) {}

    /** A value at its place in a parent's ordered list. */
    private record PositionAt<P>(P parent, int position, String value) {}

    /** One table whose class declares node metadata, with what the catalog made of it. */
    private record NodeMetadataAt(TableAt table, JooqCatalog.NodeIdMetadataLookup lookup) {}

    /** One table whose class declares a legacy node key shape, with what the catalog made of it. */
    private record NodeLegacyKeyAt(TableAt table, JooqCatalog.NodeLegacyKeyLookup lookup) {}

    // ------------------------------------------------------------------------- the sql_ relations

    /**
     * The registry rows of {@code sources} that are missing, inserted, and the rest left alone: the
     * rows every {@code sql_} row hangs its source on, a jOOQ package being a source the store read on
     * the same terms as a schema file. Read before written, since a row every graph shares is held by
     * any statement that writes it, even an insert that would find it there, for the rest of that
     * capture's transaction; a read holds nothing.
     *
     * @return the sources whose row the insert wrote, a row another capture inserted between the read
     *         and the insert counting nothing: those hold no {@code sql_} row yet
     */
    private static Set<String> register(DSLContext dsl, List<String> sources) {
        var t = STORE_SOURCE;
        var held = new java.util.HashSet<>(dsl.select(t.SOURCE_NAME).from(t)
            .where(t.SOURCE_NAME.in(sources)).fetch(t.SOURCE_NAME));
        var missing = sources.stream().filter(source -> !held.contains(source)).distinct().toList();
        if (missing.isEmpty()) {
            return Set.of();
        }
        int[] counts = dsl.batch(dsl.insertInto(t, t.SOURCE_NAME, t.SOURCE_KIND)
                .values((String) null, (String) null)
                .onDuplicateKeyIgnore(),
            missing.stream().map(source -> new Object[] {source, JOOQ_SCHEMA}).toArray(Object[][]::new))
            .execute();
        var inserted = new LinkedHashSet<String>();
        for (int i = 0; i < missing.size(); i++) {
            if (counts[i] > 0) {
                inserted.add(missing.get(i));
            }
        }
        return inserted;
    }

    private static void schemas(DSLContext dsl, JooqCatalog jooq, List<TableAt> tables) {
        var rows = new ArrayList<Object[]>();
        for (TableAt at : schemasOf(tables)) {
            rows.add(new Object[] {at.source(), at.schema(),
                jooq.keysClassFqn(at.table().getSchema()).orElse(null),
                at.tablesClassFqn(),
                JooqCatalog.schemaPackageOf(at.table().getSchema()).orElseThrow(),
                catalogPackageOf(at.table().getSchema())});
        }
        stage(dsl, SCHEMA, rows);
    }

    private static void tables(DSLContext dsl, List<TableAt> tables) {
        var rows = new ArrayList<Object[]>();
        for (TableAt at : tables) {
            rows.add(new Object[] {at.source(), at.schema(), at.name(), at.table().getTableType().name(),
                at.jooqName(), at.table().getClass().getName(), at.table().getRecordType().getName(),
                nullIfBlank(at.table().getComment())});
        }
        stage(dsl, TABLE, rows);
    }

    /**
     * The ordinal is the table definition's own field order, not the walk's. A generated field the
     * table does not declare has no position the definition gives it, and is left out rather than
     * given one this reading invented.
     */
    private static void columns(DSLContext dsl, JooqCatalog jooq, List<TableAt> tables) {
        var rows = new ArrayList<Object[]>();
        for (TableAt at : tables) {
            Map<String, Integer> positions = declaredPositions(at.table());
            for (JooqCatalog.ColumnFacts column : jooq.columnFactsOf(at.table())) {
                Integer ordinal = positions.get(column.sqlName());
                if (ordinal == null) {
                    continue;
                }
                rows.add(new Object[] {at.source(), at.schema(), at.name(), column.sqlName(), ordinal,
                    column.javaName(), column.sqlType(), column.bindingType(), column.databaseType(),
                    column.nullable(), column.defaulted(), column.declaredLength(),
                    nullIfBlank(column.comment()), "COLUMN"});
            }
        }
        stage(dsl, COLUMN, rows);
    }

    /**
     * The supertype of the columns and the embeddables, staged from what its subtypes hold: a column's
     * row from the column staged above, carrying the generated name and value class the column's row
     * repeats under its foreign key, and an embeddable's from the class declaring it, since the
     * positions {@code sql_embeddable_column} holds do not carry its name or record class. Staged
     * after the columns, whose stage it reads.
     */
    @SuppressWarnings("unchecked")
    private static void tableFields(DSLContext dsl, JooqCatalog jooq, List<TableAt> tables) {
        var f = SQL_TABLE_FIELD;
        var c = RuleText.staged(SQL_COLUMN).as("c");
        Select<Record7<String, String, String, String, String, String, String>> rows = DSL.select(
                DSL.field(DSL.name("c", SQL_COLUMN.SOURCE_NAME.getName()), String.class),
                DSL.field(DSL.name("c", SQL_COLUMN.TABLE_SCHEMA.getName()), String.class),
                DSL.field(DSL.name("c", SQL_COLUMN.TABLE_NAME.getName()), String.class),
                DSL.field(DSL.name("c", SQL_COLUMN.COLUMN_NAME.getName()), String.class),
                DSL.field(DSL.name("c", SQL_COLUMN.KIND.getName()), String.class),
                DSL.field(DSL.name("c", SQL_COLUMN.JOOQ_NAME.getName()), String.class),
                DSL.field(DSL.name("c", SQL_COLUMN.BINDING_TYPE.getName()), String.class))
            .from(c);
        var embeddables = new ArrayList<Row7<String, String, String, String, String, String, String>>();
        for (TableAt at : tables) {
            for (JooqCatalog.EmbeddableFacts embeddable : jooq.embeddableFactsOf(at.table())) {
                embeddables.add(DSL.row(at.source(), at.schema(), at.name(), embeddable.name(), "EMBEDDABLE",
                    embeddable.jooqName(), embeddable.recordClass()));
            }
        }
        if (!embeddables.isEmpty()) {
            rows = rows.unionAll(DSL.selectFrom(DSL.values(embeddables.toArray(Row7[]::new))
                .as("e", f.SOURCE_NAME.getName(), f.TABLE_SCHEMA.getName(), f.TABLE_NAME.getName(),
                    f.FIELD_NAME.getName(), f.KIND.getName(), f.JOOQ_NAME.getName(), f.BINDING_TYPE.getName())));
        }
        RuleText.fill(dsl, f, TABLE_FIELD.key(), TABLE_FIELD.columns(), rows);
    }

    private static void constraints(DSLContext dsl, List<ConstraintAt> constraints) {
        var rows = new ArrayList<Object[]>();
        for (ConstraintAt c : constraints) {
            rows.add(new Object[] {c.at().source(), c.at().schema(), c.at().name(), c.name(), c.type(),
                c.jooqName(), c.keyPosition()});
        }
        stage(dsl, CONSTRAINT, rows);
    }

    private static void constraintColumns(DSLContext dsl, List<ConstraintAt> constraints) {
        var rows = new ArrayList<Object[]>();
        for (ConstraintAt c : constraints) {
            for (int i = 0; i < c.columns().size(); i++) {
                rows.add(new Object[] {c.at().source(), c.at().schema(), c.at().name(), c.name(), i,
                    c.columns().get(i)});
            }
        }
        stage(dsl, CONSTRAINT_COLUMN, rows);
    }

    private static void primaryKeys(DSLContext dsl, List<TableAt> tables) {
        var rows = new ArrayList<Object[]>();
        for (TableAt at : tables) {
            if (at.table().getPrimaryKey() != null) {
                rows.add(new Object[] {at.source(), at.schema(), at.name(),
                    at.table().getPrimaryKey().getName(), "PRIMARY KEY"});
            }
        }
        stage(dsl, PRIMARY_KEY, rows);
    }

    /**
     * The referential half of a foreign key: the constraint it references. Which of that
     * constraint's columns each of its own names is {@link #referentialConstraintColumns}'s.
     */
    private static void referentialConstraints(DSLContext dsl, JooqCatalog jooq, List<TableAt> tables) {
        Map<String, String> sourceByTable = sourceByTable(tables);
        var rows = new ArrayList<Object[]>();
        for (TableAt at : tables) {
            for (JooqCatalog.ForeignKeyFacts key : jooq.foreignKeyFactsOf(at.table())) {
                rows.add(new Object[] {at.source(), at.schema(), at.name(), key.constraintName(),
                    sourceByTable.getOrDefault(key.targetTable(), at.source()), split(key.targetTable())[0],
                    split(key.targetTable())[1], key.referencedConstraintName()});
            }
        }
        stage(dsl, REFERENTIAL_CONSTRAINT, rows);
    }

    /**
     * Each foreign-key column with the position of the referenced key it names. The key's
     * {@code REFERENCES} list orders the referenced columns, and may order them differently from
     * the referenced key's own declaration, so the pairing is read off the key rather than matched
     * on position.
     */
    private static void referentialConstraintColumns(DSLContext dsl, JooqCatalog jooq, List<TableAt> tables) {
        Map<String, String> sourceByTable = sourceByTable(tables);
        var rows = new ArrayList<Object[]>();
        for (TableAt at : tables) {
            for (JooqCatalog.ForeignKeyFacts key : jooq.foreignKeyFactsOf(at.table())) {
                for (int i = 0; i < key.referencedPositions().size(); i++) {
                    rows.add(new Object[] {at.source(), at.schema(), at.name(), key.constraintName(), i,
                        sourceByTable.getOrDefault(key.targetTable(), at.source()), split(key.targetTable())[0],
                        split(key.targetTable())[1], key.referencedConstraintName(),
                        key.referencedPositions().get(i)});
                }
            }
        }
        stage(dsl, REFERENTIAL_CONSTRAINT_COLUMN, rows);
    }

    /**
     * How many foreign keys connect each ordered pair of tables, which is the fact a reader that
     * discovers a route rather than naming one asks for: exactly one key is a route it may take,
     * and two are an ambiguity it declines.
     *
     * <p>Counted here and not by each reader. Every asker was recounting the same aggregate over
     * the whole census on the inner side of its own join, so the count was paid once per driving
     * row for a value that varies with the catalog alone. Stated as its own relation rather than
     * as a column beside each key, which would repeat one value down every constraint of a pair.
     *
     * <p>Read out of the rows the stage above it just staged rather than out of the catalog a
     * second time, which is what makes the count exactly the one the census holds: a key the
     * reference rows deduplicated is one key here too, where a second walk of the catalog would
     * have counted it twice.
     *
     * <p>Ordered, the declaring end and the referenced end not being interchangeable. A
     * self-referential key is one row, both ends being the same table.
     */
    private static void tableReferences(DSLContext dsl) {
        var rc = SQL_REFERENTIAL_CONSTRAINT;
        var r = RuleText.staged(rc).as("r");
        var keys = List.of(rc.SOURCE_NAME, rc.TABLE_SCHEMA, rc.TABLE_NAME, rc.REFERENCED_SOURCE_NAME,
            rc.REFERENCED_SCHEMA, rc.REFERENCED_TABLE).stream()
            .map(column -> DSL.field(DSL.name("r", column.getName()), String.class)).toList();
        var selected = new ArrayList<SelectFieldOrAsterisk>(keys);
        selected.add(count().cast(INTEGER));
        RuleText.fill(dsl, SQL_TABLE_REFERENCE, TABLE_REFERENCE.key(), TABLE_REFERENCE.columns(),
            DSL.select(selected).from(r).groupBy(keys));
    }

    private static void indexes(DSLContext dsl, JooqCatalog jooq, List<TableAt> tables) {
        var rows = new ArrayList<Object[]>();
        for (TableAt at : tables) {
            for (JooqCatalog.IndexFacts index : jooq.indexFactsOf(at.table())) {
                rows.add(new Object[] {at.source(), at.schema(), at.name(), index.name()});
            }
        }
        stage(dsl, INDEX, rows);
    }

    private static void indexColumns(DSLContext dsl, JooqCatalog jooq, List<TableAt> tables) {
        var rows = new ArrayList<Object[]>();
        for (TableAt at : tables) {
            for (JooqCatalog.IndexFacts index : jooq.indexFactsOf(at.table())) {
                for (int i = 0; i < index.columns().size(); i++) {
                    rows.add(new Object[] {at.source(), at.schema(), at.name(), index.name(), i,
                        index.columns().get(i)});
                }
            }
        }
        stage(dsl, INDEX_COLUMN, rows);
    }

    private static void embeddableColumns(DSLContext dsl, JooqCatalog jooq, List<TableAt> tables) {
        var rows = new ArrayList<Object[]>();
        for (TableAt at : tables) {
            for (JooqCatalog.EmbeddableFacts embeddable : jooq.embeddableFactsOf(at.table())) {
                for (int i = 0; i < embeddable.columns().size(); i++) {
                    rows.add(new Object[] {at.source(), at.schema(), at.name(), embeddable.name(), i,
                        embeddable.columns().get(i), "EMBEDDABLE"});
                }
            }
        }
        stage(dsl, EMBEDDABLE_COLUMN, rows);
    }

    /** Read once per table, since the reading is reflection and a failed attempt logs. */
    private static List<NodeMetadataAt> nodeMetadataOf(JooqCatalog jooq, List<TableAt> tables) {
        List<NodeMetadataAt> found = new ArrayList<>();
        for (TableAt at : tables) {
            var lookup = jooq.nodeMetadataOf(at.table());
            if (!(lookup instanceof JooqCatalog.NodeIdMetadataLookup.Absent)) {
                found.add(new NodeMetadataAt(at, lookup));
            }
        }
        return found;
    }

    private static void nodeMetadata(DSLContext dsl, List<NodeMetadataAt> nodeMetadata) {
        var rows = new ArrayList<Object[]>();
        for (NodeMetadataAt at : nodeMetadata) {
            if (at.lookup() instanceof JooqCatalog.NodeIdMetadataLookup.Present p) {
                rows.add(new Object[] {at.table().source(), at.table().schema(), at.table().name(),
                    p.metadata().typeId()});
            }
        }
        stage(dsl, NODE_METADATA, rows);
    }

    private static void nodeKeyColumns(DSLContext dsl, List<NodeMetadataAt> nodeMetadata) {
        var rows = new ArrayList<Object[]>();
        for (NodeMetadataAt at : nodeMetadata) {
            if (at.lookup() instanceof JooqCatalog.NodeIdMetadataLookup.Present p) {
                var keys = p.metadata().keyColumns();
                for (int i = 0; i < keys.size(); i++) {
                    rows.add(new Object[] {at.table().source(), at.table().schema(), at.table().name(), i,
                        keys.get(i).sqlName()});
                }
            }
        }
        stage(dsl, NODE_KEY_COLUMN, rows);
    }

    /**
     * Read once per table, beside the identity pair it needs: a class declaring the legacy array
     * with no usable pair is an attempt that failed, so the reading is asked of every table and not
     * only of those {@link #nodeMetadataOf} kept.
     */
    private static List<NodeLegacyKeyAt> nodeLegacyKeysOf(JooqCatalog jooq, List<TableAt> tables,
                                                          List<NodeMetadataAt> nodeMetadata) {
        Map<TableAt, JooqCatalog.NodeIdMetadataLookup> identities = new LinkedHashMap<>();
        for (NodeMetadataAt at : nodeMetadata) {
            identities.put(at.table(), at.lookup());
        }
        List<NodeLegacyKeyAt> found = new ArrayList<>();
        for (TableAt at : tables) {
            var identity = identities.getOrDefault(at, new JooqCatalog.NodeIdMetadataLookup.Absent());
            var lookup = jooq.nodeLegacyKeyOf(at.table(), identity);
            if (!(lookup instanceof JooqCatalog.NodeLegacyKeyLookup.Absent)) {
                found.add(new NodeLegacyKeyAt(at, lookup));
            }
        }
        return found;
    }

    private static void nodeLegacyKeyColumns(DSLContext dsl, List<NodeLegacyKeyAt> legacyKeys) {
        var rows = new ArrayList<Object[]>();
        for (NodeLegacyKeyAt at : legacyKeys) {
            if (at.lookup() instanceof JooqCatalog.NodeLegacyKeyLookup.Present p) {
                var keys = p.legacyKeyColumns();
                for (int i = 0; i < keys.size(); i++) {
                    rows.add(new Object[] {at.table().source(), at.table().schema(), at.table().name(), i,
                        keys.get(i).sqlName()});
                }
            }
        }
        stage(dsl, NODE_LEGACY_KEY_COLUMN, rows);
    }

    private static void nodeLegacyKeyUnreadable(DSLContext dsl, List<NodeLegacyKeyAt> legacyKeys) {
        var rows = new ArrayList<Object[]>();
        for (NodeLegacyKeyAt at : legacyKeys) {
            if (at.lookup() instanceof JooqCatalog.NodeLegacyKeyLookup.Malformed) {
                rows.add(new Object[] {at.table().source(), at.table().schema(), at.table().name()});
            }
        }
        stage(dsl, NODE_LEGACY_KEY_UNREADABLE, rows);
    }

    private static void nodeMetadataUnreadable(DSLContext dsl, List<NodeMetadataAt> nodeMetadata) {
        var rows = new ArrayList<Object[]>();
        for (NodeMetadataAt at : nodeMetadata) {
            if (at.lookup() instanceof JooqCatalog.NodeIdMetadataLookup.Malformed) {
                rows.add(new Object[] {at.table().source(), at.table().schema(), at.table().name()});
            }
        }
        stage(dsl, NODE_METADATA_UNREADABLE, rows);
    }

    /**
     * Every callable: the table-valued functions the table census reached, and the routines that are
     * no table, procedures and scalar or void functions, which it cannot reach. A routine is staged
     * where its schema is one a table registered, the rows' foreign keys needing it, and never over a
     * table-valued function of the same name. Staged together with their parameters, one stage
     * table each holding both kinds.
     */
    private static void routines(DSLContext dsl, JooqCatalog jooq, List<TableAt> tables, String entryName) {
        var routines = new ArrayList<Object[]>();
        var parameters = new ArrayList<Object[]>();
        for (TableAt at : functionsOf(tables)) {
            var call = jooq.routineCallFactsOf(at.table());
            routines.add(new Object[] {at.source(), at.schema(), at.name(), "FUNCTION", call.routinesClassFqn(),
                call.methodName()});
            for (int i = 0; i < call.parameters().size(); i++) {
                var parameter = call.parameters().get(i);
                parameters.add(new Object[] {at.source(), at.schema(), at.name(), i, parameter.javaName(),
                    parameter.bindingType(), elementClassOf(parameter.bindingType()),
                    deliveryOf(parameter.bindingType()), null});
            }
        }
        Set<String> schemas = new LinkedHashSet<>();
        tables.forEach(at -> schemas.add(at.source() + " " + at.schema()));
        Set<String> tableValued = new LinkedHashSet<>();
        functionsOf(tables).forEach(at -> tableValued.add(at.source() + " " + at.schema() + " " + at.name()));
        // The catalog names a routine's schema package; its source is that package in this entry.
        for (var routine : jooq.executableRoutineFacts()) {
            String source = sourceName(entryName, routine.schemaPackage());
            if (!schemas.contains(source + " " + routine.schemaName())
                    || tableValued.contains(source + " " + routine.schemaName() + " " + routine.sqlName())) {
                continue;
            }
            routines.add(new Object[] {source, routine.schemaName(), routine.sqlName(),
                routine.returnsValue() ? "FUNCTION" : "PROCEDURE", routine.routinesClassFqn(),
                routine.methodName()});
            for (int i = 0; i < routine.parameters().size(); i++) {
                var parameter = routine.parameters().get(i);
                parameters.add(new Object[] {source, routine.schemaName(), routine.sqlName(), i,
                    parameter.javaName(), parameter.bindingType(), elementClassOf(parameter.bindingType()),
                    deliveryOf(parameter.bindingType()), parameter.sqlName()});
            }
        }
        stage(dsl, ROUTINE, routines);
        stage(dsl, ROUTINE_PARAMETER, parameters);
    }

    /**
     * The class a routine parameter takes once an array is peeled off its binding type, a binary name
     * as {@link Class#getName} spells it: the component of an array of objects, the primitive's own
     * name for an array of primitives, and the type itself otherwise.
     */
    static String elementClassOf(String bindingType) {
        String component = bindingType;
        while (component.startsWith("[")) {
            component = component.substring(1);
        }
        if (component.equals(bindingType)) {
            return bindingType;
        }
        if (component.startsWith("L") && component.endsWith(";")) {
            return component.substring(1, component.length() - 1);
        }
        return switch (component) {
            case "Z" -> "boolean";
            case "B" -> "byte";
            case "C" -> "char";
            case "S" -> "short";
            case "I" -> "int";
            case "J" -> "long";
            case "F" -> "float";
            case "D" -> "double";
            default -> throw new IllegalArgumentException("not a binary type name: " + bindingType);
        };
    }

    /** How a routine parameter takes its element: MANY for an array, DIRECT for one value. */
    static String deliveryOf(String bindingType) {
        return bindingType.startsWith("[") ? "MANY" : "DIRECT";
    }

    /**
     * The database enum a bound Java enum stands for, read off its first constant: jOOQ generates
     * every constant as an {@link EnumType}, which carries the catalog coordinate the class name
     * alone does not. Null where the type is not one of those, which is guarded because
     * {@code getEnumConstants} can return an empty array rather than because a catalog reaches it.
     */
    private static EnumType enumTypeOf(Field<?> field) {
        Object[] constants = field.getType().getEnumConstants();
        return constants != null && constants.length > 0 && constants[0] instanceof EnumType type
            ? type
            : null;
    }

    /** The schema the bound database enum lives in, or null where the binding names no coordinate. */
    private static String enumSchemaOf(Field<?> field) {
        EnumType type = enumTypeOf(field);
        return type == null || type.getSchema() == null ? null : type.getSchema().getName();
    }

    /** The bound database enum's own name, or null where the binding names no coordinate. */
    private static String enumTypeNameOf(Field<?> field) {
        EnumType type = enumTypeOf(field);
        return type == null ? null : type.getName();
    }

    /**
     * Which graph read the sources this family is keyed by.
     *
     * <p>Two rows per catalog source, in the order their keys require. The registry row says the
     * source exists at all, which every source-keyed fact hangs a foreign key on and which the
     * membership row below references in turn.
     *
     * <p>The {@code sql_} family keys on the source and not on the graph, so a graph-scoped reader
     * reaches it through this relation, and every view over the catalog joins it, so this gatherer
     * writes it itself. Absent, the catalog is captured and every graph-scoped view over it
     * returns nothing, which reads as a capture that did not run.
     */
    private static Set<String> graphSources(DSLContext dsl, String graphName, List<String> sources,
                                            boolean read) {
        // Only where it is missing: the registry row is shared, and a reading changes nothing it
        // says. A source seen and not read has its row already.
        Set<String> inserted = read ? register(dsl, sources) : Set.of();

        if (graphName == null) {
            return inserted;
        }
        var t = STORE_GRAPH_SOURCE;
        var membership = sources.stream().collect(Rows.toRowList(
            source -> val(graphName, t.GRAPH_NAME),
            source -> val(source, t.SOURCE_NAME)));
        BindBatch.execute(dsl, membership, markers ->
            dsl.insertInto(t, t.GRAPH_NAME, t.SOURCE_NAME)
                .values(markers)
                .onDuplicateKeyIgnore());
        return inserted;
    }

    /**
     * The catalog sources this graph has stopped claiming: a package no longer configured, one the
     * catalog no longer has a table under, or every one of them where no package is configured.
     *
     * <p>Scoped to the kind this gatherer owns, the schema files and classpath entries having
     * memberships in the same relation that a reading of the catalog has nothing to say about.
     * Only the claim goes. The source and its {@code sql_} rows are what the store holds for that
     * package whoever reads it, so they stay until the registry drops the source; this graph just
     * stops seeing them.
     */
    private static void dropMembership(DSLContext dsl, String graphName, Set<String> claimed) {
        if (graphName == null) {
            return;
        }
        var m = STORE_GRAPH_SOURCE;
        var s = STORE_SOURCE;
        var scope = m.GRAPH_NAME.eq(graphName)
            .and(m.SOURCE_NAME.in(dsl.select(s.SOURCE_NAME).from(s)
                .where(s.SOURCE_KIND.eq(JOOQ_SCHEMA))));
        if (!claimed.isEmpty()) {
            scope = scope.and(m.SOURCE_NAME.notIn(claimed));
        }
        dsl.deleteFrom(m).where(scope).execute();
    }

    /**
     * Every type a table's generated record <em>is</em>, itself excluded: the superclass chain and
     * every interface reachable from it.
     *
     * <p>Captured rather than derived, and that is the one thing to know before reading it. The
     * chain above a generated record runs through jOOQ's own runtime classes, which a graph's
     * census reads only where the build declares the jOOQ jar, so the code family's edges may stop
     * at the jar's edge. This walk holds the record {@link Class} itself, so it is the only reader
     * that can state the closure whatever the classpath holds.
     */
    private static void recordSupertypes(DSLContext dsl, List<TableAt> tables) {
        var rows = new ArrayList<Object[]>();
        for (TableAt at : tables) {
            Class<?> recordClass = at.table().getRecordType();
            if (recordClass == null || recordClass.getName().equals("org.jooq.Record")) {
                continue;
            }
            var seen = new LinkedHashSet<Class<?>>();
            collectSupertypes(recordClass, seen);
            seen.remove(recordClass);
            seen.forEach(supertype -> rows.add(new Object[] {at.source(), at.schema(), at.name(),
                supertype.getName()}));
        }
        // Every column is a key column, so a row that is still true is the row that is already
        // there and the merge has nothing on it to update.
        stage(dsl, RECORD_SUPERTYPE, rows);
    }

    /** The closure above one class: its interfaces, their interfaces, and its superclass chain. */
    private static void collectSupertypes(Class<?> cls, Set<Class<?>> out) {
        if (cls == null || !out.add(cls)) {
            return;
        }
        for (Class<?> each : cls.getInterfaces()) {
            collectSupertypes(each, out);
        }
        collectSupertypes(cls.getSuperclass(), out);
    }

    /**
     * The getter each column's generated record reads it through, the property Bean Validation
     * names it by. The name is the one jOOQ's default generator strategy writes ({@link RecordGetters#getterName}),
     * kept only where the live record class declares it, so a strategy that renames getters leaves
     * its columns without a row rather than with a guessed one.
     */
    private static void recordAccessors(DSLContext dsl, JooqCatalog jooq, List<TableAt> tables) {
        var rows = new ArrayList<Object[]>();
        for (TableAt at : tables) {
            Class<?> recordClass = at.table().getRecordType();
            if (recordClass == null || recordClass.getName().equals("org.jooq.Record")) {
                continue;
            }
            // The columns sql_column holds, which is what the foreign key references.
            var captured = new LinkedHashSet<String>();
            jooq.columnFactsOf(at.table()).forEach(column -> captured.add(column.sqlName()));
            for (Field<?> field : at.table().fields()) {
                if (!captured.contains(field.getName())) {
                    continue;
                }
                recordGetter(recordClass, field.getName(), field.getType())
                    .ifPresent(getter -> rows.add(new Object[] {at.source(), at.schema(), at.name(),
                        field.getName(), getter, RecordGetters.propertyName(getter)}));
            }
        }
        stage(dsl, COLUMN_RECORD_ACCESSOR, rows);
    }

    /**
     * The getter {@code recordClass} reads the column {@code sqlName} through, where it declares the
     * name jOOQ's default strategy writes as a public no-argument instance method returning a type the
     * column's Java type {@code columnType} is assignable to. The return-type check is also what
     * rejects a name jOOQ disambiguated against a method {@link org.jooq.Record} already has.
     */
    static java.util.Optional<String> recordGetter(Class<?> recordClass, String sqlName, Class<?> columnType) {
        String name = RecordGetters.getterName(sqlName);
        try {
            var method = recordClass.getMethod(name);
            if (java.lang.reflect.Modifier.isStatic(method.getModifiers())
                    || !method.getReturnType().isAssignableFrom(columnType)) {
                return java.util.Optional.empty();
            }
            return java.util.Optional.of(name);
        } catch (NoSuchMethodException e) {
            return java.util.Optional.empty();
        }
    }

    /** The Java enum a column binds to, which is a fact about the generated code and not the table. */
    private static void enumBindings(DSLContext dsl, List<TableAt> tables) {
        Map<String, TableAt> byClass = new LinkedHashMap<>();
        Map<String, Field<?>> fieldByClass = new LinkedHashMap<>();
        for (TableAt at : tables) {
            for (Field<?> field : at.table().fields()) {
                if (field.getType().isEnum()) {
                    String key = at.source() + " " + field.getType().getName();
                    byClass.putIfAbsent(key, at);
                    fieldByClass.putIfAbsent(key, field);
                }
            }
        }
        var rows = new ArrayList<Object[]>();
        for (String key : byClass.keySet()) {
            Field<?> field = fieldByClass.get(key);
            rows.add(new Object[] {byClass.get(key).source(), field.getType().getName(), enumSchemaOf(field),
                enumTypeNameOf(field)});
        }
        stage(dsl, ENUM_BINDING, rows);
        enumLiterals(dsl, byClass.keySet().stream()
            .map(key -> new EnumAt(byClass.get(key).source(), fieldByClass.get(key).getType()))
            .toList());
    }

    /** The number classes the columns bind to, which only the loaded class can say. */
    private static void numberBindings(DSLContext dsl, List<TableAt> tables) {
        var rows = new ArrayList<Object[]>();
        for (TableAt at : tables) {
            for (Field<?> field : at.table().fields()) {
                if (Number.class.isAssignableFrom(field.getType())) {
                    rows.add(new Object[] {at.source(), field.getType().getName()});
                }
            }
        }
        stage(dsl, NUMBER_BINDING, rows);
    }

    /** A bound enum class and the source it was reached through. */
    private record EnumAt(String source, Class<?> enumClass) {}

    /**
     * Each bound enum's constants, with the value the database stores for each: the literal of a
     * jOOQ-generated {@link EnumType}, the name of a converter-bound Java enum.
     */
    private static void enumLiterals(DSLContext dsl, List<EnumAt> enums) {
        var rows = new ArrayList<Object[]>();
        for (EnumAt at : enums) {
            for (Object constant : at.enumClass().getEnumConstants()) {
                var e = (Enum<?>) constant;
                rows.add(new Object[] {at.source(), at.enumClass().getName(), e.name(),
                    constant instanceof EnumType type ? type.getLiteral() : e.name(), e.ordinal()});
            }
        }
        stage(dsl, ENUM_BINDING_LITERAL, rows);
    }

    // ----------------------------------------------------------------------- stage, prune, merge

    /**
     * One relation this gatherer writes, as its stage writes it: its primary key, the columns a row
     * cannot change in place, and the columns staged, which are every column the reading states. A
     * column a later stage writes, or the database generates, is not among them, so the merge
     * neither nulls nor rewrites it.
     */
    private record Level(Table<?> target, List<Field<?>> key, List<Field<?>> identity,
                         List<Field<?>> columns) {}

    /**
     * The level of {@code target}, staging {@code columns} in the order its rows hold them; its
     * identity is its key and {@code held}, the columns a dependent's foreign key holds besides the
     * key, so a row changed there is deleted, its dependents with it, and inserted again.
     */
    private static Level level(Table<?> target, List<Field<?>> columns, Field<?>... held) {
        List<Field<?>> key = new ArrayList<>(target.getPrimaryKey().getFields());
        var identity = new ArrayList<>(key);
        identity.addAll(List.of(held));
        return new Level(target, List.copyOf(key), List.copyOf(identity), columns);
    }

    private static final Level SCHEMA = level(SQL_SCHEMA, List.of(SQL_SCHEMA.SOURCE_NAME,
        SQL_SCHEMA.TABLE_SCHEMA, SQL_SCHEMA.KEYS_CLASS_FQN, SQL_SCHEMA.TABLES_CLASS_FQN,
        SQL_SCHEMA.SCHEMA_PACKAGE, SQL_SCHEMA.CATALOG_PACKAGE));

    private static final Level TABLE = level(SQL_TABLE, List.of(SQL_TABLE.SOURCE_NAME, SQL_TABLE.TABLE_SCHEMA,
        SQL_TABLE.TABLE_NAME, SQL_TABLE.TABLE_TYPE, SQL_TABLE.JOOQ_NAME, SQL_TABLE.CLASS_FQN,
        SQL_TABLE.RECORD_CLASS_FQN, SQL_TABLE.DESCRIPTION));

    private static final Level RECORD_SUPERTYPE = level(SQL_TABLE_RECORD_SUPERTYPE, List.of(
        SQL_TABLE_RECORD_SUPERTYPE.SOURCE_NAME, SQL_TABLE_RECORD_SUPERTYPE.TABLE_SCHEMA,
        SQL_TABLE_RECORD_SUPERTYPE.TABLE_NAME, SQL_TABLE_RECORD_SUPERTYPE.SUPERTYPE_NAME));

    /** Its subtypes' foreign keys hold the kind, and a column's the generated name and value class. */
    private static final Level TABLE_FIELD = level(SQL_TABLE_FIELD, List.of(SQL_TABLE_FIELD.SOURCE_NAME,
            SQL_TABLE_FIELD.TABLE_SCHEMA, SQL_TABLE_FIELD.TABLE_NAME, SQL_TABLE_FIELD.FIELD_NAME,
            SQL_TABLE_FIELD.KIND, SQL_TABLE_FIELD.JOOQ_NAME, SQL_TABLE_FIELD.BINDING_TYPE),
        SQL_TABLE_FIELD.KIND, SQL_TABLE_FIELD.JOOQ_NAME, SQL_TABLE_FIELD.BINDING_TYPE);

    /**
     * Keyed by its key alone: a column whose kind, generated name or value class changed goes with
     * the field row its foreign key holds them on.
     */
    private static final Level COLUMN = level(SQL_COLUMN, List.of(SQL_COLUMN.SOURCE_NAME,
        SQL_COLUMN.TABLE_SCHEMA, SQL_COLUMN.TABLE_NAME, SQL_COLUMN.COLUMN_NAME, SQL_COLUMN.ORDINAL,
        SQL_COLUMN.JOOQ_NAME, SQL_COLUMN.SQL_TYPE, SQL_COLUMN.BINDING_TYPE, SQL_COLUMN.DATABASE_TYPE,
        SQL_COLUMN.NULLABLE, SQL_COLUMN.DEFAULTED, SQL_COLUMN.DECLARED_LENGTH, SQL_COLUMN.DESCRIPTION,
        SQL_COLUMN.KIND));

    private static final Level COLUMN_RECORD_ACCESSOR = level(SQL_COLUMN_RECORD_ACCESSOR, List.of(
        SQL_COLUMN_RECORD_ACCESSOR.SOURCE_NAME, SQL_COLUMN_RECORD_ACCESSOR.TABLE_SCHEMA,
        SQL_COLUMN_RECORD_ACCESSOR.TABLE_NAME, SQL_COLUMN_RECORD_ACCESSOR.COLUMN_NAME,
        SQL_COLUMN_RECORD_ACCESSOR.GETTER_NAME, SQL_COLUMN_RECORD_ACCESSOR.PROPERTY_NAME));

    private static final Level ENUM_BINDING = level(SQL_ENUM_BINDING, List.of(SQL_ENUM_BINDING.SOURCE_NAME,
        SQL_ENUM_BINDING.CLASS_FQN, SQL_ENUM_BINDING.TABLE_SCHEMA, SQL_ENUM_BINDING.TYPE_NAME));

    private static final Level NUMBER_BINDING = level(SQL_NUMBER_BINDING, List.of(
        SQL_NUMBER_BINDING.SOURCE_NAME, SQL_NUMBER_BINDING.CLASS_FQN));

    private static final Level ENUM_BINDING_LITERAL = level(SQL_ENUM_BINDING_LITERAL, List.of(
        SQL_ENUM_BINDING_LITERAL.SOURCE_NAME, SQL_ENUM_BINDING_LITERAL.CLASS_FQN,
        SQL_ENUM_BINDING_LITERAL.CONSTANT_NAME, SQL_ENUM_BINDING_LITERAL.LITERAL,
        SQL_ENUM_BINDING_LITERAL.ORDINAL));

    /**
     * The primary key's foreign key holds the type. Whether the key identifies a row is not staged:
     * {@link RowIdentifyingKeys} writes it afterwards, so a merge writing it would null it first.
     */
    private static final Level CONSTRAINT = level(SQL_CONSTRAINT, List.of(SQL_CONSTRAINT.SOURCE_NAME,
            SQL_CONSTRAINT.TABLE_SCHEMA, SQL_CONSTRAINT.TABLE_NAME, SQL_CONSTRAINT.CONSTRAINT_NAME,
            SQL_CONSTRAINT.CONSTRAINT_TYPE, SQL_CONSTRAINT.JOOQ_NAME, SQL_CONSTRAINT.KEY_POSITION),
        SQL_CONSTRAINT.CONSTRAINT_TYPE);

    private static final Level CONSTRAINT_COLUMN = level(SQL_CONSTRAINT_COLUMN, List.of(
        SQL_CONSTRAINT_COLUMN.SOURCE_NAME, SQL_CONSTRAINT_COLUMN.TABLE_SCHEMA, SQL_CONSTRAINT_COLUMN.TABLE_NAME,
        SQL_CONSTRAINT_COLUMN.CONSTRAINT_NAME, SQL_CONSTRAINT_COLUMN.POSITION, SQL_CONSTRAINT_COLUMN.COLUMN_NAME));

    private static final Level PRIMARY_KEY = level(SQL_PRIMARY_KEY, List.of(SQL_PRIMARY_KEY.SOURCE_NAME,
        SQL_PRIMARY_KEY.TABLE_SCHEMA, SQL_PRIMARY_KEY.TABLE_NAME, SQL_PRIMARY_KEY.CONSTRAINT_NAME,
        SQL_PRIMARY_KEY.CONSTRAINT_TYPE));

    /** Its columns' foreign key holds the constraint it references. */
    private static final Level REFERENTIAL_CONSTRAINT = level(SQL_REFERENTIAL_CONSTRAINT, List.of(
            SQL_REFERENTIAL_CONSTRAINT.SOURCE_NAME, SQL_REFERENTIAL_CONSTRAINT.TABLE_SCHEMA,
            SQL_REFERENTIAL_CONSTRAINT.TABLE_NAME, SQL_REFERENTIAL_CONSTRAINT.CONSTRAINT_NAME,
            SQL_REFERENTIAL_CONSTRAINT.REFERENCED_SOURCE_NAME, SQL_REFERENTIAL_CONSTRAINT.REFERENCED_SCHEMA,
            SQL_REFERENTIAL_CONSTRAINT.REFERENCED_TABLE, SQL_REFERENTIAL_CONSTRAINT.REFERENCED_CONSTRAINT_NAME),
        SQL_REFERENTIAL_CONSTRAINT.REFERENCED_SOURCE_NAME, SQL_REFERENTIAL_CONSTRAINT.REFERENCED_SCHEMA,
        SQL_REFERENTIAL_CONSTRAINT.REFERENCED_TABLE, SQL_REFERENTIAL_CONSTRAINT.REFERENCED_CONSTRAINT_NAME);

    private static final Level REFERENTIAL_CONSTRAINT_COLUMN = level(SQL_REFERENTIAL_CONSTRAINT_COLUMN, List.of(
        SQL_REFERENTIAL_CONSTRAINT_COLUMN.SOURCE_NAME, SQL_REFERENTIAL_CONSTRAINT_COLUMN.TABLE_SCHEMA,
        SQL_REFERENTIAL_CONSTRAINT_COLUMN.TABLE_NAME, SQL_REFERENTIAL_CONSTRAINT_COLUMN.CONSTRAINT_NAME,
        SQL_REFERENTIAL_CONSTRAINT_COLUMN.POSITION, SQL_REFERENTIAL_CONSTRAINT_COLUMN.REFERENCED_SOURCE_NAME,
        SQL_REFERENTIAL_CONSTRAINT_COLUMN.REFERENCED_SCHEMA, SQL_REFERENTIAL_CONSTRAINT_COLUMN.REFERENCED_TABLE,
        SQL_REFERENTIAL_CONSTRAINT_COLUMN.REFERENCED_CONSTRAINT_NAME,
        SQL_REFERENTIAL_CONSTRAINT_COLUMN.REFERENCED_POSITION));

    private static final Level TABLE_REFERENCE = level(SQL_TABLE_REFERENCE, List.of(
        SQL_TABLE_REFERENCE.SOURCE_NAME, SQL_TABLE_REFERENCE.TABLE_SCHEMA, SQL_TABLE_REFERENCE.TABLE_NAME,
        SQL_TABLE_REFERENCE.REFERENCED_SOURCE_NAME, SQL_TABLE_REFERENCE.REFERENCED_SCHEMA,
        SQL_TABLE_REFERENCE.REFERENCED_TABLE, SQL_TABLE_REFERENCE.CONSTRAINTS));

    private static final Level INDEX = level(SQL_INDEX, List.of(SQL_INDEX.SOURCE_NAME, SQL_INDEX.TABLE_SCHEMA,
        SQL_INDEX.TABLE_NAME, SQL_INDEX.INDEX_NAME));

    private static final Level INDEX_COLUMN = level(SQL_INDEX_COLUMN, List.of(SQL_INDEX_COLUMN.SOURCE_NAME,
        SQL_INDEX_COLUMN.TABLE_SCHEMA, SQL_INDEX_COLUMN.TABLE_NAME, SQL_INDEX_COLUMN.INDEX_NAME,
        SQL_INDEX_COLUMN.POSITION, SQL_INDEX_COLUMN.COLUMN_NAME));

    private static final Level EMBEDDABLE_COLUMN = level(SQL_EMBEDDABLE_COLUMN, List.of(
        SQL_EMBEDDABLE_COLUMN.SOURCE_NAME, SQL_EMBEDDABLE_COLUMN.TABLE_SCHEMA, SQL_EMBEDDABLE_COLUMN.TABLE_NAME,
        SQL_EMBEDDABLE_COLUMN.EMBEDDABLE_NAME, SQL_EMBEDDABLE_COLUMN.POSITION, SQL_EMBEDDABLE_COLUMN.COLUMN_NAME,
        SQL_EMBEDDABLE_COLUMN.KIND));

    private static final Level NODE_METADATA = level(SQL_NODE_METADATA, List.of(SQL_NODE_METADATA.SOURCE_NAME,
        SQL_NODE_METADATA.TABLE_SCHEMA, SQL_NODE_METADATA.TABLE_NAME, SQL_NODE_METADATA.TYPE_ID));

    private static final Level NODE_KEY_COLUMN = level(SQL_NODE_KEY_COLUMN, List.of(
        SQL_NODE_KEY_COLUMN.SOURCE_NAME, SQL_NODE_KEY_COLUMN.TABLE_SCHEMA, SQL_NODE_KEY_COLUMN.TABLE_NAME,
        SQL_NODE_KEY_COLUMN.POSITION, SQL_NODE_KEY_COLUMN.COLUMN_NAME));

    private static final Level NODE_LEGACY_KEY_COLUMN = level(SQL_NODE_LEGACY_KEY_COLUMN, List.of(
        SQL_NODE_LEGACY_KEY_COLUMN.SOURCE_NAME, SQL_NODE_LEGACY_KEY_COLUMN.TABLE_SCHEMA,
        SQL_NODE_LEGACY_KEY_COLUMN.TABLE_NAME, SQL_NODE_LEGACY_KEY_COLUMN.POSITION,
        SQL_NODE_LEGACY_KEY_COLUMN.COLUMN_NAME));

    private static final Level NODE_METADATA_UNREADABLE = level(SQL_NODE_METADATA_UNREADABLE, List.of(
        SQL_NODE_METADATA_UNREADABLE.SOURCE_NAME, SQL_NODE_METADATA_UNREADABLE.TABLE_SCHEMA,
        SQL_NODE_METADATA_UNREADABLE.TABLE_NAME));

    private static final Level NODE_LEGACY_KEY_UNREADABLE = level(SQL_NODE_LEGACY_KEY_UNREADABLE, List.of(
        SQL_NODE_LEGACY_KEY_UNREADABLE.SOURCE_NAME, SQL_NODE_LEGACY_KEY_UNREADABLE.TABLE_SCHEMA,
        SQL_NODE_LEGACY_KEY_UNREADABLE.TABLE_NAME));

    private static final Level ROUTINE = level(SQL_ROUTINE, List.of(SQL_ROUTINE.SOURCE_NAME,
        SQL_ROUTINE.TABLE_SCHEMA, SQL_ROUTINE.ROUTINE_NAME, SQL_ROUTINE.ROUTINE_TYPE,
        SQL_ROUTINE.ROUTINES_CLASS_FQN, SQL_ROUTINE.ROUTINES_METHOD_NAME));

    private static final Level ROUTINE_PARAMETER = level(SQL_ROUTINE_PARAMETER, List.of(
        SQL_ROUTINE_PARAMETER.SOURCE_NAME, SQL_ROUTINE_PARAMETER.TABLE_SCHEMA, SQL_ROUTINE_PARAMETER.ROUTINE_NAME,
        SQL_ROUTINE_PARAMETER.POSITION, SQL_ROUTINE_PARAMETER.JOOQ_NAME, SQL_ROUTINE_PARAMETER.BINDING_TYPE,
        SQL_ROUTINE_PARAMETER.ELEMENT_CLASS, SQL_ROUTINE_PARAMETER.DELIVERY, SQL_ROUTINE_PARAMETER.SQL_NAME));

    /**
     * Every relation this gatherer writes, parents first, which is the order the merge takes and the
     * prune takes reversed. Listed rather than found by prefix: a relation staged above and not here
     * would never reach the store.
     */
    private static final List<Level> LEVELS = List.of(SCHEMA, TABLE, RECORD_SUPERTYPE, TABLE_FIELD, COLUMN,
        COLUMN_RECORD_ACCESSOR, ENUM_BINDING, NUMBER_BINDING, ENUM_BINDING_LITERAL, CONSTRAINT,
        CONSTRAINT_COLUMN, PRIMARY_KEY,
        REFERENTIAL_CONSTRAINT, REFERENTIAL_CONSTRAINT_COLUMN, TABLE_REFERENCE, INDEX, INDEX_COLUMN,
        EMBEDDABLE_COLUMN, NODE_METADATA, NODE_KEY_COLUMN, NODE_LEGACY_KEY_COLUMN, NODE_METADATA_UNREADABLE,
        NODE_LEGACY_KEY_UNREADABLE, ROUTINE, ROUTINE_PARAMETER);

    /**
     * Stages {@code rows} for {@code level}, each holding its columns' values in their order. A key
     * stated twice keeps the row stated last, as the upsert that wrote these relations did, rather
     * than failing the stage's key.
     */
    private static void stage(DSLContext dsl, Level level, List<Object[]> rows) {
        int[] key = level.key().stream().mapToInt(level.columns()::indexOf).toArray();
        var byKey = new LinkedHashMap<List<Object>, Object[]>();
        for (Object[] row : rows) {
            var values = new ArrayList<>(key.length);
            for (int at : key) {
                values.add(row[at]);
            }
            byKey.put(values, row);
        }
        RuleText.fill(dsl, level.target(), level.key(), level.columns(), new ArrayList<>(byKey.values()));
    }

    /**
     * Makes the relations of {@code sources} what this reading staged: the rows it no longer states
     * deleted, leaf to root, the rest merged, root to leaf, a row written only where it changed. The
     * sources are pruned as one slice, since a foreign key may reference a constraint of another
     * source the same reading opened.
     *
     * <p>Every key between these relations deletes downstream, so a row whose identity changed takes
     * what hangs off it with it, and the merge writes it and them again.
     *
     * <p>A source among {@code inserted}, whose registry row this reading inserted, holds no row yet.
     * Where every source is one, the staged rows are inserted and no prune or merge statement runs at
     * all; a reading of new sources beside held ones prunes the held ones alone and merges them all,
     * the new sources' rows matching nothing.
     */
    private static void prunedAndMerged(DSLContext dsl, Set<String> sources, Set<String> inserted) {
        var held = sources.stream().filter(source -> !inserted.contains(source)).toList();
        if (!held.isEmpty()) {
            for (Level level : LEVELS.reversed()) {
                RuleText.prune(dsl, level.target(), level.identity(),
                    level.target().field(SQL_TABLE.SOURCE_NAME.getName(), String.class).in(held));
            }
        }
        for (Level level : LEVELS) {
            RuleText.merge(dsl, level.target(), level.key(), level.identity(), level.columns(), held.isEmpty());
        }
    }

    // ----------------------------------------------------------------- reading the catalog's parts

    private static List<TableAt> tablesOf(JooqCatalog jooq, String entryName) {
        List<TableAt> tables = new ArrayList<>();
        for (JooqCatalog.TablesClassEntries tablesClass : jooq.tablesClassEntries()) {
            for (JooqCatalog.TableEntry entry : tablesClass.entries()) {
                Table<?> table = entry.table();
                tables.add(new TableAt(
                    sourceName(entryName, JooqCatalog.schemaPackageOf(table.getSchema()).orElse("")),
                    schemaOf(table), table.getName(), table, entry.javaFieldName(),
                    tablesClass.tablesClassFqn()));
            }
        }
        return tables;
    }

    /**
     * Every unique key of every table as a constraint, then every foreign key. One relation with
     * two sources, which is the grammar of a constraint rather than a merge of two ideas.
     */
    private static List<ConstraintAt> constraintsOf(JooqCatalog jooq, List<TableAt> tables) {
        List<ConstraintAt> constraints = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (TableAt at : tables) {
            UniqueKey<?> primary = at.table().getPrimaryKey();
            var keys = new LinkedHashSet<UniqueKey<?>>(at.table().getKeys());
            if (primary != null) {
                keys.add(primary);
            }
            int keyPosition = 0;
            for (UniqueKey<?> key : keys) {
                if (!seen.add(at.source() + " " + at.schema() + " " + at.name() + " " + key.getName())) {
                    continue;
                }
                constraints.add(new ConstraintAt(at, key.getName(),
                    key.equals(primary) ? "PRIMARY KEY" : "UNIQUE",
                    jooq.keyJavaConstantName(key).orElse(null), keyPosition++,
                    key.getFields().stream().map(Field::getName).toList()));
            }
            for (JooqCatalog.ForeignKeyFacts key : jooq.foreignKeyFactsOf(at.table())) {
                if (!seen.add(at.source() + " " + at.schema() + " " + at.name() + " " + key.constraintName())) {
                    continue;
                }
                constraints.add(new ConstraintAt(at, key.constraintName(), "FOREIGN KEY",
                    key.jooqName(), null, key.columns()));
            }
        }
        return constraints;
    }

    private static List<TableAt> schemasOf(List<TableAt> tables) {
        Map<String, TableAt> byKey = new LinkedHashMap<>();
        for (TableAt at : tables) {
            if (at.table().getSchema() != null) {
                byKey.putIfAbsent(at.source() + " " + at.schema(), at);
            }
        }
        return new ArrayList<>(byKey.values());
    }

    private static List<TableAt> functionsOf(List<TableAt> tables) {
        return tables.stream().filter(at -> at.table().getTableType().isFunction()).toList();
    }

    private static Set<String> sourceNames(List<TableAt> tables) {
        Set<String> sources = new LinkedHashSet<>();
        tables.forEach(at -> sources.add(at.source()));
        return sources;
    }

    private static Map<String, String> sourceByTable(List<TableAt> tables) {
        Map<String, String> byTable = new LinkedHashMap<>();
        tables.forEach(at -> byTable.put(at.schema() + "." + at.name(), at.source()));
        return byTable;
    }

    private static Map<String, Integer> declaredPositions(Table<?> table) {
        Map<String, Integer> positions = new LinkedHashMap<>();
        Field<?>[] declared = table.fields();
        for (int i = 0; i < declared.length; i++) {
            positions.put(declared[i].getName(), i);
        }
        return positions;
    }

    /**
     * The package of the catalog class a schema belongs to, the one a graph's {@code jooqPackage}
     * names; null where the schema has no catalog.
     */
    private static String catalogPackageOf(Schema schema) {
        var catalog = schema.getCatalog();
        return catalog == null ? null : catalog.getClass().getPackageName();
    }

    private static String schemaOf(Table<?> table) {
        return table.getSchema() == null ? "" : table.getSchema().getName();
    }

    /** A qualified table name as its schema and its table, the way the catalog spells it. */
    private static String[] split(String qualified) {
        int dot = qualified.indexOf('.');
        return dot < 0 ? new String[] {"", qualified}
            : new String[] {qualified.substring(0, dot), qualified.substring(dot + 1)};
    }

    private static List<Integer> indices(int size) {
        List<Integer> indexes = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            indexes.add(i);
        }
        return indexes;
    }

    private static String nullIfBlank(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
