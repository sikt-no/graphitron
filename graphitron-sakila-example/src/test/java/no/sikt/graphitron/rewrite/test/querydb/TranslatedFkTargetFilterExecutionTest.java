package no.sikt.graphitron.rewrite.test.querydb;

import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.generated.util.NodeIdEncoder;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Execution-tier semantics for a translated FK-target {@code @nodeId} filter: the rows that come
 * back are the right rows.
 *
 * <p>The shape is a child whose foreign key targets a column of the parent that is <em>not</em> the
 * parent's node key. {@code xlat_child.parent_alt_key} references {@code xlat_parent(alt_key)} while
 * {@code XlatParent}'s node key is {@code pk_id}, so decoding an incoming id yields a {@code pk_id}
 * value that {@code xlat_child} holds in no column. SQL has to translate: reach {@code xlat_parent}
 * through the FK, then compare its {@code pk_id}. The emitter does that with a correlated
 * {@code EXISTS}, which is also the semantically right shape here (no row multiplication when the
 * path is non-unique, and a NULL FK column simply fails the correlation).
 *
 * <p>What this tier uniquely pins is that translation, not the SQL shape. The lowering to a
 * {@code BodyParam.RemoteColumnPredicate} is pinned more cheaply at the pipeline tier
 * ({@code NodeIdPipelineTest}'s translated-FK cases, and
 * {@code ReferenceFilterRemoteColumnPipelineTest} for the same machinery under a plain
 * {@code @reference}).
 *
 * <p>Seed data ({@code init.sql}): parent {@code P1} (alt key {@code AK-1}) has children
 * {@code C1}, {@code C2}; {@code P2} ({@code AK-2}) has {@code C3}; {@code P3} has none. The
 * composite pair mirrors it: {@code (A1,B1)} has {@code CC1}, {@code CC2}; {@code (A2,B2)} has
 * {@code CC3}; the decoy {@code (A1,B2)}, which shares one column of each key with each of them, has
 * {@code CC4}.
 *
 * <p>The class also carries the two shapes that reach the same binding without any translation: a
 * junction chain through {@code film_actor} and a single hop traversed against its foreign key's
 * direction. Those are where the reach is non-unique, which the {@code xlat} pairs are not, so they
 * are what turns the no-row-multiplication claim into a count. Their cases sit at the bottom with
 * their own seed-data note.
 */
