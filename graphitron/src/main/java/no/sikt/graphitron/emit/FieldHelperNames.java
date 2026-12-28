package no.sikt.graphitron.emit;

/**
 * The names of the helper methods a fetcher class holds beside a field's own fetcher, each the
 * field's name, {@code $} and the helper's part. No GraphQL name may hold a {@code $}, so a helper
 * never shares its name with the fetcher of a neighbouring field: named {@code createFilmCall}, the
 * body of {@code createFilm} made the method reference to a field {@code createFilmCall}'s fetcher
 * ambiguous, and the generated class did not compile. Each is declared and called by the one
 * spelling here.
 */
public final class FieldHelperNames {

    private FieldHelperNames() {}

    /** The read of a root field's rows, the method its frame calls. */
    public static String rows(String fieldName) {
        return of(fieldName, "Rows");
    }

    /** The read of a child field's rows by its parents' keys, the frame calling it named {@code frameName}. */
    static String load(String frameName) {
        return of(frameName, "Load");
    }

    /** The field's body, the method its frame calls. */
    public static String call(String fieldName) {
        return of(fieldName, "Call");
    }

    /** The re-read of the rows the body wrote or was handed, as the field's type. */
    public static String lift(String fieldName) {
        return of(fieldName, "Lift");
    }

    /** The re-read of the records of one participant, {@code typeName}, of the field's type. */
    static String lift(String fieldName, String typeName) {
        return of(of(fieldName, typeName), "Lift");
    }

    /** The builder of one written record from one input object. */
    static String record(String fieldName) {
        return of(fieldName, "Record");
    }

    /** The cells of one record an update matches its rows by and sets. */
    static String cells(String fieldName) {
        return of(fieldName, "Cells");
    }

    /** The call alone, where what it answers is re-read after the commit. */
    static String answer(String fieldName) {
        return of(fieldName, "Answer");
    }

    /** The transaction around the call that writes its messages. */
    static String written(String fieldName) {
        return of(fieldName, "Written");
    }

    /** The writer of the field's outbox messages, inside the write's transaction. */
    static String outbox(String fieldName) {
        return of(fieldName, "Outbox");
    }

    /** The writer of the event that opens the field's transaction. */
    static String outboxBegin(String fieldName) {
        return of(fieldName, "OutboxBegin");
    }

    /** The writer of the same keys under the continuation event. */
    static String outboxContinue(String fieldName) {
        return of(fieldName, "OutboxContinue");
    }

    /** The writer of the field's failure messages, after its transaction rolled back. */
    static String outboxFailed(String fieldName) {
        return of(fieldName, "OutboxFailed");
    }

    private static String of(String name, String part) {
        return name + "$" + part;
    }
}
