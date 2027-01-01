package no.sikt.graphitron.rewrite.model;

import java.util.List;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.TableRef;

/**
 * An implementing or member type of an interface or union.
 *
 * <p>{@link TableBound} is a participant on the discriminated table or on a table of a multi-table
 * interface or union; {@link Unbound} covers participants without a backing table.
 */
public sealed interface ParticipantRef permits ParticipantRef.TableBound, ParticipantRef.Unbound {

    /** The simple GraphQL type name (e.g. {@code "Film"}). */
    String typeName();

    /**
     * A single-table participant.
     *
     * <p>{@code table} is always non-null. {@code discriminatorValue} is the value from
     * {@code @discriminator(value:)} on this type, or {@code null} when the directive is absent.
     * Only populated for {@link GraphitronType.TableInterfaceType} participants; always {@code null}
     * for plain {@link GraphitronType.InterfaceType} (multi-table) participants.
     *
     * <p>{@code crossTableFields} lists the participant's fields whose value lives on a different
     * table than the participant's own ({@code @reference}-traversed), each classified a
     * {@link no.sikt.graphitron.rewrite.model.ChildField.ParticipantColumnReferenceField}. Empty for participants without cross-table fields, and always empty for
     * {@link GraphitronType.InterfaceType} / {@link GraphitronType.UnionType} participants
     * (multi-table polymorphism does not project cross-table fields through this path).
     */
    record TableBound(String typeName, TableRef table, String discriminatorValue,
                      List<CrossTableField> crossTableFields)
            implements ParticipantRef {

        public TableBound {
            crossTableFields = List.copyOf(crossTableFields);
        }

        /** Convenience constructor for participants with no cross-table fields. */
        public TableBound(String typeName, TableRef table, String discriminatorValue) {
            this(typeName, table, discriminatorValue, List.of());
        }

        /**
         * A participant field whose value lives on a different table than the participant's own.
         * The participant's projection unit projects {@link #column} as a correlated subselect
         * over {@link #hop}, and a per-field fetcher reads it back from the result {@code Record}.
         *
         * <p>{@code hop} is the single-hop {@code @reference} from the interface table to
         * the cross table (exposed via {@link #targetTable()}). Its {@code sourceColumns} sit on
         * the interface table (FK holder) and its {@code targetColumns} sit on the referenced
         * side; the generator correlates the subselect by equating the two arity-1 column lists.
         */
        public record CrossTableField(
            String fieldName,
            ColumnRef column,
            JoinStep.Hop hop
        ) {
            public CrossTableField {
                if (!(hop.on() instanceof On.ColumnPairs)) {
                    throw new IllegalArgumentException(
                        "CrossTableField.hop must be FK-derived (On.ColumnPairs); got " + hop.on());
                }
            }
            /** The FK-derived column pairs of the single cross-table hop. */
            public On.ColumnPairs pairs() { return (On.ColumnPairs) hop.on(); }
            /** The cross table this field is read from; equivalent to {@code hop().targetTable()}. */
            public TableRef targetTable() { return hop.targetTable(); }
        }
    }

    /**
     * A non-table-backed participant.
     *
     * <p>Used for {@code @error} types, structural interfaces, and other types that carry no
     * jOOQ table. Generator switches must handle this variant and skip SQL-emitting paths.
     */
    record Unbound(String typeName) implements ParticipantRef {}
}
