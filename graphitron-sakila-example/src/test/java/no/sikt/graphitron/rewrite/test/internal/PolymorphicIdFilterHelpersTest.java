package no.sikt.graphitron.rewrite.test.internal;

import no.sikt.graphitron.generated.conditions.QueryConditions;
import no.sikt.graphitron.generated.util.NodeIdEncoder;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Direct unit coverage for the keep-and-compare helpers the generator emits for a node id filter
 * named for an interface or union, called through the public condition methods of
 * {@link QueryConditions} and rendered without a connection.
 *
 * <p>Two shapes. A member on a table of its own, {@code AddressOccupant}'s {@code Customer} on
 * {@code customer}: the condition keeps the ids its member judgement answers for that member and
 * compares their keys, an id of another member answering no row. Members a discriminator tells apart
 * on one table, {@code ContentEntry}'s {@code FilmEntry} and {@code ShortEntry} on {@code content}:
 * each member keeps its own ids and compares its key together with the discriminating column holding
 * its value. Members on tables of their own that the filtered table references,
 * {@code AddressOccupant} on {@code payment}: each member's key decodes onto the column its one
 * foreign key carries it back to, a Customer id onto {@code payment.customer_id} and a Staff id onto
 * {@code payment.staff_id}. And a field's {@code @condition} taking the id as a record supertype,
 * {@code UpdatableRecord<?>}: the id arrives decoded into its member's own record.
 */
@UnitTier
class PolymorphicIdFilterHelpersTest {

    private static final DSLContext DSL_CTX = DSL.using(SQLDialect.POSTGRES);

    private static String render(Condition condition) {
        return DSL_CTX.renderInlined(condition);
    }

    private static Map<String, Object> args(String name, Object value) {
        var args = new HashMap<String, Object>();
        args.put(name, value);
        return args;
    }

    @Test
    void ownMemberIdIsKeptAndComparedOnItsTable() {
        var sql = render(QueryConditions.customersByOccupantCondition(Tables.CUSTOMER,
            args("occupant", NodeIdEncoder.encodeCustomer(7))));
        assertThat(sql).contains("\"customer_id\" = 7").doesNotContain("false");
    }

    @Test
    void otherMemberIdIsDroppedAndMatchesNoRow() {
        var sql = render(QueryConditions.customersByOccupantCondition(Tables.CUSTOMER,
            args("occupant", NodeIdEncoder.encodeStaff(7))));
        assertThat(sql).isEqualTo(render(DSL.and(List.of(DSL.falseCondition()))));
    }

    @Test
    void absentIdFiltersNothing() {
        var sql = render(QueryConditions.customersByOccupantCondition(Tables.CUSTOMER, args("occupant", null)));
        assertThat(sql).isEqualTo(render(DSL.noCondition()));
    }

    @Test
    void listKeepsOnlyItsOwnMembersIds() {
        var sql = render(QueryConditions.customersByOccupantsCondition(Tables.CUSTOMER,
            args("occupants", List.of(NodeIdEncoder.encodeCustomer(3), NodeIdEncoder.encodeStaff(4),
                NodeIdEncoder.encodeCustomer(5)))));
        assertThat(sql).contains("\"customer_id\" in (3, 5)").doesNotContain("4");
    }

    @Test
    void listOfOtherMembersIdsMatchesNoRow() {
        var sql = render(QueryConditions.customersByOccupantsCondition(Tables.CUSTOMER,
            args("occupants", List.of(NodeIdEncoder.encodeStaff(4)))));
        assertThat(sql).isEqualTo(render(DSL.and(List.of(DSL.falseCondition()))));
    }

    @Test
    void sharedTableMemberComparesItsKeyAndDiscriminatorValue() {
        var sql = render(QueryConditions.contentEntriesByEntryCondition(Tables.CONTENT,
            args("entry", NodeIdEncoder.encodeFilmEntry(3))));
        assertThat(sql)
            .contains("\"content_id\" = 3")
            .contains("\"content_type\" = cast('FILM' as \"public\".\"content_kind\")")
            .doesNotContain("'SHORT'")
            .endsWith(" or false)");
    }

