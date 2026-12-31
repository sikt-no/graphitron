package no.sikt.graphitron.rewrite.fixtures.codegen;

import org.jooq.codegen.JavaGenerator;
import org.jooq.codegen.JavaWriter;
import org.jooq.meta.ColumnDefinition;
import org.jooq.meta.DataTypeDefinition;
import org.jooq.meta.Database;
import org.jooq.meta.DefaultDataTypeDefinition;
import org.jooq.meta.TableDefinition;

import java.util.List;
import java.util.Map;
import java.util.Locale;

/**
 * Custom jOOQ code generator for graphitron-rewrite test fixtures. Appends NodeId-metadata
 * constants ({@code __NODE_TYPE_ID} and {@code __NODE_KEY_COLUMNS}) to specific fixture tables
 * across the public, nodeidfixture, idreffixture and singleschema schemas, mimicking what Sikt's
 * {@code KjerneJooqGenerator} emits for NodeId-bearing tables in production.
 *
 * <p>The mapping is hard-coded in {@link #METADATA}. Tables outside the map generate as stock jOOQ
 * output. The point is that the rewrite's classifier is exercised against real generator output
 * rather than a hand-edited approximation of it, so jOOQ upgrades can't silently drift the
 * fixture away from the generator contract.
 *
 * <p>It also types the columns in {@link #CLIENT_GENERATORS} as client-side computed columns,
 * which open-source jOOQ neither configures nor emits; see {@link #generateTable} and
 * {@link #getJavaTypeReference}.
 *
 * <p>This class is loaded by the {@code jooq-codegen-maven} plugin in
 * {@code graphitron-sakila-db} and must therefore live in its own module (the plugin
 * runs in {@code generate-sources}, before the consuming module's own classes are compiled).
 */
public class NodeIdFixtureGenerator extends JavaGenerator {

    private record Metadata(String typeId, List<String> keyColumnFields, List<String> legacyKeyColumnFields) {
        Metadata(String typeId, List<String> keyColumnFields) {
            this(typeId, keyColumnFields, null);
        }
    }

