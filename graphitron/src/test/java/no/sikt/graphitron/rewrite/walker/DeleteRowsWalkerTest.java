package no.sikt.graphitron.rewrite.walker;

import graphql.language.SourceLocation;
import no.sikt.graphitron.rewrite.model.ColumnWriteBound;
import com.palantir.javapoet.ClassName;
import no.sikt.graphitron.rewrite.ArgConditionRef;
import no.sikt.graphitron.model.jooq.JooqCatalog;
import no.sikt.graphitron.rewrite.model.CallSiteExtraction;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.DeleteRows;
import no.sikt.graphitron.rewrite.model.DmlReturnExpression;
import no.sikt.graphitron.rewrite.model.FilterBinding;
import no.sikt.graphitron.rewrite.model.InputArgRef;
import no.sikt.graphitron.rewrite.model.KeyColumn;
import no.sikt.graphitron.rewrite.model.MutationField;
import no.sikt.graphitron.rewrite.model.OperationMember;
import no.sikt.graphitron.model.diagnostics.DeleteRowsError;
import no.sikt.graphitron.rewrite.model.HelperRef;
import no.sikt.graphitron.rewrite.model.InputField;
import no.sikt.graphitron.model.diagnostics.MatchedKey;
import no.sikt.graphitron.model.diagnostics.Rejection;
import no.sikt.graphitron.model.jooq.TableRef;
import no.sikt.graphitron.rewrite.model.WalkerResult;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_JOOQ_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit coverage for {@link DeleteRowsWalker}: the PK-or-UK identification and the
 * every-column-is-WHERE projection over already-classified {@link InputField} permits, plus the
 * {@code multiRow} → {@link DeleteRows.Broadcast} arm. Uses the same real fixture catalogs as
 * {@code UpdateRowsWalkerTest} so the jOOQ {@code getPrimaryKey()} / {@code getKeys()} metadata is
 * genuine:
 * <ul>
 *   <li>{@code public} ({@link #PUBLIC}): {@code film} (single PK {@code film_id}, no UK),
 *       {@code film_actor} (composite PK {@code (actor_id, film_id)}), {@code film_list}
 *       (keyless).</li>
 *   <li>{@code nodeidfixture} ({@link #DEFAULT_JOOQ_PACKAGE}): {@code parent_node} (PK {@code pk_id} plus a
 *       non-PK {@code UNIQUE} on {@code alt_key}), {@code bar} (composite PK
 *       {@code (id_1, id_2)}).</li>
 * </ul>
 *
 * <p>The contrast with UPDATE is the load-bearing point: DELETE has no SET partition, so every
 * admitted column is a WHERE filter ({@link DeleteRows#whereColumns()}), a PK-only input admits
 * (no {@code NoSetFields}), a composite carrier never straddles (no {@code MixedCarrierKeyMembership}),
 * and {@code multiRow} turns an under-keyed input into a {@link DeleteRows.Broadcast} instead of a
 * rejection. The one column not filtered on is a node id's beyond a whole matched key, which is
 * dropped ({@link DeleteRows#droppedColumns()}).
 *
 * <p>The arm is the reading of a key that matches no row: a covered key yields
 * {@link DeleteRows.IdempotentByPrimaryKey} by default, which admits only an input binding exactly
 * the primary key, and {@link DeleteRows.FailOnMissing} under {@code failOnMissing: true}, which
 * admits any covered key with extra filter columns.
 */
@UnitTier
class DeleteRowsWalkerTest {

    private final DeleteRowsWalker walker = new DeleteRowsWalker();
    private final JooqCatalog PUBLIC = new JooqCatalog(DEFAULT_JOOQ_PACKAGE);
    private final JooqCatalog NODE_FIXTURE_CATALOG = new JooqCatalog(DEFAULT_JOOQ_PACKAGE);

    @Test
    void failOnMissing_pkMatchWithExtraColumns_everyColumnLandsInWhere() {
        var result = walker.walk(null, table("film"), List.of(
            columnField("filmId", col(PUBLIC, "film", "film_id")),
            columnField("title", col(PUBLIC, "film", "title")),
            columnField("description", col(PUBLIC, "film", "description"))
        ), PUBLIC, false, true, "input", DeleteRowsWalker.EchoColumns.NONE);

        var carrier = (DeleteRows.FailOnMissing) ok(result);
        assertThat(carrier.matchedKey()).isInstanceOf(MatchedKey.PrimaryKey.class);
        assertThat(sqlNames(carrier.matchedKey().columns())).containsExactly("film_id");
        // Unlike UPDATE, the non-key columns are not partitioned into SET — they are additional
        // ANDed WHERE predicates, so whereColumns is every admitted input column.
        assertThat(carrier.whereColumns()).extracting(k -> k.targetColumn().sqlName())
            .containsExactlyInAnyOrder("film_id", "title", "description");
    }

    @Test
    void pkOnlyInput_admits_noNoSetFieldsAnalogue() {
        // A PK-only DELETE is the canonical single-row delete; UPDATE would reject this as
        // NoSetFields, but DELETE has no SET clause so it admits with the PK as the only filter.
        // By default it is idempotent; failOnMissing makes it strict over the same WHERE.
        var fields = List.<InputField>of(columnField("filmId", col(PUBLIC, "film", "film_id")));

        var idempotent = (DeleteRows.IdempotentByPrimaryKey) ok(walker.walk(null, table("film"), fields,
            PUBLIC, false, false, "input", DeleteRowsWalker.EchoColumns.NONE));
        assertThat(idempotent.whereColumns()).extracting(k -> k.targetColumn().sqlName()).containsExactly("film_id");

        var strict = (DeleteRows.FailOnMissing) ok(walker.walk(null, table("film"), fields,
            PUBLIC, false, true, "input", DeleteRowsWalker.EchoColumns.NONE));
        assertThat(strict.matchedKey()).isInstanceOf(MatchedKey.PrimaryKey.class);
        assertThat(strict.whereColumns()).extracting(k -> k.targetColumn().sqlName()).containsExactly("film_id");
    }

    @Test
    void failOnMissing_ukMatch_pkNotCovered_succeedsWithUniqueKey() {
        var result = walker.walk(null, table("parent_node"), List.of(
            columnField("altKey", col(NODE_FIXTURE_CATALOG, "parent_node", "alt_key"))
        ), NODE_FIXTURE_CATALOG, false, true, "input", DeleteRowsWalker.EchoColumns.NONE);

        var carrier = (DeleteRows.FailOnMissing) ok(result);
        assertThat(carrier.matchedKey()).isInstanceOf(MatchedKey.UniqueKey.class);
        assertThat(sqlNames(carrier.matchedKey().columns())).containsExactly("alt_key");
        assertThat(carrier.whereColumns()).extracting(k -> k.targetColumn().sqlName()).containsExactly("alt_key");
    }

    @Test
    void failOnMissing_pkPreferredTiebreaker_bothCovered_pkWins() {
        var result = walker.walk(null, table("parent_node"), List.of(
            columnField("pkId", col(NODE_FIXTURE_CATALOG, "parent_node", "pk_id")),
            columnField("altKey", col(NODE_FIXTURE_CATALOG, "parent_node", "alt_key"))
        ), NODE_FIXTURE_CATALOG, false, true, "input", DeleteRowsWalker.EchoColumns.NONE);

        var carrier = (DeleteRows.FailOnMissing) ok(result);
        assertThat(carrier.matchedKey()).isInstanceOf(MatchedKey.PrimaryKey.class);
        assertThat(sqlNames(carrier.matchedKey().columns())).containsExactly("pk_id");
        // alt_key is an extra WHERE predicate, not a SET column.
        assertThat(carrier.whereColumns()).extracting(k -> k.targetColumn().sqlName())
            .containsExactlyInAnyOrder("pk_id", "alt_key");
    }

    @Test
    void failOnMissing_compositePkMatch_throughCompositeNodeIdField_succeeds() {
        var result = walker.walk(null, table("bar"), List.of(
            compositeColumnField("ref", List.of(
                col(NODE_FIXTURE_CATALOG, "bar", "id_1"),
                col(NODE_FIXTURE_CATALOG, "bar", "id_2")))
        ), NODE_FIXTURE_CATALOG, false, true, "input", DeleteRowsWalker.EchoColumns.NONE);

        var carrier = (DeleteRows.FailOnMissing) ok(result);
        assertThat(carrier.matchedKey()).isInstanceOf(MatchedKey.PrimaryKey.class);
        assertThat(sqlNames(carrier.matchedKey().columns())).containsExactlyInAnyOrder("id_1", "id_2");
        // One SDL field produced two WHERE columns sharing the same sdlFieldName.
        assertThat(carrier.whereColumns()).hasSize(2);
        assertThat(carrier.whereColumns()).extracting(k -> k.sdlFieldName()).containsOnly("ref");
    }

    @Test
    void noKeyCovered_notMultiRow_rejectsWithNoUniqueKeyCoverage_eitherReading() {
        for (boolean failOnMissing : new boolean[] {false, true}) {
            var result = walker.walk(null, table("film"), List.of(
                columnField("title", col(PUBLIC, "film", "title")),
                columnField("description", col(PUBLIC, "film", "description"))
            ), PUBLIC, false, failOnMissing, "input", DeleteRowsWalker.EchoColumns.NONE);

            var err = only(result);
            assertThat(err).isInstanceOf(DeleteRowsError.NoUniqueKeyCoverage.class);
            var coverage = (DeleteRowsError.NoUniqueKeyCoverage) err;
            assertThat(coverage.table()).isEqualTo("film");
            assertThat(coverage.candidateKeys()).isNotEmpty();
            assertThat(coverage.message()).contains("multiRow: true");
        }
    }

    @Test
    void noKeyCovered_multiRow_succeedsWithBroadcast() {
        var result = walker.walk(null, table("film"), List.of(
            columnField("releaseYear", col(PUBLIC, "film", "release_year"))
        ), PUBLIC, true, false, "input", DeleteRowsWalker.EchoColumns.NONE);

        var carrier = ok(result);
        assertThat(carrier).isInstanceOf(DeleteRows.Broadcast.class);
        assertThat(carrier.whereColumns()).extracting(k -> k.targetColumn().sqlName()).containsExactly("release_year");
    }

    @Test
    void failOnMissing_noKeyCovered_multiRow_rejectsWithFailOnMissingNeedsKey() {
        // A broadcast names no key that could be missing, so there is nothing to fail on.
        var result = walker.walk(null, table("film"), List.of(
            columnField("releaseYear", col(PUBLIC, "film", "release_year"))
        ), PUBLIC, true, true, "input", DeleteRowsWalker.EchoColumns.NONE);

        var err = (DeleteRowsError.FailOnMissingNeedsKey) only(result);
        assertThat(err.table()).isEqualTo("film");
        assertThat(sqlNames(err.inputColumns())).containsExactly("release_year");
        assertThat(err.lspCode()).isEqualTo("graphitron.delete-rows.fail-on-missing-needs-key");
        assertThat(err.message()).contains("{release_year}", "failOnMissing");
    }

    @Test
    void pkCovered_multiRow_isMoot_isIdempotent() {
        // multiRow is an opt-in to broadcast; a covered key already proves single-row, so the
        // covered key decides the arm regardless of the flag.
        var result = walker.walk(null, table("film"), List.of(
            columnField("filmId", col(PUBLIC, "film", "film_id"))
        ), PUBLIC, true, false, "input", DeleteRowsWalker.EchoColumns.NONE);

        assertThat(ok(result)).isInstanceOf(DeleteRows.IdempotentByPrimaryKey.class);
    }

    @Test
    void ukCovered_multiRow_isMoot_rejectsLikeAnyUniqueKeyDelete() {
        var fields = List.<InputField>of(columnField("altKey", col(NODE_FIXTURE_CATALOG, "parent_node", "alt_key")));

        assertThat(only(walker.walk(null, table("parent_node"), fields, NODE_FIXTURE_CATALOG, true, false,
            "input", DeleteRowsWalker.EchoColumns.NONE)))
            .isInstanceOf(DeleteRowsError.IdempotentDeleteNeedsPrimaryKey.class);
        assertThat(ok(walker.walk(null, table("parent_node"), fields, NODE_FIXTURE_CATALOG, true, true,
            "input", DeleteRowsWalker.EchoColumns.NONE)))
            .isInstanceOf(DeleteRows.FailOnMissing.class);
    }

    @Test
    void tableWithNoKeys_notMultiRow_rejectsWithEmptyCandidates() {
        var result = walker.walk(null, table("film_list"), List.of(
            columnField("title", col(PUBLIC, "film_list", "title")),
            columnField("category", col(PUBLIC, "film_list", "category"))
        ), PUBLIC, false, false, "input", DeleteRowsWalker.EchoColumns.NONE);

        var err = only(result);
        assertThat(err).isInstanceOf(DeleteRowsError.NoUniqueKeyCoverage.class);
        assertThat(((DeleteRowsError.NoUniqueKeyCoverage) err).candidateKeys()).isEmpty();
    }

    @Test
    void tableWithNoKeys_multiRow_succeedsWithBroadcast() {
        var result = walker.walk(null, table("film_list"), List.of(
            columnField("title", col(PUBLIC, "film_list", "title"))
        ), PUBLIC, true, false, "input", DeleteRowsWalker.EchoColumns.NONE);

        assertThat(ok(result)).isInstanceOf(DeleteRows.Broadcast.class);
    }

    @Test
    void overrideConditionField_rejectsWithOverrideConditionNotSupported() {
        var loc = new SourceLocation(7, 3);
        var result = walker.walk(null, table("film"), List.of(
            conditionOwnedFieldAt("syntheticName", loc)
        ), PUBLIC, false, false, "input", DeleteRowsWalker.EchoColumns.NONE);

        var err = only(result);
        assertThat(err).isInstanceOf(DeleteRowsError.OverrideConditionNotSupported.class);
        var override = (DeleteRowsError.OverrideConditionNotSupported) err;
        assertThat(override.fieldName()).isEqualTo("syntheticName");
        assertThat(override.conditionLocation()).isEqualTo(loc);
    }

    @Test
    void unsupportedShapes_collectedAcrossLoopWithoutShortCircuit() {
        var result = walker.walk(null, table("film"), List.of(
            listNestingField("nested"),
            unboundField("orphan")
        ), PUBLIC, false, false, "input", DeleteRowsWalker.EchoColumns.NONE);

        var errors = errors(result);
        assertThat(errors).hasSize(2);
        assertThat(errors).allMatch(e -> e instanceof DeleteRowsError.UnsupportedInputFieldShape);
        assertThat(errors).extracting(e -> ((DeleteRowsError.UnsupportedInputFieldShape) e).fieldName())
            .containsExactlyInAnyOrder("nested", "orphan");
    }

    @Test
    void emptyBroadcast_rejectedByCompactConstructor() {
        // The walker never produces this (graphql-java rejects empty input types at parse time), but
        // the carrier's compact constructor makes "unfiltered DELETE" unrepresentable on the type.
        assertThatThrownBy(() -> new DeleteRows.Broadcast(List.of()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("unfiltered DELETE");
    }

    // --- the default reading: the IdempotentByPrimaryKey admission ---

    @Test
    void idempotent_pkOnlyInput_bindsTheKeyInKeyOrder() {
        // The input declares film_id before actor_id; film_actor's key is (actor_id, film_id).
        var result = walker.walk(null, table("film_actor"), List.of(
            columnField("filmId", col(PUBLIC, "film_actor", "film_id")),
            columnField("actorId", col(PUBLIC, "film_actor", "actor_id"))
        ), PUBLIC, false, false, "input", DeleteRowsWalker.EchoColumns.NONE);

        var carrier = (DeleteRows.IdempotentByPrimaryKey) ok(result);
        assertThat(sqlNames(carrier.key().columns())).containsExactly("actor_id", "film_id");
        assertThat(carrier.keyBinding()).extracting(KeyColumn::sdlFieldName).containsExactly("actorId", "filmId");
        assertThat(carrier.whereColumns()).isEqualTo(carrier.keyBinding());
    }

    @Test
    void idempotent_compositeNodeIdOverThePk_admits() {
        var result = walker.walk(null, table("bar"), List.of(
            compositeColumnField("ref", List.of(
                col(NODE_FIXTURE_CATALOG, "bar", "id_1"),
                col(NODE_FIXTURE_CATALOG, "bar", "id_2")))
        ), NODE_FIXTURE_CATALOG, false, false, "input", DeleteRowsWalker.EchoColumns.NONE);

        var carrier = (DeleteRows.IdempotentByPrimaryKey) ok(result);
        assertThat(carrier.keyBinding()).extracting(KeyColumn::decodeSlot).containsExactly(0, 1);
    }

    @Test
    void idempotent_nodeIdInterleavedWithPlainColumn_bindsInKeyOrderNotWhereOrder() {
        // split_key_child's key is (a, b, c). The node id contributes a and c (slots 0 and 1), the
        // plain field b, so the contribution order is a, c, b and the binding must reorder it.
        var result = walker.walk(null, table("split_key_child"), List.of(
            compositeColumnField("parent", List.of(
                col(PUBLIC, "split_key_child", "a"),
                col(PUBLIC, "split_key_child", "c"))),
            columnField("b", col(PUBLIC, "split_key_child", "b"))
        ), PUBLIC, false, false, "input", DeleteRowsWalker.EchoColumns.NONE);

        var carrier = (DeleteRows.IdempotentByPrimaryKey) ok(result);
        assertThat(carrier.keyBinding()).extracting(k -> k.targetColumn().sqlName()).containsExactly("a", "b", "c");
        assertThat(carrier.keyBinding()).extracting(KeyColumn::sdlFieldName).containsExactly("parent", "b", "parent");
        assertThat(carrier.keyBinding()).extracting(KeyColumn::decodeSlot).containsExactly(0, 0, 1);
    }

    @Test
    void idempotent_uniqueKeyOnly_rejects() {
        var result = walker.walk(null, table("parent_node"), List.of(
            columnField("altKey", col(NODE_FIXTURE_CATALOG, "parent_node", "alt_key"))
        ), NODE_FIXTURE_CATALOG, false, false, "input", DeleteRowsWalker.EchoColumns.NONE);

        var err = (DeleteRowsError.IdempotentDeleteNeedsPrimaryKey) only(result);
        assertThat(err.table()).isEqualTo("parent_node");
        assertThat(sqlNames(err.primaryKeyColumns())).containsExactly("pk_id");
        assertThat(sqlNames(err.inputColumns())).containsExactly("alt_key");
        assertThat(err.lspCode()).isEqualTo("graphitron.delete-rows.idempotent-delete-needs-primary-key");
        assertThat(err.message()).contains("{pk_id}", "{alt_key}", "failOnMissing: true")
            .doesNotContain("missingAsDeleted");
    }

    @Test
    void idempotent_pkPlusExtraFilterColumn_rejects() {
        var result = walker.walk(null, table("film"), List.of(
            columnField("filmId", col(PUBLIC, "film", "film_id")),
            columnField("title", col(PUBLIC, "film", "title"))
        ), PUBLIC, false, false, "input", DeleteRowsWalker.EchoColumns.NONE);

        assertThat(only(result)).isInstanceOf(DeleteRowsError.IdempotentDeleteNeedsPrimaryKey.class);
    }

    @Test
    void idempotent_pkColumnBoundTwice_rejects() {
        // A node id over the whole key plus a plain field filling actor_id again.
        var result = walker.walk(null, table("film_actor"), List.of(
            compositeColumnField("id", List.of(
                col(PUBLIC, "film_actor", "actor_id"),
                col(PUBLIC, "film_actor", "film_id"))),
            columnField("actorId", col(PUBLIC, "film_actor", "actor_id"))
        ), PUBLIC, false, false, "input", DeleteRowsWalker.EchoColumns.NONE);

        assertThat(only(result)).isInstanceOf(DeleteRowsError.IdempotentDeleteNeedsPrimaryKey.class);
    }

    @Test
    void idempotentByPrimaryKey_bindingOutOfKeyOrder_rejectedByCompactConstructor() {
        var actorId = col(PUBLIC, "film_actor", "actor_id");
        var filmId = col(PUBLIC, "film_actor", "film_id");
        var key = new MatchedKey.PrimaryKey(List.of(actorId, filmId), "film_actor_pkey");
        assertThatThrownBy(() -> new DeleteRows.IdempotentByPrimaryKey(key, List.of(
            new KeyColumn("filmId", filmId, new CallSiteExtraction.Direct(), 0),
            new KeyColumn("actorId", actorId, new CallSiteExtraction.Direct(), 0)), List.of(), List.of()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("binds 'film_id'");
        assertThatThrownBy(() -> new DeleteRows.IdempotentByPrimaryKey(key, List.of(
            new KeyColumn("actorId", actorId, new CallSiteExtraction.Direct(), 0)), List.of(), List.of()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("exactly once");
    }

    @Test
    void directReturnDelete_admitsAnIdempotentByPrimaryKeyCarrier() {
        var filmId = col(PUBLIC, "film", "film_id");
        var filmTable = table("film");
        var carrier = new DeleteRows.IdempotentByPrimaryKey(
            new MatchedKey.PrimaryKey(List.of(filmId), "film_pkey"),
            List.of(new KeyColumn("filmId", filmId, new CallSiteExtraction.Direct(), 0)), List.of(), List.of());
        var leaf = new MutationField.DmlTableField(
            "Mutation", "deleteFilm", null,
            new DmlReturnExpression.EncodedSingle(new HelperRef.Encode(
                ClassName.bestGuess("fixture.Enc"), "encodeFilm", List.of(filmId))),
            new OperationMember.Write.Delete(new InputArgRef("in", "FilmKey", filmTable, false), carrier));
        assertThat(leaf.deleteReturning().orElseThrow().columns()).containsExactly(filmId);
    }

    // --- a node id covering the matched key plus more: the superkey case ---

    @Test
    void failOnMissing_superkeyNodeId_dropsItsOutOfKeyColumnFromTheWhere() {
        // film_actor's key is (actor_id, film_id); the id also encodes last_update at slot 2.
        var result = walker.walk(null, table("film_actor"), List.of(
            compositeColumnField("id", superkeyColumns())
        ), PUBLIC, false, true, "input", DeleteRowsWalker.EchoColumns.NONE);

        var carrier = (DeleteRows.FailOnMissing) ok(result);
        assertThat(carrier.whereColumns()).extracting(k -> k.targetColumn().sqlName())
            .containsExactly("actor_id", "film_id");
        assertThat(carrier.whereColumns()).extracting(KeyColumn::decodeSlot).containsExactly(0, 1);
        assertThat(carrier.droppedColumns()).singleElement().satisfies(kc -> {
            assertThat(kc.targetColumn().sqlName()).isEqualTo("last_update");
            assertThat(kc.decodeSlot()).isEqualTo(2);
            assertThat(kc.sdlFieldName()).isEqualTo("id");
        });
    }

    @Test
    void idempotent_superkeyNodeId_bindsTheEchoColumnToItsDroppedSlot() {
        var result = walker.walk(null, table("film_actor"), List.of(
            compositeColumnField("id", superkeyColumns())
        ), PUBLIC, false, false, "input",
            new DeleteRowsWalker.EchoColumns("FilmActorNode", List.of(col(PUBLIC, "film_actor", "last_update"))));

        var carrier = (DeleteRows.IdempotentByPrimaryKey) ok(result);
        assertThat(carrier.keyBinding()).extracting(k -> k.targetColumn().sqlName()).containsExactly("actor_id", "film_id");
        assertThat(carrier.echoBinding()).singleElement().satisfies(kc -> {
            assertThat(kc.targetColumn().sqlName()).isEqualTo("last_update");
            assertThat(kc.decodeSlot()).isEqualTo(2);
        });
        assertThat(carrier.droppedColumns()).isEqualTo(carrier.echoBinding());
    }

    @Test
    void idempotent_superkeyNodeId_withoutEchoColumns_bindsNoEcho() {
        var result = walker.walk(null, table("film_actor"), List.of(
            compositeColumnField("id", superkeyColumns())
        ), PUBLIC, false, false, "input", DeleteRowsWalker.EchoColumns.NONE);

        var carrier = (DeleteRows.IdempotentByPrimaryKey) ok(result);
        assertThat(carrier.echoBinding()).isEmpty();
        assertThat(carrier.droppedColumns()).extracting(k -> k.targetColumn().sqlName()).containsExactly("last_update");
    }

    @Test
    void idempotent_plainPkInputUnderASuperkeyResponse_rejectsAsEchoUnencodable() {
        var fields = List.<InputField>of(
            columnField("actorId", col(PUBLIC, "film_actor", "actor_id")),
            columnField("filmId", col(PUBLIC, "film_actor", "film_id")));
        var echo = new DeleteRowsWalker.EchoColumns("FilmActorNode", List.of(col(PUBLIC, "film_actor", "last_update")));

        var err = (DeleteRowsError.IdempotentDeleteEchoUnencodable) only(
            walker.walk(null, table("film_actor"), fields, PUBLIC, false, false, "input", echo));
        assertThat(err.table()).isEqualTo("film_actor");
        assertThat(err.nodeTypeName()).isEqualTo("FilmActorNode");
        assertThat(sqlNames(err.unsuppliedColumns())).containsExactly("last_update");
        assertThat(err.lspCode()).isEqualTo("graphitron.delete-rows.idempotent-delete-echo-unencodable");
        assertThat(err.message()).contains("{last_update}", "FilmActorNode", "node id", "failOnMissing: true");

        // The strict reading answers no missing row, so it has nothing to encode.
        assertThat(ok(walker.walk(null, table("film_actor"), fields, PUBLIC, false, true, "input", echo)))
            .isInstanceOf(DeleteRows.FailOnMissing.class);
    }

    @Test
    void failOnMissing_crossTableReferenceCoveringTheKeyPlusMore_keepsEveryColumnAsAFilter() {
        var result = walker.walk(null, table("film_actor"), List.of(
            compositeReferenceField("ref", superkeyColumns())
        ), PUBLIC, false, true, "input", DeleteRowsWalker.EchoColumns.NONE);

        var carrier = (DeleteRows.FailOnMissing) ok(result);
        assertThat(carrier.whereColumns()).extracting(k -> k.targetColumn().sqlName())
            .containsExactly("actor_id", "film_id", "last_update");
        assertThat(carrier.droppedColumns()).isEmpty();
    }

    @Test
    void idempotentByPrimaryKey_echoBindingOutsideTheDroppedColumns_rejectedByCompactConstructor() {
        var actorId = col(PUBLIC, "film_actor", "actor_id");
        var filmId = col(PUBLIC, "film_actor", "film_id");
        var lastUpdate = col(PUBLIC, "film_actor", "last_update");
        var key = new MatchedKey.PrimaryKey(List.of(actorId, filmId), "film_actor_pkey");
        var idDecode = dummyDecode(List.of(actorId, filmId, lastUpdate));
        var binding = List.of(new KeyColumn("id", actorId, idDecode, 0), new KeyColumn("id", filmId, idDecode, 1));
        var dropped = new KeyColumn("id", lastUpdate, idDecode, 2);
        assertThatThrownBy(() -> new DeleteRows.IdempotentByPrimaryKey(key, binding, List.of(), List.of(dropped)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("not among the dropped columns");

        var otherDecode = dummyDecode(List.of(lastUpdate));
        var foreign = new KeyColumn("other", lastUpdate, otherDecode, 0);
        assertThatThrownBy(() -> new DeleteRows.IdempotentByPrimaryKey(key, binding, List.of(foreign), List.of(foreign)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("supplies no primary-key column");

        assertThat(new DeleteRows.IdempotentByPrimaryKey(key, binding, List.of(dropped), List.of(dropped)).echoBinding())
            .containsExactly(dropped);
    }

    private List<ColumnRef> superkeyColumns() {
        return List.of(
            col(PUBLIC, "film_actor", "actor_id"),
            col(PUBLIC, "film_actor", "film_id"),
            col(PUBLIC, "film_actor", "last_update"));
    }

    // --- result helpers ---

    private static DeleteRows ok(WalkerResult<DeleteRows> r) {
        assertThat(r).isInstanceOf(WalkerResult.Ok.class);
        return ((WalkerResult.Ok<DeleteRows>) r).carrier();
    }

    private static List<Rejection.AuthorError> errors(WalkerResult<DeleteRows> r) {
        assertThat(r).isInstanceOf(WalkerResult.Err.class);
        return ((WalkerResult.Err<DeleteRows>) r).errors();
    }

    private static Rejection.AuthorError only(WalkerResult<DeleteRows> r) {
        var errors = errors(r);
        assertThat(errors).hasSize(1);
        return errors.getFirst();
    }

    private static List<String> sqlNames(List<ColumnRef> columns) {
        return columns.stream().map(ColumnRef::sqlName).toList();
    }

    // --- fixture builders (shared shape with UpdateRowsWalkerTest) ---

    private static final JooqCatalog CATALOG = new JooqCatalog(DEFAULT_JOOQ_PACKAGE);

    /**
     * The table a decode helper's node type reads, which the walker carries and never resolves; a
     * placeholder, unlike the walked table, which the walker resolves its keys from.
     */
    private static final TableRef DECODED_NODE_TABLE =
        new TableRef("type", "TYPE", "fixture.T", "fixture.T", "fixture.T", List.of(), List.of());

    /**
     * A catalog-built ref, as classification hands the walker one: the walker resolves the table's
     * keys by the ref's class identity, which a hand-built placeholder class would not answer to.
     */
    private static TableRef table(String sqlName) {
        return CATALOG.findTable(sqlName).asEntry().orElseThrow().toTableRef(sqlName);
    }

    private static ColumnRef col(JooqCatalog catalog, String table, String name) {
        var e = catalog.findColumn(table, name).orElseThrow(
            () -> new IllegalStateException("fixture column not found: " + table + "." + name));
        return new ColumnRef(e.sqlName(), e.javaName(), e.columnClass());
    }

    private static InputField.ColumnBackedField columnField(String name, ColumnRef column) {
        return new InputField.ColumnBackedField("In", name, loc(), "Scalar", true, false,
            List.of(column), Optional.empty(), new CallSiteExtraction.Direct(), ColumnWriteBound.Unbounded.INSTANCE);
    }

    private static InputField.ColumnBackedField compositeColumnField(String name, List<ColumnRef> columns) {
        return new InputField.ColumnBackedField("In", name, loc(), "ID", true, false,
            columns, Optional.empty(), dummyDecode(columns), ColumnWriteBound.Unbounded.INSTANCE);
    }

    private static InputField.ColumnBackedReferenceField compositeReferenceField(String name, List<ColumnRef> lifted) {
        return new InputField.ColumnBackedReferenceField("In", name, loc(), "ID", true, false,
            lifted, List.of(), new FilterBinding.Local(lifted), false, Optional.empty(), dummyDecode(lifted), ColumnWriteBound.Unbounded.INSTANCE);
    }

    // A plain (non-list) NestingField is admitted by flattening it; a list-typed nesting stays
    // unsupported, so this helper builds the list-typed shape for the unsupported-shape coverage.
    private static InputField.NestingField listNestingField(String name) {
        return new InputField.NestingField("In", name, loc(), "Nested", false, true, List.of(), Optional.empty());
    }

    private static InputField.UnboundField unboundField(String name) {
        return new InputField.UnboundField("In", name, loc(), "String", false, false, Optional.empty(), name);
    }

    private static InputField.ConditionOwnedField conditionOwnedFieldAt(String name, SourceLocation location) {
        return new InputField.ConditionOwnedField("In", name, location, "String", false, false,
            new ArgConditionRef(null, true), Optional.empty());
    }

    private static CallSiteExtraction.NodeIdDecodeKeys dummyDecode(List<ColumnRef> columns) {
        return new CallSiteExtraction.NodeIdDecodeKeys.ThrowOnMismatch(
            new HelperRef.Decode(ClassName.bestGuess("fixture.Enc"), "decode", columns, "Type",
                DECODED_NODE_TABLE));
    }

    private static SourceLocation loc() {
        return new SourceLocation(1, 1);
    }
}
