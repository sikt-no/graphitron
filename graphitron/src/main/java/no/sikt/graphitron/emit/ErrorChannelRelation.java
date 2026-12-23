package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER_OUTCOME;

/**
 * Which outcome type each producer catches into, as the store states it
 * ({@code graphitron_producer_outcome}). A channel's dispatch table is a fact about its outcome
 * type, since the handlers are the errors field's members and every producer of one outcome type
 * catches into the same field. So there is one table per outcome type, emitted by
 * {@link ErrorMappingsEmitter}, and a producer finds its table through its outcome type here.
 *
 * @param outcomeByProducer the outcome type each producer catches into, by {@code Type.field}
 */
public record ErrorChannelRelation(Map<String, String> outcomeByProducer) {

    public ErrorChannelRelation {
        outcomeByProducer = Map.copyOf(outcomeByProducer);
    }

    /** No channel at all: what a generator run without a store reads. */
    public static ErrorChannelRelation empty() {
        return new ErrorChannelRelation(Map.of());
    }

    /** Every channel of the store's graph. */
    public static ErrorChannelRelation read(StoreHandle store) {
        var o = GRAPHITRON_PRODUCER_OUTCOME;
        var outcomeByProducer = new LinkedHashMap<String, String>();
        store.dsl()
            .select(o.TYPE_NAME, o.FIELD_NAME, o.OUTCOME_TYPE_NAME)
            .from(o)
            .where(o.GRAPH_NAME.eq(store.graphName()))
            .forEach(r -> outcomeByProducer.put(r.value1() + "." + r.value2(), r.value3()));
        return new ErrorChannelRelation(outcomeByProducer);
    }

    /** The outcome type the producer at {@code typeName.fieldName} catches into, if it catches. */
    public Optional<String> outcomeOf(String typeName, String fieldName) {
        return Optional.ofNullable(outcomeByProducer.get(typeName + "." + fieldName));
    }
}
