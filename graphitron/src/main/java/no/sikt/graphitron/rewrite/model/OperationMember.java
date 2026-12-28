package no.sikt.graphitron.rewrite.model;


import java.util.List;
import java.util.Map;
import java.util.Objects;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.TableRef;

/**
 * One member of a coordinate's <em>operation set</em>: the 0..N relation
 * {@code coordinate -> operation}, read per coordinate through
 * {@link no.sikt.graphitron.rewrite.GraphitronSchema#operationMembersOf}. Where the retired
 * summary column held one arm per coordinate, a coordinate carries a <em>set</em> of
 * member rows, each minted by its own trigger fact (a table-bound return mints {@link Select},
 * pagination args mint {@link Paginate}, {@code @condition} or filter inputs mint
 * {@link Condition}, {@code @orderBy} mints {@link OrderBy}, the reference fact mints
 * {@link Join}, {@code @mutation} mints the
 * {@link Write} verb); the union is the set, so independent facts add rows instead of
 * multiplying summary arms. A record-read or nesting coordinate has an <em>empty</em> member
 * set: the DataFetcher's existence is the fact, and empty is a value, so there is deliberately
 * no no-operation arm.
 *
 * <p>Each payload-bearing arm carries the payload its trigger fact produces, exactly once, and
 * rejects a vacuous payload at construction (a member whose trigger fired cannot silently drop
 * what the trigger produced). {@link Select} and {@link Join} legitimately carry nothing beyond
 * their trigger reference (a table-bound return; the reference fact) and are exempt by arm, as
 * are the protocol members and {@link Reentry}.
 *
 * <p>Derived from the classified leaves by the compile-total crosswalk in
 * {@link OperationMembers}; the per-trigger walked production replaces that derivation when the
 * trigger slots land, with the view's read surface unchanged.
 */
public sealed interface OperationMember {

    /**
     * The member-kind discriminant: the {@code (coordinate, member)} key's kind column. Every
     * kind admits at most one member per coordinate except {@link #CONDITION}, which is keyed
     * {@code (coordinate, table)} mirroring the back-half condition relation so the join between
     * the two stays 1:1.
     */
    enum Kind {
        SELECT, JOIN, CONDITION, ORDER_BY, PAGINATE, LOOKUP,
        NODE_RESOLVE, ENTITY_RESOLVE, COUNT, FACET, PIVOT, REENTRY, WRITE
    }

    /** The member's kind: the kind column of the {@code (coordinate, member)} key. */
    default Kind kind() {
        return switch (this) {
            case Select _ -> Kind.SELECT;
            case Join _ -> Kind.JOIN;
            case Condition _ -> Kind.CONDITION;
            case OrderBy _, PolymorphicOrderBy _ -> Kind.ORDER_BY;
            case Paginate _ -> Kind.PAGINATE;
            case Lookup _ -> Kind.LOOKUP;
            case NodeResolve _ -> Kind.NODE_RESOLVE;
            case EntityResolve _ -> Kind.ENTITY_RESOLVE;
            case Count _ -> Kind.COUNT;
            case Facet _ -> Kind.FACET;
            case Pivot _ -> Kind.PIVOT;
            case Reentry _ -> Kind.REENTRY;
            case Write _ -> Kind.WRITE;
        };
    }

    /**
     * The projection contribution: the coordinate projects catalog columns or rows into a query
     * unit. Triggered by a catalog-bound target (a table-bound return, a catalog column
     * projection, a polymorphic participant set); carries nothing beyond that trigger reference,
     * which lives on the coordinate's {@link Target} fact.
     */
    record Select() implements OperationMember {}

    /**
     * The cross-table traversal: the coordinate's value lives off the parent's own table,
     * reached by an authored {@code @reference} or an inferred foreign key. Carries nothing
     * beyond the trigger reference; the resolved join path stays the leaf's own component until
     * payloads single-home.
     */
    record Join() implements OperationMember {}

    /**
     * The WHERE contribution against one table: keyed {@code (coordinate, table)}, mirroring the
     * back-half condition relation's key, so a polymorphic coordinate carries one condition
     * member per table-bound participant instead of a fallback beside a one-arm summary. The
     * filter surface preserves the sealed generated-versus-authored {@link WhereFilter} split.
     *
     * <p>Sealed into two arms because the two rows carry genuinely different identities (the
     * {@link Write} sub-family precedent): {@link OnReturnTable} filters the coordinate's own
     * return table, and {@link OnParticipant} filters one table-bound participant of a
     * polymorphic coordinate, carrying the participant reference itself so a consumer naming
     * per-participant output (the back-half glue methods) reads the identity off the arm
     * instead of reverse-mapping it from the table. Both arms answer {@link #table()}, so the
     * {@code (coordinate, table)} key and the 1:1 join with the back-half relation are
     * arm-independent.
     */
    sealed interface Condition extends OperationMember {

        /** The filtered table: the member's key column beside the coordinate. */
        TableRef table();

        /** The lowered filter surface against {@link #table()}; never empty. */
        List<WhereFilter> filters();

        /** The WHERE contribution against the coordinate's own return table. */
        record OnReturnTable(TableRef table, List<WhereFilter> filters) implements Condition {
            public OnReturnTable {
                Objects.requireNonNull(table, "table");
                filters = List.copyOf(filters);
                if (filters.isEmpty()) {
                    throw new IllegalArgumentException(
                        "a condition member exists only when its trigger produced filters; an empty "
                        + "filter surface is the member's absence, not an empty payload");
                }
            }
        }