    @Test
    void sharedTableOtherMemberComparesItsOwnValue() {
        var sql = render(QueryConditions.contentEntriesByEntryCondition(Tables.CONTENT,
            args("entry", NodeIdEncoder.encodeShortEntry(3))));
        assertThat(sql)
            .contains("\"content_id\" = 3")
            .contains("\"content_type\" = cast('SHORT' as \"public\".\"content_kind\")")
            .doesNotContain("'FILM'")
            .startsWith("(false or ");
    }

    @Test
    void sharedTableListSplitsIdsByMember() {
        var sql = render(QueryConditions.contentEntriesByEntriesCondition(Tables.CONTENT,
            args("entries", List.of(NodeIdEncoder.encodeFilmEntry(1), NodeIdEncoder.encodeShortEntry(2),
                NodeIdEncoder.encodeFilmEntry(3)))));
        assertThat(sql)
            .contains("\"content_id\" in (1, 3)")
            .contains("\"content_type\" = cast('FILM' as \"public\".\"content_kind\")")
            .contains("\"content_id\" in (2)")
            .contains("\"content_type\" = cast('SHORT' as \"public\".\"content_kind\")");
    }

    @Test
    void sharedTableListOfOneMemberLeavesTheOtherMatchingNothing() {
        var sql = render(QueryConditions.contentEntriesByEntriesCondition(Tables.CONTENT,
            args("entries", List.of(NodeIdEncoder.encodeShortEntry(2)))));
        assertThat(sql)
            .contains("\"content_id\" in (2)")
            .contains("\"content_type\" = cast('SHORT' as \"public\".\"content_kind\")")
            .doesNotContain("'FILM'");
    }

    @Test
    void aMemberOverItsForeignKeyComparesThatKeysColumn() {
        var customer = render(QueryConditions.paymentsByPartyCondition(Tables.PAYMENT,
            args("party", NodeIdEncoder.encodeCustomer(7))));
        assertThat(customer).contains("\"customer_id\" = 7").doesNotContain("staff_id");
        var staff = render(QueryConditions.paymentsByPartyCondition(Tables.PAYMENT,
            args("party", NodeIdEncoder.encodeStaff(7))));
        assertThat(staff).contains("\"staff_id\" = 7").doesNotContain("customer_id");
    }

    @Test
    void aListSplitsIdsByTheMemberEachForeignKeyCarries() {
        var sql = render(QueryConditions.paymentsByPartiesCondition(Tables.PAYMENT,
            args("parties", List.of(NodeIdEncoder.encodeCustomer(1), NodeIdEncoder.encodeStaff(2),
                NodeIdEncoder.encodeCustomer(3)))));
        assertThat(sql).contains("\"customer_id\" in (1, 3)").contains("\"staff_id\" in (2)");
    }

    @Test
    void absentIdFiltersNoPayment() {
        var sql = render(QueryConditions.paymentsByPartyCondition(Tables.PAYMENT, args("party", null)));
        assertThat(sql).isEqualTo(render(DSL.noCondition()));
    }

    @Test
    void aConditionTakingARecordSupertypeReceivesTheMembersOwnRecord() {
        var customer = render(QueryConditions.customersLivingWithCondition(Tables.CUSTOMER,
            args("occupant", NodeIdEncoder.encodeCustomer(7))));
        assertThat(customer).contains("\"customer_id\" = 7").doesNotContain("staff");
        var staff = render(QueryConditions.customersLivingWithCondition(Tables.CUSTOMER,
            args("occupant", NodeIdEncoder.encodeStaff(2))));
        assertThat(staff).contains("\"staff_id\" = 2");
    }

    @Test
    void aConditionTakingARecordSupertypeRefusesAnIdOfNoMember() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> QueryConditions.customersLivingWithCondition(
                Tables.CUSTOMER, args("occupant", NodeIdEncoder.encodeFilm(1))))
            .hasMessageContaining("expected an id of one of: Customer, Staff");
    }
}
