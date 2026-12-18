package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.JtiEvent;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.JtiEventNote;
import org.jooq.Condition;
import org.jooq.Record1;
import org.jooq.impl.DSL;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Condition methods on {@code jti_event}, the table the participants of the joined-table {@code Event}
 * interface share, for a child connection over that interface filtered inside each parent's page: on
 * the field, on an argument, on an input field, and on an argument whose path reaches a participant's
 * own table.
 */
public final class EventConditionFixtures {

    private EventConditionFixtures() {}

    /** The field's own condition: only events carrying a title. */
    public static Condition titled(JtiEvent event) {
        return event.TITLE.isNotNull();
    }

    /** A field's own condition: every event but the plain ones, which sit on the interface's table alone. */
    public static Condition notPlain(JtiEvent event) {
        return event.EVENT_KIND.ne("PLAIN");
    }

    /** An argument's or input field's condition: events whose title starts with the prefix, every event where none is given. */
    public static Condition titlePrefix(JtiEvent event, String titlePrefix) {
        return titlePrefix == null ? DSL.noCondition() : event.TITLE.startsWith(titlePrefix);
    }

    /** An argument's condition on the note a path from the event reaches: its note starts with the prefix. */
    public static Condition notePrefix(JtiEventNote note, String notePrefix) {
        return note.NOTE.startsWith(notePrefix);
    }

    /** A path's condition from an event to the events of its stream, itself among them: a hop from jti_event back to jti_event. */
    public static Condition sameStream(JtiEvent event, JtiEvent other) {
        return event.STREAM_ID.eq(other.STREAM_ID);
    }

    /** Every call's streams, in the order the calls came, for a test reading what the method was handed. */
    public static final List<Set<Record1<Integer>>> RECEIVED = Collections.synchronizedList(new ArrayList<>());

    /** A condition taking the batch's streams, as keys of the parent's table. */
    public static Condition inStreamsOfBatch(JtiEvent event, Set<Record1<Integer>> streams) {
        RECEIVED.add(streams);
        return event.STREAM_ID.in(streams.stream().map(Record1::value1).toList());
    }
}
