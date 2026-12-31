package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.TableRef;

import java.util.List;
import java.util.Objects;

/**
 * What a read of one table's rows in order needs stated, at a root ({@link RootQuery.Emitted}) or
 * under a parent ({@link ChildLoadQuery.Load}): its occurrence and field, the type it returns, the
 * table its rows are read off, {@code null} where they are participants' each on a table of its own ({@link OnTables}), the dispatch it picks its order by ({@link OrderDispatchQuery}), the
 * page it serves where the client asks for none ({@code null} for a list or a record), what it selects
 * off its rows ({@link Selection}), the connection it runs on where the store states one, and the
 * condition method its table has, {@code null} where it has none, which the read calls on that table
 * ({@link RootReadEmitter#conditionCall}), and the facets its connection surfaces in the order it
 * surfaces them ({@link ConnectionFacetsQuery}), none for a connection surfacing none and for a list or
 * a record.
 */
public record PageValues(String coordinate, String parentType, String fieldName, String returnType,
                         TableRef table, OrderDispatchQuery.Dispatch dispatch,
                         Integer pageSize, Selection selection, ConnectionQuery.Outcome connection,
                         RootQuery.Signature condition, List<ConnectionFacetsQuery.Facet> facets) {
    public PageValues {
        Objects.requireNonNull(coordinate, "coordinate");
        Objects.requireNonNull(parentType, "parentType");
        Objects.requireNonNull(fieldName, "fieldName");
        Objects.requireNonNull(returnType, "returnType");
        Objects.requireNonNull(selection, "selection");
        if (table == null != selection instanceof OnTables || selection instanceof OnTables && condition != null) {
            throw new IllegalArgumentException(coordinate + ": a read over participants on tables of their own"
                + " has no one table or condition of its own, its queries each their participant's, and every"
                + " other read has its table");
        }
        facets = List.copyOf(facets);
    }

    /** Whether the connection surfaces facets. */
    public boolean faceted() {
        return !facets.isEmpty();
    }

    /**
     * What a read selects off its rows: one type's projection, participants a discriminator tells
     * apart, or one participant of an interface whose participants sit on tables of their own. The
     * query building the read decides which, from whether the store states the occurrence participants
     * recognised by a discriminator, and whether the read lands as its field's type or as one of those
     * participants.
     */
    public sealed interface Selection permits Projected, Participants, Typed, OnTables, Pivoted {
        /** The types whose {@code $project} this read hands its rows to, where the store emits that projection. */
        List<String> projectedTypes();
    }

    /**
     * The rows are {@code typeName}'s, selected by its projection, which takes the executing
     * {@code DSLContext} where it reads the session.
     */
    public record Projected(String typeName, boolean takesSession) implements Selection {
        public Projected {
            Objects.requireNonNull(typeName, "typeName");
        }

        /**
         * The one type, where its projection reads no session: a unit reading the session is held
         * from the flip on that ground alone.
         */
        @Override
        public List<String> projectedTypes() {
            return takesSession ? List.of() : List.of(typeName);
        }
    }

    /**
     * The rows are {@code typeName}'s, one participant of an interface whose participants sit on
     * tables of their own: its projection handed only {@code typeName}'s occurrences of the fetched
     * field's selection, so a field another participant's fragment selects under the same key never
     * reaches it, and each row carrying {@code typeName} as the constant column
     * {@link QueryNodeEmitter#TYPENAME_COLUMN}, which the type resolver reads. The
     * projection takes the executing {@code DSLContext} where it reads the session.
     */
    public record Typed(String typeName, boolean takesSession) implements Selection {
        public Typed {
            Objects.requireNonNull(typeName, "typeName");
        }

        /** The one type, where its projection reads no session, as {@link Projected#projectedTypes}. */
        @Override
        public List<String> projectedTypes() {
            return takesSession ? List.of() : List.of(typeName);
        }
    }

    /**
     * The rows are participants', each on a table of its own and read by a query of its own
     * ({@link ChildLoadQuery.OnTables}), each selected as {@link ParticipantsQuery.Member#typed} states it,
     * the participants as a root over them reads them, in rank order.
     */
    public record OnTables(ParticipantsQuery participants) implements Selection {
        public OnTables {
            java.util.Objects.requireNonNull(participants, "participants");
        }

        @Override
        public List<String> projectedTypes() {
            return participants.typed().stream().flatMap(p -> p.projectedTypes().stream()).toList();
        }
    }

    /**
     * The rows a {@code @pivot}'s path reaches, aggregated into one record per parent: each selected slot
     * the aggregate {@link PivotUnitEmitter} selects through the pivot's own unit, so a parent no row
     * reaches still answers a record, every slot null. No type's projection selects them.
     */
    public record Pivoted(PivotQuery.Pivot pivot) implements Selection {
        public Pivoted {
            Objects.requireNonNull(pivot, "pivot");
        }

        @Override
        public List<String> projectedTypes() {
            return List.of();
        }
    }

    /** The rows are participants' a discriminator tells apart, each selected as {@code told} states it. */
    public record Participants(RootQuery.Discriminated told) implements Selection {
        public Participants {
            Objects.requireNonNull(told, "told");
        }

        @Override
        public List<String> projectedTypes() {
            return List.copyOf(told.participantTypes());
        }
    }
}
