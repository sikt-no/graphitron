package no.sikt.graphitron.rewrite;

import org.jooq.Condition;
import org.jooq.Table;

import java.util.List;
import java.util.Set;

/**
 * Fixtures for the carrier a {@code @condition} parameter bound to a GraphQL input-object slot
 * receives: the beans built from the map graphql-java delivers, and the types that are not one. Every method is a binding-shape fixture only; none is called.
 */
public final class TestConditionCarrierStub {

    private TestConditionCarrierStub() {}

    public static Condition carrierString(Table<?> table, String input) {
        throw new UnsupportedOperationException();
    }

    public static Condition carrierRecord(Table<?> table, CarrierRecord input) {
        throw new UnsupportedOperationException();
    }

    public static Condition carrierRecordList(Table<?> table, List<CarrierRecord> input) {
        throw new UnsupportedOperationException();
    }

    public static Condition carrierRecordSet(Table<?> table, Set<CarrierRecord> input) {
        throw new UnsupportedOperationException();
    }

    /** Input-field-level twin of {@link #carrierRecord}, named after the input field it sits on. */
    public static Condition carrierRecordInner(Table<?> table, CarrierRecord inner) {
        throw new UnsupportedOperationException();
    }

    /** A list of records, one per element of a list of input objects an input field holds. */
    public static Condition carrierPairList(Table<?> table, List<PairRecord> input) {
        throw new UnsupportedOperationException();
    }

    /** A record mirroring {@code PairInput { actorId: Int filmId: Int! }}. */
    public record PairRecord(Integer actorId, Integer filmId) {}

    public static Condition carrierSetterBean(Table<?> table, CarrierSetterBean input) {
        throw new UnsupportedOperationException();
    }

    public static Condition carrierRecordExtraComponent(Table<?> table, CarrierRecordExtraComponent input) {
        throw new UnsupportedOperationException();
    }

    /** A record bean mirroring {@code CarrierFilter { title: String }}. */
    public record CarrierRecord(String title) {}

    /** A record whose second component has no SDL field to bind it. */
    public record CarrierRecordExtraComponent(String title, String rating) {}

    /** A setter bean with a nested bean member, mirroring {@code CarrierOuter}. */
    public static class CarrierSetterBean {
        private String title;
        private CarrierNested inner;

        public void setTitle(String title) { this.title = title; }
        public void setInner(CarrierNested inner) { this.inner = inner; }
        public String getTitle() { return title; }
        public CarrierNested getInner() { return inner; }
    }

    /** The nested member of {@link CarrierSetterBean}. */
    public static class CarrierNested {
        private String title;

        public void setTitle(String title) { this.title = title; }
        public String getTitle() { return title; }
    }
}
