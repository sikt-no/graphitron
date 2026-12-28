package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.CustomerRecord;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import no.sikt.graphitron.rewrite.test.services.AbstractFilmDraft;
import org.jooq.Condition;
import org.jooq.Table;
import org.jooq.TableRecord;
import org.jooq.impl.DSL;

/**
 * {@code @condition} methods taking beans the store judges before a condition is emitted: a bean no
 * other package can construct, an abstract one, and record beans whose members a decoded node id
 * lands in. Never called.
 */
public final class ConditionBeanShapeFixtures {

    private ConditionBeanShapeFixtures() {}

    /** Package-private: a condition generated in another package cannot construct it. */
    record PrivateFilter(String title) {}

    /** A member typed as film's own record. */
    public record FilmRecordFilter(FilmRecord film) {}

    /** A member typed as customer's own record, which staff's is not. */
    public record CustomerRecordFilter(CustomerRecord occupant) {}

    /** A member typed as a record supertype every table's record has. */
    public record TableRecordFilter(TableRecord<?> occupant) {}

    /** Takes a bean nothing outside this package constructs. */
    public static Condition byPrivate(Table<?> table, PrivateFilter filter) {
        return DSL.noCondition();
    }

    /** Takes a bean nothing constructs, being abstract. */
    public static Condition byAbstract(Table<?> table, AbstractFilmDraft draft) {
        return DSL.noCondition();
    }

    /** Takes a bean whose member is film's record. */
    public static Condition byFilmRecord(Table<?> table, FilmRecordFilter filter) {
        return DSL.noCondition();
    }

    /** Takes a bean whose member is customer's record. */
    public static Condition byCustomerRecord(Table<?> table, CustomerRecordFilter filter) {
        return DSL.noCondition();
    }

    /** Takes a bean whose member is any table's record. */
    public static Condition byTableRecord(Table<?> table, TableRecordFilter filter) {
        return DSL.noCondition();
    }
}