        /** The WHERE contribution against one table-bound participant's own table. */
        record OnParticipant(ParticipantRef.TableBound participant, List<WhereFilter> filters)
                implements Condition {
            public OnParticipant {
                Objects.requireNonNull(participant, "participant");
                filters = List.copyOf(filters);
                if (filters.isEmpty()) {
                    throw new IllegalArgumentException(
                        "a condition member exists only when its trigger produced filters; an empty "
                        + "filter surface is the member's absence, not an empty payload");
                }
            }

            @Override public TableRef table() {
                return participant.table();
            }
        }
    }

    /** The authoritative ordering contribution. A {@link OrderBySpec.None} is the member's absence. */
    record OrderBy(OrderBySpec orderBy) implements OperationMember {
        public OrderBy {
            Objects.requireNonNull(orderBy, "orderBy");
            if (orderBy instanceof OrderBySpec.None) {
                throw new IllegalArgumentException(
                    "an orderBy member exists only when ordering is resolvable; OrderBySpec.None "
                    + "is the member's absence, not an empty payload");
            }
        }
    }

    /**
     * The ordering contribution of a multi-table polymorphic root: the one field-level
     * {@link PolymorphicOrdering} lowered onto its participant branches, whose slots hold each
     * participant's column. The same {@link Kind#ORDER_BY} member as {@link OrderBy}, one per
     * coordinate; a separate arm because no {@link OrderBySpec} can carry a per-participant column
     * map, and one arm rather than one per participant because the ordering is a field-level fact.
     */
    record PolymorphicOrderBy(PolymorphicOrdering ordering) implements OperationMember {
        public PolymorphicOrderBy {
            Objects.requireNonNull(ordering, "ordering");
        }
    }

    /** The pagination window over the select this coordinate pages. */
    record Paginate(PaginationSpec pagination) implements OperationMember {
        public Paginate {
            Objects.requireNonNull(pagination, "pagination");
        }
    }

    /** The positional {@code @lookupKey} correspondence keying the select it refines. */
    record Lookup(LookupMapping lookupMapping) implements OperationMember {
        public Lookup {
            Objects.requireNonNull(lookupMapping, "lookupMapping");
        }
    }

    /** Relay {@code node} / {@code nodes} protocol resolution. */
    record NodeResolve() implements OperationMember {}

    /** Federation {@code _entities} protocol resolution. Modeled-but-unpopulated: no classified leaf mints it. */
    record EntityResolve() implements OperationMember {}

    /**
     * Connection {@code totalCount}. Modeled-but-unpopulated: the synthesised connection fields
     * are not classified coordinates, so the fact rides the paginating coordinate's launcher row
     * until the synthesised-fields coordinate question is decided.
     */
    record Count() implements OperationMember {}

    /** Connection facets. Modeled-but-unpopulated, for the same coordinate-home reason as {@link Count}. */
    record Facet() implements OperationMember {}

    /**
     * The discriminator-keyed row-to-column pivot verb ({@code @pivot}), carrying exactly the
     * aggregate operation's parameters: each selected slot projects
     * {@code max(value) FILTER (WHERE discriminator = token)} against {@link #table()}. The arm
     * carries its table the way {@link Condition} does ({@link ColumnRef} names no table, so the
     * arm must, or every consumer joins two homes); the target half of the pivot (the projection
     * type and its slot leaves) and the join half (the single FK hop) stay on the consuming
     * leaf's {@link PivotSpec}, and {@link PivotSpec#checkMemberAgreement} pins the two records
     * to one coordinate from both leaf constructors.
     *
     * @param table the attribute table the discriminator and value columns resolve against
     *     (the leaf's join-path terminus).
     * @param discriminator the resolved {@code on:} column.
     * @param value the resolved {@code value:} column whose per-token aggregate fills each slot.
     * @param tokenBySlot the resolved slot → discriminator-token map, keyed by slot SDL name;
     *     built at classify time from the {@code vocabulary:} enum's text mapping when given,
     *     by identity when omitted.
     */
    record Pivot(
        TableRef table,
        ColumnRef discriminator,
        ColumnRef value,
        Map<String, String> tokenBySlot
    ) implements OperationMember {
        public Pivot {
            Objects.requireNonNull(table, "table");
            Objects.requireNonNull(discriminator, "discriminator");
            Objects.requireNonNull(value, "value");
            tokenBySlot = Map.copyOf(tokenBySlot);
        }
    }

    /**
     * The site-level keyed re-query: this coordinate's own emit includes the
     * {@code VALUES(idx, key...)} join re-projecting the target {@code @table} from keys held at
     * the source. Minted exactly where the site-level reentry fact holds, so
     * {@link OutputField#emitsKeyedReQuery()} is a member-presence read.
     */
    record Reentry() implements OperationMember {}

    /**
     * The write verb the walk classifies: a database-routine write, whose call surface stays the
     * leaf's {@link RoutineChain}. A mutation root INSERT, UPDATE or DELETE is the store's whole
     * and carries no member here.
     */
    sealed interface Write extends OperationMember {

        /**
         * A database-routine write: the routine call is the write verb, committed before the
         * chain's follow-up re-read. The call surface and hops stay the leaf's
         * {@link RoutineChain} (the leaf's own {@code chain} component), a source-side fact.
         */
        record RoutineWrite() implements Write {}
    }
}