    /**
     * Fixture tables that should gain NodeId metadata. Table SQL name (lowercase) → (typeId,
     * key-column Java field names, and optionally the legacy key-column field names published as
     * {@code __NODE_LEGACY_KEY_COLUMNS}). Key columns are referenced off the generated table singleton
     * (e.g. {@code BAR.ID_1}); the field names here are the Java constants jOOQ emits for each
     * column (uppercase of the SQL column name).
     */
    private static final Map<String, Metadata> METADATA = Map.ofEntries(
        Map.entry("bar", new Metadata("Bar", List.of("ID_1", "ID_2"))),
        Map.entry("baz", new Metadata("Baz", List.of("ID"))),
        // A customized numeric typeId ("10154") distinct from any GraphQL type name. With a
        // @node type plus a nesting-projection @table type over this table, the decode helper must
        // resolve through the @node-only NodeIndex (decode<TypeName>) rather than off a typeId
        // suffix, since decode10154 is a name the encoder never emits. It also makes the raw column
        // and the encoded global ID visibly different values, which the shadowing rule leans on.
        // No other fixture has a numeric/custom typeId.
        Map.entry("shared_node", new Metadata("10154", List.of("ID"))),
        // A shared typeId across two tables. Nodehood can be inferred from metadata plus
        // `implements Node`, so two types over these tables collide on typeId without either one
        // naming a value — the shape the typeId-uniqueness reduction must catch by itself, and the
        // shape a mass promotion over a table family would produce. Every other typeId here is
        // distinct, so without this pair an inferred collision cannot be written at all.
        Map.entry("collide_a", new Metadata("195", List.of("KEY_A"))),
        Map.entry("collide_b", new Metadata("195", List.of("KEY_B"))),
        // Metadata keyed on a column other than the table's own `id` column, so the shadowed
        // column is not a key column: the encoded id is over KEY_X and `id` is reachable only
        // through @field.
        Map.entry("keyed_elsewhere", new Metadata("KeyedElsewhere", List.of("KEY_X"))),
        // Keyed off a unique column beside the primary key, so the published tier and the primary
        // key name different columns.
        Map.entry("published_elsewhere", new Metadata("PublishedElsewhere", List.of("CODE"))),
        Map.entry("studieprogram", new Metadata("Studieprogram", List.of("STUDIEPROGRAM_ID"))),
        // The single-schema fixture's node table, the root-package counterpart of baz.
        Map.entry("solo_parent", new Metadata("SoloParent", List.of("PARENT_ID"))),
        // Composite-PK NodeType in the public (sakila-derived) schema, used by
        // GraphQLQueryTest's filmActorByNodeId round-trip for the LookupArg.DecodedRecord
        // arm. PK column order matches `init.sql`'s declaration: actor_id first, film_id second.
        Map.entry("film_actor", new Metadata("FilmActor", List.of("ACTOR_ID", "FILM_ID"))),
        // Translated FK-target fixture. NodeId keys on PK_ID only; the table also
        // exposes a unique ALT_KEY column targeted by `child_ref.parent_alt_key`'s FK. The
        // FK's target column is not a key column, so a decoded id yields a value no child column
        // holds: the classifier's test surface for the translated FK-target arm (read-side filter
        // through a correlated EXISTS, refused on the write and @lookupKey rails).
        Map.entry("parent_node", new Metadata("ParentNode", List.of("PK_ID"))),
        // The execution-tier twins of the pair above, in the `public` schema, which the
        // graphitron-sakila-example generator execution reads. Same shape as `parent_node`
        // (node key PK_ID, FK targeting the unrelated unique ALT_KEY) plus a composite variant
        // whose node key is (PK_A, PK_B) while the child's FK targets the (ALT_A, ALT_B) unique
        // constraint. Table definitions and seed rows are in `init.sql`.
        Map.entry("xlat_parent", new Metadata("XlatParent", List.of("PK_ID"))),
        Map.entry("xlat_comp_parent", new Metadata("XlatCompParent", List.of("PK_A", "PK_B"))),
        // A code table in the `public` schema with metadata and no node type over it in the
        // execution schema, where a @table-only type names it: the execution-tier surface for a
        // @nodeId leaf decoding from catalog metadata. Table definitions and seed rows are in
        // `init.sql`.
        Map.entry("study_level", new Metadata("StudyLevel", List.of("CODE"))),
        // A published key of an array column, a bytea: a type over it that implements Node and carries
        // no @node is a node by this metadata alone, keyed on values Java compares by identity.
        Map.entry("cursor_blob_b", new Metadata("CursorBlobB", List.of("BLOB_KEY"))),
        // Arity > 22 rejection fixture. NodeIdLeafResolver.resolve rejects any
        // NodeType with > 22 key columns (jOOQ's typed Record/Row caps at Row22); this
        // 23-column composite-PK table is the smallest case that exercises that guard.
        Map.entry("too_wide", new Metadata("TooWide", List.of(
            "K1",  "K2",  "K3",  "K4",  "K5",  "K6",  "K7",  "K8",
            "K9",  "K10", "K11", "K12", "K13", "K14", "K15", "K16",
            "K17", "K18", "K19", "K20", "K21", "K22", "K23"))),
        // Multi-hop @reference on @nodeId, identity-carrying lift fixture.
        // level_a is the NodeType target reached via the chain
        // level_c -> level_b -> level_a (FK on (s, k1, k2) then FK on (k1, k2)),
        // both adjacent pairs satisfying the lift predicate so the terminal hop's
        // source-side tuple lifts back to level_c.(k1, k2) on the parent table.
        Map.entry("level_a", new Metadata("LevelA", List.of("K1", "K2"))),
        // Translating-chain fixture: lift_fail_a has the same arity-2 NodeType key
        // shape, but the lift_fail_b -> lift_fail_a FK uses (a_k1, a_k2) which do not
        // appear in lift_fail_b's column list when traversed from lift_fail_c (which
        // only carries fk_b). Nothing carries forward past hop[0], so the node key lands
        // on no lift_fail_c column and the predicate binds remotely inside an EXISTS.
        Map.entry("lift_fail_a", new Metadata("LiftFailA", List.of("K1", "K2"))),
        // Permutation fixture: reordered_pk_parent declares its PK as
        // (pk_a, pk_b, pk_c) — the order we publish as __NODE_KEY_COLUMNS. The
        // reordered_fk_child FK references reordered_pk_parent(pk_b, pk_c, pk_a) in a
        // *different* order. NodeId encode/decode follows __NODE_KEY_COLUMNS; the FK's
        // declared target order is different. The resolver's DirectFk arm permutes the
        // lifted source columns into __NODE_KEY_COLUMNS order so the emitter's
        // positional bind between decoded keys and liftedSourceColumns stays correct.
        // Test surface: NodeIdPipelineTest.InputFieldFkTargetNodeIdCase
        // .FK_TARGET_REORDERED_KEY_PERMUTATION_DIRECT_FK.
        Map.entry("reordered_pk_parent", new Metadata("ReorderedPkParent", List.of("PK_A", "PK_B", "PK_C"))),
        // Half the pair: a type id and no key-columns array, which the catalog records as an
        // attempt at node metadata that failed. A null key list emits no __NODE_KEY_COLUMNS.
        Map.entry("node_metadata_half", new Metadata("NodeMetadataHalf", null)),
        // Another table's column in the array: an element holding a period is emitted as written,
        // so this one is film's own field rather than this table's film_id.
        Map.entry("node_metadata_foreign", new Metadata("NodeMetadataForeign",
            List.of("no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film.FILM.FILM_ID"))),
        // A legacy key shape: ids were encoded from (era, id) before era left the key.
        Map.entry("node_legacy_keyed", new Metadata("NodeLegacyKeyed", List.of("ID"), List.of("ERA", "ID"))),
        // A legacy array naming another table's column, which the catalog records as unusable.
        Map.entry("node_legacy_foreign", new Metadata("NodeLegacyForeign", List.of("ID"),
            List.of("no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film.FILM.FILM_ID", "ID")))
    );

