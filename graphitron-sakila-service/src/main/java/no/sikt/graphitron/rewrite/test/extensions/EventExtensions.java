package no.sikt.graphitron.rewrite.test.extensions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.JtiEventNote;
import org.jooq.Field;
import org.jooq.impl.DSL;

/**
 * {@code @externalField} helpers for a joined-table participant: each takes the participant's own
 * table, which is the participant row the lookup after the page reads.
 *
 * <p>Wired by {@code EventNote.noteLength}.
 */
public final class EventExtensions {

    private EventExtensions() {}

    /** The length of the note's text, computed off the participant's own row. */
    public static Field<Integer> noteLength(JtiEventNote note) {
        return DSL.length(note.NOTE);
    }
}
