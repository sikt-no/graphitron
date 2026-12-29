package no.sikt.graphitron.rewrite.generated;

import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.emit.stub.Selected;
import no.sikt.graphitron.emit.stub.Selection;
import no.sikt.graphitron.generated.facts.multitable_child_list.Graphitron;
import no.sikt.graphitron.generated.facts.multitable_child_list.fetchers.AddressFetchers;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.Record;
import org.jooq.Record1;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The load of the fact scenario {@code multitable-child-list.graphqls}, called directly against the
 * shared database with a batch the test fixes: each address's occupants, the union
 * {@code Occupant = Customer | Staff}, come in the order every multi-table list falls back to, on the
 * participants' primary keys and then on the participants' type names, whatever order the participants'
 * branches are unioned in. Every read is over seeded rows: address 1 has customers 1 (Mary) and 4
 * (Barbara); address 2 has customers 2 (Patricia) and 5 (Elizabeth) and staff 2 (Jon); address 3
 * has customer 3 (Linda) and staff 1 (Mike); address 4 has no occupant.
 */
@ExecutionTier
class MultiTableChildListExecutionTest {

    /**
     * An environment selecting {@code firstName} as graphql-java hands it over for
     * {@code ... on Customer { firstName } ... on Staff { firstName }}: one field selected on both
     * participants.
     */
    private static DataFetchingEnvironment env() {
        var input = Graphitron.newExecutionInput(TestDatabase.dsl())
            .query("{ address(addressId: 1) { occupants { __typename } } }").build();
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .graphQLContext(input.getGraphQLContext())
            .dataLoaderRegistry(input.getDataLoaderRegistry())
            .selectionSet(Selection.of(new Selected("firstName", "firstName", List.of("Customer", "Staff"))))
            .build();
    }

    /** The occupant a row is, as {@code Customer Patricia}: its type and its first name. */
    private static String occupantOf(Record row) {
        return row.get("__typename", String.class) + " " + row.get("first_name", String.class);
    }

    /** An address's key, as the load is handed it. */
    private static Record1<Integer> address(int id) {
        return DSL.using(TestDatabase.dsl().dialect()).newRecord(Tables.ADDRESS.ADDRESS_ID).values(id);
    }

    @Test
    void eachParentsOccupantsComeInKeyOrder_thenByTypeName_inOneBatch() {
        var keys = new LinkedHashSet<>(List.of(address(3), address(2), address(1), address(4)));
        var loaded = AddressFetchers.occupants$Load(keys, env(), TestDatabase.dsl());

        assertThat(keys.stream().map(k -> loaded.get(k).stream().map(MultiTableChildListExecutionTest::occupantOf).toList()).toList())
            .containsExactly(
                // Staff 1 before customer 3: key order, against the order the branches are unioned in.
                List.of("Staff Mike", "Customer Linda"),
                // Customer 2 and staff 2 tie on the key, the type name breaks it; customer 5 follows.
                List.of("Customer Patricia", "Staff Jon", "Customer Elizabeth"),
                List.of("Customer Mary", "Customer Barbara"),
                List.of());
    }
}
