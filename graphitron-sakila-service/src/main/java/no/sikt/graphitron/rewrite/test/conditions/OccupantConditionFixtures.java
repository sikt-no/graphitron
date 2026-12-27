package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Customer;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.CustomerRecord;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.StaffRecord;
import org.jooq.Condition;
import org.jooq.UpdatableRecord;
import org.jooq.impl.DSL;

import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.CUSTOMER;
import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.INVENTORY;
import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.RENTAL;
import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.STAFF;

/**
 * A condition taking an id named for {@code AddressOccupant = Customer | Staff} as a record supertype
 * every member's record has: the id arrives decoded into its member's own record, its key loaded, and
 * the method branches on the record's class.
 */
public final class OccupantConditionFixtures {

    private OccupantConditionFixtures() {}

    /**
     * The customers living at the occupant's address: a customer's own, read off the customer it
     * names, or a staff member's, read off the staff row. No occupant filters nothing.
     */
    public static Condition livingWith(Customer customer, UpdatableRecord<?> occupant) {
        return switch (occupant) {
            case null -> DSL.noCondition();
            case CustomerRecord c -> customer.ADDRESS_ID.in(DSL.select(CUSTOMER.ADDRESS_ID).from(CUSTOMER)
                .where(CUSTOMER.CUSTOMER_ID.eq(c.getCustomerId())));
            case StaffRecord s -> customer.ADDRESS_ID.in(DSL.select(STAFF.ADDRESS_ID).from(STAFF)
                .where(STAFF.STAFF_ID.eq(s.getStaffId())));
            default -> throw new IllegalArgumentException("not an occupant's record: " + occupant.getClass());
        };
    }

    /**
     * The films the occupant has rented, a customer, or rented out, a staff member: a table neither
     * member is on, the condition answering for the whole predicate.
     */
    public static Condition rentedBy(Film film, UpdatableRecord<?> occupant) {
        var rented = DSL.select(INVENTORY.FILM_ID).from(INVENTORY).join(RENTAL)
            .on(RENTAL.INVENTORY_ID.eq(INVENTORY.INVENTORY_ID));
        return switch (occupant) {
            case null -> DSL.noCondition();
            case CustomerRecord c -> film.FILM_ID.in(rented.where(RENTAL.CUSTOMER_ID.eq(c.getCustomerId())));
            case StaffRecord s -> film.FILM_ID.in(rented.where(RENTAL.STAFF_ID.eq(s.getStaffId())));
            default -> throw new IllegalArgumentException("not an occupant's record: " + occupant.getClass());
        };
    }

    /**
     * A parameter typed as one member's record, which the other member's is not: the store refuses
     * the id there, naming the member whose record it cannot take.
     */
    public static Condition livingWithCustomer(Customer customer, CustomerRecord occupant) {
        return occupant == null ? DSL.noCondition() : customer.ADDRESS_ID.in(DSL.select(CUSTOMER.ADDRESS_ID)
            .from(CUSTOMER).where(CUSTOMER.CUSTOMER_ID.eq(occupant.getCustomerId())));
    }
}
