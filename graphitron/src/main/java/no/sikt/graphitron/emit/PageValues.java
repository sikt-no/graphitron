package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.TableRef;

import java.util.List;
import java.util.Objects;

/**
 * What a read of one table's rows in order needs stated, at a root ({@link RootQuery.Emitted}) or
 * under a parent ({@link ChildLoadQuery.Load}): its occurrence and field, the type it returns, the
 * table its rows are read off, the dispatch it picks its order by ({@link OrderDispatchQuery}), the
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
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(selection, "selection");
        facets = List.copyOf(facets);
    }

    /** Whether the connection surfaces facets. */
    public boolean faceted() {
        return !facets.isEmpty();
    }

    /**
     * What a read selects off its rows: one type's projection, or participants a discriminator tells
     * apart. The query building the read decides which, from whether the store states the occurrence
     * participants recognised by a discriminator.
     */
    public sealed interface Selection permits Projected, Participants {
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
