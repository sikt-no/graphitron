package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_SCALAR_ENUM_LITERAL;

/**
 * What the walk's fetchers read to decide whether a column read answers a generated enum's value as
 * the value the database stores: the enum classes each text scalar reads that way
 * ({@code graphitron_scalar_enum_literal}), and the types some {@code @pivot} returns, on which every
 * column read asks only whether its scalar reads any class that way, since a pivot slot and a nested
 * field sharing such a type share one fetcher and may read different columns.
 */
public final class EnumLiteralQuery {

    private EnumLiteralQuery() {}

    /**
     * The walk's inputs. {@code classesByScalar} maps a scalar to the enum classes it answers as their
     * database literals; {@code pivotResultTypes} names the types a {@code @pivot} returns.
     */
    public record EnumLiterals(Map<String, Set<String>> classesByScalar, Set<String> pivotResultTypes) {
        public EnumLiterals {
            classesByScalar = Map.copyOf(classesByScalar);
            pivotResultTypes = Set.copyOf(pivotResultTypes);
        }

        /** None: no scalar reads an enum class as its literal. */
        public static EnumLiterals none() {
            return new EnumLiterals(Map.of(), Set.of());
        }

        /** Whether {@code scalar} answers a value of {@code classFqn} as its database literal. */
        public boolean reads(String scalar, String classFqn) {
            return classesByScalar.getOrDefault(scalar, Set.of()).contains(classFqn);
        }

        /** Whether {@code scalar} answers a value of any enum class as its database literal. */
        public boolean readsAny(String scalar) {
            return classesByScalar.containsKey(scalar);
        }
    }

    public static EnumLiterals read(StoreHandle store) {
        var l = GRAPHITRON_SCALAR_ENUM_LITERAL;
        var classes = store.dsl()
            .selectDistinct(l.TYPE_NAME, l.CLASS_FQN)
            .from(l)
            .where(l.GRAPH_NAME.eq(store.graphName()))
            .fetch()
            .stream()
            .collect(Collectors.groupingBy(r -> r.get(l.TYPE_NAME),
                Collectors.mapping(r -> r.get(l.CLASS_FQN), Collectors.toUnmodifiableSet())));
        var da = GRAPHITRON_DIRECTIVE_APPLICATION;
        var ft = GRAPHITRON_FIELD_TARGET;
        var pivots = store.dsl()
            .selectDistinct(ft.TARGET_TYPE_NAME)
            .from(da)
            .join(ft).on(ft.GRAPH_NAME.eq(da.GRAPH_NAME),
                da.COORDINATE.eq(ft.TYPE_NAME.concat(".").concat(ft.FIELD_NAME)))
            .where(da.GRAPH_NAME.eq(store.graphName()), da.DIRECTIVE_NAME.eq("pivot"))
            .fetchSet(ft.TARGET_TYPE_NAME);
        return new EnumLiterals(classes, pivots);
    }
}