    /**
     * Appends a column's generator to its type, so the generated {@code DataType} reports
     * {@code computedOnClient()} as a commercial-distribution catalog's does. The location is
     * spelled out because a {@code DataType} given only a generator defaults to {@code SERVER}.
     * Types without a generator keep the stock reference.
     */
    @Override
    protected String getJavaTypeReference(Database db, DataTypeDefinition type, JavaWriter out) {
        String reference = super.getJavaTypeReference(db, type, out);
        if (type.getGenerator() == null) {
            return reference;
        }
        return reference
            + ".generatedAlwaysAs(" + type.getGenerator() + ")"
            + ".generationLocation(org.jooq.impl.QOM.GenerationLocation.CLIENT)"
            + ".generationOption(org.jooq.impl.QOM.GenerationOption.VIRTUAL)";
    }

    /**
     * Fixture columns typed as client-side computed columns: table SQL name (lowercase) → column
     * SQL name (lowercase) → the generator expression. A commercial-distribution catalog gets this
     * from a {@code <forcedType>} carrying a {@code <generator>}; open-source jooq-meta drops such a
     * forced type at configuration, so the designation lives here, beside {@link #METADATA}.
     */
    private static final Map<String, Map<String, String>> CLIENT_GENERATORS = Map.of(
        "display_name_person", Map.of("display_name", "new " + DisplayNameGenerator.class.getName() + "()"),
        "display_name_account", Map.of("display_name", "new " + DisplayNameGenerator.class.getName() + "()")
    );

    /**
     * Sets the configured generator on each {@link #CLIENT_GENERATORS} column's resolved type, as a
     * matching {@code <forcedType>} does in the commercial distribution. The resolved type is
     * cached per output file, so this is the instance the table class's {@code createField} call
     * takes its type text from, through {@link #getJavaTypeReference}.
     */
    @Override
    protected void generateTable(TableDefinition table, JavaWriter out) {
        var generators = CLIENT_GENERATORS.getOrDefault(table.getOutputName().toLowerCase(Locale.ROOT), Map.of());
        for (ColumnDefinition column : table.getColumns()) {
            String generator = generators.get(column.getOutputName().toLowerCase(Locale.ROOT));
            if (generator == null) {
                continue;
            }
            if (!(column.getType(resolver(out)) instanceof DefaultDataTypeDefinition type)) {
                throw new IllegalStateException("Cannot set a generator on " + column.getQualifiedName()
                    + ": its resolved type is not a DefaultDataTypeDefinition");
            }
            type.generator(generator);
        }
        super.generateTable(table, out);
    }

    @Override
    protected void generateTableClassFooter(TableDefinition table, JavaWriter out) {
        super.generateTableClassFooter(table, out);
        Metadata meta = METADATA.get(table.getOutputName().toLowerCase(Locale.ROOT));
        if (meta == null) {
            return;
        }
        String singleton = table.getOutputName().toUpperCase(Locale.ROOT);
        out.println();
        out.println("public static final String __NODE_TYPE_ID = \"%s\";", meta.typeId());
        if (meta.keyColumnFields() == null) {
            return;
        }
        out.println(fieldArray("__NODE_KEY_COLUMNS", singleton, meta.keyColumnFields()));
        if (meta.legacyKeyColumnFields() != null) {
            out.println(fieldArray("__NODE_LEGACY_KEY_COLUMNS", singleton, meta.legacyKeyColumnFields()));
        }
    }

    /** A {@code Field<?>[]} constant; an element holding a period is emitted as written. */
    private static String fieldArray(String name, String singleton, List<String> fields) {
        StringBuilder keys = new StringBuilder("public static final org.jooq.Field<?>[] " + name + " = { ");
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) keys.append(", ");
            var key = fields.get(i);
            keys.append(key.contains(".") ? key : singleton + "." + key);
        }
        keys.append(" };");
        return keys.toString();
    }
}
