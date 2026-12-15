package no.sikt.graphitron.rewrite.model;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.TableRef;

import java.util.List;

/**
 * The columns a record-carrier DML statement's {@code RETURNING} captures, decided by the
 * classifier: the write table's primary key. The data field's follow-up SELECT supplies the rest,
 * so an emitter reads the record shape off this one value rather than re-deciding it per verb.
 */
public record Returning(List<ColumnRef> primaryKey) {

    public Returning {
        primaryKey = List.copyOf(primaryKey);
    }

    /** The primary key of {@code table}. */
    public static Returning primaryKeyOf(TableRef table) {
        return new Returning(table.primaryKeyColumns());
    }

    /** Every captured column. */
    public List<ColumnRef> columns() {
        return primaryKey;
    }
}