@ExecutionTier
class TranslatedFkTargetFilterExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();

        graphql = Graphitron.newGraphQL().build();
    }


    @SuppressWarnings("unchecked")
    private Map<String, Object> execute(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    @SuppressWarnings("unchecked")
    private List<String> childIds(Map<String, Object> data, String field) {
        return ((List<Map<String, Object>>) data.get(field)).stream()
            .map(r -> (String) r.get("childId"))
            .toList();
    }

    @Test
    void listArgument_filtersChildrenByParentNodeIds() {
        // Two parents, three of the four possible children: the result must be exactly P1's and
        // P2's children, which is also the whole table here — so the narrowing cases below carry
        // the real weight and this case pins that translation returns rows at all.
        Map<String, Object> data = execute("""
            { xlatChildrenByParentIds(parentIds: ["%s", "%s"]) { childId note } }
            """.formatted(
                NodeIdEncoder.encode("XlatParent", "P1"),
                NodeIdEncoder.encode("XlatParent", "P2")));

        assertThat(childIds(data, "xlatChildrenByParentIds"))
            .containsExactlyInAnyOrder("C1", "C2", "C3");
    }

    @Test
    void listArgument_narrowsToOneParentsChildren() {
        Map<String, Object> data = execute("""
            { xlatChildrenByParentIds(parentIds: ["%s"]) { childId } }
            """.formatted(NodeIdEncoder.encode("XlatParent", "P1")));

        assertThat(childIds(data, "xlatChildrenByParentIds"))
            .as("only P1's children; C3 belongs to P2 and must be excluded")
            .containsExactlyInAnyOrder("C1", "C2");
    }

    @Test
    void listArgument_parentWithNoChildren_returnsEmpty() {
        Map<String, Object> data = execute("""
            { xlatChildrenByParentIds(parentIds: ["%s"]) { childId } }
            """.formatted(NodeIdEncoder.encode("XlatParent", "P3")));

        assertThat(childIds(data, "xlatChildrenByParentIds")).isEmpty();
    }

    @Test
    void listArgument_emptyList_contributesNoConjunct() {
        // An empty IN () would render constant-false and zero the query; the empty-list guard must
        // omit the conjunct instead, leaving every child row.
        Map<String, Object> data = execute("{ xlatChildrenByParentIds(parentIds: []) { childId } }");

        assertThat(childIds(data, "xlatChildrenByParentIds"))
            .as("an empty id list narrows by nothing")
            .containsExactlyInAnyOrder("C1", "C2", "C3");
    }

    @Test
    void listArgument_omittedArgument_contributesNoConjunct() {
        Map<String, Object> data = execute("{ xlatChildrenByParentIds { childId } }");

        assertThat(childIds(data, "xlatChildrenByParentIds"))
            .containsExactlyInAnyOrder("C1", "C2", "C3");
    }

    @Test
    void scalarArgument_filtersByOneParentNodeId() {
        // The scalar rail: an Eq inner rather than an In, inside the same EXISTS.
        Map<String, Object> data = execute("""
            { xlatChildByParentId(parentId: "%s") { childId } }
            """.formatted(NodeIdEncoder.encode("XlatParent", "P2")));

        assertThat(childIds(data, "xlatChildByParentId")).containsExactly("C3");
    }

    @Test
    void inputFieldForm_filtersByParentNodeIds() {
        // Same filter delivered through an input object, so the carrier comes from the input-field
        // walk rather than the argument walk. Both must translate identically.
        Map<String, Object> data = execute("""
            { xlatChildrenByFilter(filter: { parentIds: ["%s"] }) { childId } }
            """.formatted(NodeIdEncoder.encode("XlatParent", "P1")));

        assertThat(childIds(data, "xlatChildrenByFilter"))
            .containsExactlyInAnyOrder("C1", "C2");
    }

    @Test
    void inputFieldForm_omittedLeaf_contributesNoConjunct() {
        Map<String, Object> data = execute("{ xlatChildrenByFilter(filter: {}) { childId } }");

        assertThat(childIds(data, "xlatChildrenByFilter"))
            .containsExactlyInAnyOrder("C1", "C2", "C3");
    }

    @Test
    void compositeKey_filtersChildrenByCompositeParentNodeIds() {
        // Two key slots: the decode yields a Row2 and the correlation ANDs both FK columns. The
        // parent's node key is (pk_a, pk_b) while the FK targets (alt_a, alt_b), so both slots
        // translate.
        Map<String, Object> data = execute("""
            { xlatCompChildrenByParentIds(parentIds: ["%s"]) { childId } }
            """.formatted(NodeIdEncoder.encode("XlatCompParent", "A1", "B1")));

        assertThat(childIds(data, "xlatCompChildrenByParentIds"))
            .as("only (A1,B1)'s children; CC3 belongs to (A2,B2), and CC4 to the decoy (A1,B2), "
                + "which matches (A1,B1) on pk_a and alt_a alone")
            .containsExactlyInAnyOrder("CC1", "CC2");
    }

    @Test
    void compositeKey_decoySharingTheOtherColumn_isExcluded() {
        // The decoy (A1,B2) matches (A2,B2) on pk_b and alt_b alone, so this is the case that
        // fails if only the second column of either pair is compared.
        Map<String, Object> data = execute("""
            { xlatCompChildrenByParentIds(parentIds: ["%s"]) { childId } }
            """.formatted(NodeIdEncoder.encode("XlatCompParent", "A2", "B2")));

        assertThat(childIds(data, "xlatCompChildrenByParentIds")).containsExactly("CC3");
    }

    @Test
    void compositeKey_bothParents_returnsEveryChild() {
        Map<String, Object> data = execute("""
            { xlatCompChildrenByParentIds(parentIds: ["%s", "%s"]) { childId } }
            """.formatted(
                NodeIdEncoder.encode("XlatCompParent", "A1", "B1"),
                NodeIdEncoder.encode("XlatCompParent", "A2", "B2")));

        assertThat(childIds(data, "xlatCompChildrenByParentIds"))
            .as("every child of the two requested parents, and not the decoy's CC4")
            .containsExactlyInAnyOrder("CC1", "CC2", "CC3");
    }

    // ===== The junction chain and the single reverse hop =====
    //
    // Same remote binding, reached because a key column lands on no column of the row's own table
    // rather than because a foreign key points at the wrong unique key. These two shapes are where
    // the reach is non-unique, so they are where "the EXISTS multiplies nothing" stops being an
    // argument about SQL and becomes a row count only PostgreSQL can settle.
    //
    // Seed data (init.sql): film_actor casts film 1 as (PENELOPE, NICK), film 2 as (PENELOPE, ED),
    // film 3 as (PENELOPE), film 4 as (NICK), film 5 as (ED). Actor 4 (JOAN) is cast in nothing by the
    // seed, which is the row a semi-join applied without a value drops. Customers 1 and 4 share
    // address 1, customers 2 and 5 share address 2, customer 3 has address 3, and address 4 has no
    // occupant.
    //
    // The class reads a database it does not own: another class may commit film_actor rows of its own,
    // a seeded actor cast in a seeded film included. So a narrowed cast is held to film_actor as one
    // snapshot holds it ({@link #castIn}), the request read in that same snapshot, and to the seeded
    // cast by name. A case over the whole collection holds it to actor as its own snapshot holds
    // it ({@link #withUncastActor}), beside an actor of its own that nobody else can cast.

    @SuppressWarnings("unchecked")
    private List<Integer> ints(Map<String, Object> data, String field, String key) {
        return ((List<Map<String, Object>>) data.get(field)).stream()
            .map(r -> (Integer) r.get(key))
            .toList();
    }

    /**
     * Runs {@code query} on a snapshot of the shared database, and hands {@code check} its data and
     * the snapshot, so what the check reads off {@code film_actor} is what the query read.
     */
    private void inSnapshot(String query, java.util.function.BiConsumer<Map<String, Object>, DSLContext> check) {
        SakilaDatabase.inSnapshot(snapshot -> {
            var result = graphql.execute(Graphitron.newExecutionInput(snapshot, "{}", "test-user").query(query).build());
            assertThat(result.getErrors()).isEmpty();
            check.accept(result.getData(), snapshot);
        });
    }

    /** The actors cast in any of {@code films}, each once, as film_actor holds them in {@code snapshot}. */
    private static List<Integer> castIn(DSLContext snapshot, Integer... films) {
        return snapshot.fetch("select distinct actor_id from film_actor where film_id = any(?) order by actor_id",
            (Object) films).getValues(0, Integer.class);
    }

    /** A whole-collection answer: the request's data, the actor ids its snapshot holds, and the uncast actor. */
    private record WholeCollection(Map<String, Object> data, List<Integer> actors, int uncast) {}

    /**
     * Runs {@code query} in one REPEATABLE READ transaction of its own, rolled back after, that
     * first writes an actor cast in no film. No other connection sees that actor, so none can cast
     * it: it is the row a semi-join applied without a filter value drops. Reads the actor ids in
     * the same snapshot, so the answer can be held to the whole collection.
     */
    private WholeCollection withUncastActor(String query) {
        try (var transaction = SakilaDatabase.dsl()) {
            transaction.connection(c -> {
                c.setAutoCommit(false);
                c.setTransactionIsolation(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
            });
            try {
                int uncast = ((Number) transaction.fetchValue(
                    "insert into actor (first_name, last_name) values ('UNCAST', ?) returning actor_id",
                    "TRANSLATED-FK")).intValue();
                var result = graphql.execute(
                    Graphitron.newExecutionInput(transaction, "{}", "test-user").query(query).build());
                assertThat(result.getErrors()).isEmpty();
                var actors = transaction.fetch("select actor_id from actor").getValues(0, Integer.class);
                return new WholeCollection(result.getData(), actors, uncast);
            } finally {
                transaction.connection(java.sql.Connection::rollback);
            }
        }
    }

    @Test
    void junctionChain_actorCastInTwoRequestedFilms_comesBackOnce() {
        // The claim the tier exists for. PENELOPE (actor 1) is cast in both requested films, so a
        // predicate that joined the junction instead of asking whether a junction row exists would
        // return her twice. containsExactlyInAnyOrder is multiset equality, so a duplicate fails it.
        inSnapshot("""
            { actorsByFilmIds(filmIds: ["%s", "%s"]) { actorId firstName } }
            """.formatted(
                NodeIdEncoder.encode("Film", 1),
                NodeIdEncoder.encode("Film", 2)), (data, snapshot) -> {
            assertThat(ints(data, "actorsByFilmIds", "actorId"))
                .as("actor 1 is cast in both films and must appear exactly once")
                .containsExactlyInAnyOrderElementsOf(castIn(snapshot, 1, 2))
                .contains(1, 2, 3);
        });
    }

    @Test
    void junctionChain_narrowsToOneFilmsCast() {
        inSnapshot("""
            { actorsByFilmIds(filmIds: ["%s"]) { actorId } }
            """.formatted(NodeIdEncoder.encode("Film", 4)), (data, snapshot) -> {
            assertThat(ints(data, "actorsByFilmIds", "actorId"))
                .as("only film 4's cast; actors cast only in other films are left out")
                .containsExactlyInAnyOrderElementsOf(castIn(snapshot, 4))
                .contains(2);
        });
    }

    @Test
    void junctionChain_inputFieldForm_returnsTheSameRows() {
        inSnapshot("""
            { actorsByFilmFilter(filter: { filmIds: ["%s", "%s"] }) { actorId } }
            """.formatted(
                NodeIdEncoder.encode("Film", 1),
                NodeIdEncoder.encode("Film", 2)), (data, snapshot) -> {
            assertThat(ints(data, "actorsByFilmFilter", "actorId"))
                .as("an actor cast in neither film, as the seed leaves actor 4, is excluded by a supplied filter")
                .containsExactlyInAnyOrderElementsOf(castIn(snapshot, 1, 2))
                .contains(1, 2, 3);
        });
    }

    @Test
    void junctionChain_emptyList_contributesNoConjunct() {
        var whole = withUncastActor("{ actorsByFilmIds(filmIds: []) { actorId } }");

        assertThat(ints(whole.data(), "actorsByFilmIds", "actorId"))
            .as("an empty id list narrows by nothing")
            .containsExactlyInAnyOrderElementsOf(whole.actors())
            .contains(1, 2, 3, 4, whole.uncast());
    }

    // ===== The absent filter value =====
    //
    // The reported field defect, at the coordinate it was reported against. A @reference path on an
    // optional filter field lowers to a correlated EXISTS, which is a semi-join: applied while the
    // field carries no value, the query stops meaning "the whole collection" and starts meaning
    // "the part of the collection that has the relation at all", with no error and no warning.
    // The seed casts actor 4 in no film, but another class may commit a cast row for it, so each case
    // below also writes an actor of its own that no other connection sees and so none can cast
    // ({@link #withUncastActor}): exactly the row that disappears. Each case asserts it comes back. Three spellings of "no value" because a client can send any of them and they
    // mean the same thing: the argument omitted, an empty input object, and an explicit null leaf.

    @Test
    void junctionChain_inputFieldForm_omittedArgument_contributesNoConjunct() {
        var whole = withUncastActor("{ actorsByFilmFilter { actorId } }");

        assertThat(ints(whole.data(), "actorsByFilmFilter", "actorId"))
            .as("an omitted filter returns the whole collection, the uncast actor included")
            .containsExactlyInAnyOrderElementsOf(whole.actors())
            .contains(1, 2, 3, 4, whole.uncast());
    }

    @Test
    void junctionChain_inputFieldForm_emptyFilterObject_contributesNoConjunct() {
        var whole = withUncastActor("{ actorsByFilmFilter(filter: {}) { actorId } }");

        assertThat(ints(whole.data(), "actorsByFilmFilter", "actorId"))
            .containsExactlyInAnyOrderElementsOf(whole.actors())
            .contains(1, 2, 3, 4, whole.uncast());
    }

    @Test
    void junctionChain_inputFieldForm_explicitNullLeaf_contributesNoConjunct() {
        var whole = withUncastActor("{ actorsByFilmFilter(filter: { filmIds: null }) { actorId } }");

        assertThat(ints(whole.data(), "actorsByFilmFilter", "actorId"))
            .containsExactlyInAnyOrderElementsOf(whole.actors())
            .contains(1, 2, 3, 4, whole.uncast());
    }

    @Test
    void junctionChain_inputFieldForm_emptyLeafList_contributesNoConjunct() {
        var whole = withUncastActor("{ actorsByFilmFilter(filter: { filmIds: [] }) { actorId } }");

        assertThat(ints(whole.data(), "actorsByFilmFilter", "actorId"))
            .as("an empty list is no value, the same as the argument form's empty list")
            .containsExactlyInAnyOrderElementsOf(whole.actors())
            .contains(1, 2, 3, 4, whole.uncast());
    }

    @Test
    void junctionChain_connectionForm_omittedFilter_countsTheWholeCollection() {
        // The report measured the drift on totalCount, which is the count path composing the same
        // condition: a semi-join applied there under-reports the collection's size, and a consumer
        // paging through the result sees a number that does not match what is there.
        var whole = withUncastActor("{ actorsByFilmFilterConnection { totalCount nodes { actorId } } }");

        @SuppressWarnings("unchecked")
        var connection = (Map<String, Object>) whole.data().get("actorsByFilmFilterConnection");
        assertThat(connection.get("totalCount"))
            .as("every actor counts, including the one cast in no film")
            .isEqualTo(whole.actors().size());
        assertThat(ints(connection, "nodes", "actorId"))
            .containsExactlyInAnyOrderElementsOf(whole.actors())
            .contains(1, 2, 3, 4, whole.uncast());
    }

    @Test
    void junctionChain_connectionForm_suppliedFilter_countsTheNarrowedCollection() {
        inSnapshot("""
            { actorsByFilmFilterConnection(filter: { filmIds: ["%s"] }) { totalCount nodes { actorId } } }
            """.formatted(NodeIdEncoder.encode("Film", 4)), (data, snapshot) -> {
            @SuppressWarnings("unchecked")
            var connection = (Map<String, Object>) data.get("actorsByFilmFilterConnection");
            var cast = castIn(snapshot, 4);
            assertThat(connection.get("totalCount"))
                .as("with a value the filter narrows, and the count follows the page")
                .isEqualTo(cast.size());
            assertThat(ints(connection, "nodes", "actorId")).containsExactlyInAnyOrderElementsOf(cast).contains(2);
        });
    }

    @Test
    void reverseHop_addressSharedByTwoCustomers_comesBackOnce() {
        // One hop, traversed against the foreign key's direction: address holds no customer_id, so
        // the decoded key binds customer.customer_id inside the EXISTS. Customers 1 and 4 share
        // address 1, which is the same non-uniqueness the junction has with one fewer hop.
        Map<String, Object> data = execute("""
            { addressesByCustomerIds(customerIds: ["%s", "%s"]) { addressId district } }
            """.formatted(
                NodeIdEncoder.encode("Customer", 1),
                NodeIdEncoder.encode("Customer", 4)));

        assertThat(ints(data, "addressesByCustomerIds", "addressId"))
            .as("both customers live at address 1, which must appear exactly once")
            .containsExactly(1);
    }

    @Test
    void reverseHop_narrowsToOneCustomersAddress_andLeavesTheUnoccupiedOne() {
        // Address 4 has no occupant, so nothing satisfies the correlation for it. That absence is
        // the other half of the EXISTS claim: a parent with no matching row is dropped rather than
        // returned with nulls.
        Map<String, Object> data = execute("""
            { addressesByCustomerIds(customerIds: ["%s"]) { addressId } }
            """.formatted(NodeIdEncoder.encode("Customer", 3)));

        assertThat(ints(data, "addressesByCustomerIds", "addressId")).containsExactly(3);
    }

    @Test
    void reverseHop_inferred_readsTheRowsTheWrittenKeyReads() {
        // No path written: the one key between address and customer is inferred whichever table
        // declares it, so the filter must narrow exactly as the written key does, the shared
        // address once and the unoccupied one never.
        String shared = NodeIdEncoder.encode("Customer", 1);
        String sharing = NodeIdEncoder.encode("Customer", 4);
        String alone = NodeIdEncoder.encode("Customer", 3);
        Map<String, Object> data = execute("""
            {
              writtenShared: addressesByCustomerIds(customerIds: ["%1$s", "%2$s"]) { addressId }
              inferredShared: addressesByCustomerIdsInferred(customerIds: ["%1$s", "%2$s"]) { addressId }
              writtenAlone: addressesByCustomerIds(customerIds: ["%3$s"]) { addressId }
              inferredAlone: addressesByCustomerIdsInferred(customerIds: ["%3$s"]) { addressId }
            }
            """.formatted(shared, sharing, alone));

        assertThat(ints(data, "inferredShared", "addressId")).containsExactly(1)
            .isEqualTo(ints(data, "writtenShared", "addressId"));
        assertThat(ints(data, "inferredAlone", "addressId")).containsExactly(3)
            .isEqualTo(ints(data, "writtenAlone", "addressId"));
    }

    @Test
    void malformedId_surfacesClientError() {
        // The authored filter decodes with throw-on-mismatch semantics: an unparseable id is a
        // client mistake, not a silently empty narrowing.
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user")
            .query("{ xlatChildrenByParentIds(parentIds: [\"not-a-node-id\"]) { childId } }")
            .build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).isNotEmpty();
    }

    @Test
    void wrongTypeId_surfacesClientError() {
        // A well-formed id of the wrong node type throws too, and names the expected type.
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user")
            .query("{ xlatChildrenByParentIds(parentIds: [\"%s\"]) { childId } }"
                .formatted(NodeIdEncoder.encode("Film", 1)))
            .build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage()).contains("XlatParent");
    }
}
