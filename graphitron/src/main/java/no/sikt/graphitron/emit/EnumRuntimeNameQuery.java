package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENUM_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;

/**
 * The name each enum value is bound by at run time: the name its {@code @field(name:)} writes, else
 * its own. The emitted schema publishes no {@code @field}, so an enum's schema class takes everything
 * else a value carries from that schema and this from the store.
 */
public final class EnumRuntimeNameQuery {

    private EnumRuntimeNameQuery() {}

    /**
     * One enum's runtime names by value name. An enum federation brings in, {@code link__Purpose}
     * say, is written by no document of the graph: the store states no values for it, no
     * {@code @field} can name one, and each is bound by its own name.
     */
    public record Names(Map<String, String> byValue, boolean federation) {
        public Names {
            byValue = Map.copyOf(byValue);
        }

        /** The name {@code value} is bound by, empty where the store states no such value of the enum. */
        public Optional<String> of(String value) {
            return federation ? Optional.of(value) : Optional.ofNullable(byValue.get(value));
        }
    }

    /** The runtime names of every enum the graph declares, by enum name. */
    public static Map<String, Names> read(StoreHandle store) {
        var t = GRAPHITRON_TYPE;
        var v = GRAPHITRON_ENUM_VALUE;
        var byEnum = new HashMap<String, Names>();
        store.dsl().select(t.TYPE_NAME, t.ORIGIN, v.VALUE_NAME, v.RUNTIME_NAME)
            .from(t)
            .leftJoin(v).on(v.GRAPH_NAME.eq(t.GRAPH_NAME)).and(v.TYPE_NAME.eq(t.TYPE_NAME))
            .where(t.GRAPH_NAME.eq(store.graphName())).and(t.KIND.eq("ENUM"))
            .fetchGroups(t.TYPE_NAME)
            .forEach((name, rows) -> {
                var byValue = new HashMap<String, String>();
                rows.stream().filter(r -> r.value3() != null).forEach(r -> byValue.put(r.value3(), r.value4()));
                byEnum.put(name, new Names(byValue, "FEDERATION".equals(rows.get(0).value2())));
            });
        return byEnum;
    }
}
