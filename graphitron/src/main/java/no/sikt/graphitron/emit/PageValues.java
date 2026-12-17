package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.TableRef;

import java.util.List;
import java.util.Objects;

/**
 * What a read of one table's rows in order needs stated, at a root ({@link RootQuery.Emitted}) or
 * under a parent ({@link ChildLoadQuery.Load}): its occurrence and field, the type it returns, the
 * table its rows are read off, the keys of its default order and the order method it is read in, the
 * page it serves where the client asks for none ({@code null} for a list or a record), its
 * participants where a discriminator tells them apart ({@code null} otherwise), the connection it runs
 * on where the store states one, whether its type's projection reads the session, and the condition
 * method its table has, {@code null} where it has none, which the read calls on that table
 * ({@link RootReadEmitter#conditionCall}).
 */
public record PageValues(String coordinate, String parentType, String fieldName, String returnType,
                         TableRef table, List<RootQuery.Key> order, RootQuery.DefaultOrder defaultOrder,
                         Integer pageSize, RootQuery.Discriminated discriminated,
                         ConnectionQuery.Outcome connection, boolean projectionTakesSession,
                         RootQuery.Signature condition) {
    public PageValues {
        Objects.requireNonNull(coordinate, "coordinate");
        Objects.requireNonNull(parentType, "parentType");
        Objects.requireNonNull(fieldName, "fieldName");
        Objects.requireNonNull(returnType, "returnType");
        Objects.requireNonNull(table, "table");
        order = List.copyOf(order);
    }
}
