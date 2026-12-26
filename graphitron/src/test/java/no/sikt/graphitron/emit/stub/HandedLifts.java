package no.sikt.graphitron.emit.stub;

import graphql.schema.DataFetchingEnvironment;
import org.jooq.DSLContext;
import org.jooq.Record;

import java.util.ArrayList;
import java.util.List;

/**
 * The lifts a handed child's loader calls, standing in for the generated ones: each call is recorded,
 * with the connection key its context holds and the first column of every key it was handed, and each
 * key answers itself, a key whose first column is {@link #GONE} answering null in its place, as a lift
 * answers a record whose row it does not find.
 */
public final class HandedLifts {

    private HandedLifts() {}

    /** The key no row holds. */
    public static final int GONE = 999999;

    /** One batch a lift ran: the lift's name, the key its context was opened on, each key's first column. */
    public record Call(String lift, Object connection, List<List<Object>> keys) {}

    /** The batches run so far, in order. */
    public static final List<Call> CALLS = new ArrayList<>();

    private static Record answer(Record key) {
        return Integer.valueOf(GONE).equals(key.get(0)) ? null : key;
    }

    /** A list field's lift: a list of keys per parent, each answered in its slot. */
    public static List<List<Record>> list(String lift, DataFetchingEnvironment env, DSLContext dsl,
                                          List<? extends List<? extends Record>> lifted) {
        var keys = new ArrayList<List<Object>>();
        var answers = new ArrayList<List<Record>>();
        for (var parent : lifted) {
            var firsts = new ArrayList<Object>();
            var answered = new ArrayList<Record>();
            for (Record key : parent) {
                firsts.add(key.get(0));
                answered.add(answer(key));
            }
            keys.add(firsts);
            answers.add(answered);
        }
        CALLS.add(new Call(lift, dsl.data(OwnedConnections.KEY), keys));
        return answers;
    }

    /** A single field's lift: one key per parent, each answered in its slot. */
    public static List<Record> single(String lift, DataFetchingEnvironment env, DSLContext dsl,
                                      List<? extends Record> lifted) {
        CALLS.add(new Call(lift, dsl.data(OwnedConnections.KEY),
            lifted.stream().map(key -> List.<Object>of(key.get(0))).toList()));
        return lifted.stream().map(HandedLifts::answer).toList();
    }
}
