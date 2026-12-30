package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN_READ;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_SCALAR_ENUM_LITERAL;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.selectOne;

/**
 * What the walk's fetchers read to decide whether a column read answers a generated enum's value as
 * the value the database stores: the enum classes each text scalar reads that way
 * ({@code graphitron_scalar_enum_literal}), and the fields some use of which reads or may read such a
 * class. A
 * pivot slot and a nested field sharing a type share one fetcher and may read different columns, so
 * the fetcher takes the helper when any use of its field needs it, whichever use is met first.
 */
public final class EnumLiteralQuery {

    private EnumLiteralQuery() {}

    /**
     * The walk's inputs. {@code classesByScalar} maps a scalar to the enum classes it answers as their
     * database literals; {@code literalFields} names the fields, as {@code Type.field}, that some
     * occurrence of reads a column of such a class, as a column or as a {@code @pivot}'s slot, or binds
     * nothing at, so what it reads is not stated: a read by name off a record of no known table.
     */
    public record EnumLiterals(Map<String, Set<String>> classesByScalar, Set<String> literalFields) {
        public EnumLiterals {
            classesByScalar = Map.copyOf(classesByScalar);
            literalFields = Set.copyOf(literalFields);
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
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var cr = GRAPHITRON_OCCURRENCE_COLUMN_READ;
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        var fields = store.dsl()
            .select(o.ELEMENT_COORDINATE)
            .from(cr)
            .join(o).on(o.GRAPH_NAME.eq(cr.GRAPH_NAME), o.COORDINATE.eq(cr.COORDINATE))
            .where(cr.GRAPH_NAME.eq(store.graphName()), cr.ANSWERS.eq("DATABASE_LITERAL"))
            .union(store.dsl()
                .select(o.ELEMENT_COORDINATE)
                .from(o)
                .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
                .join(l).on(l.GRAPH_NAME.eq(f.GRAPH_NAME), l.TYPE_NAME.eq(f.NAMED_TYPE))
                .where(o.GRAPH_NAME.eq(store.graphName()), o.KIND.eq("FIELD"), notExists(selectOne().from(b)
                    .where(b.GRAPH_NAME.eq(o.GRAPH_NAME), b.COORDINATE.eq(o.COORDINATE)))))
            .fetchSet(o.ELEMENT_COORDINATE);
        return new EnumLiterals(classes, fields);
    }
}
