package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Content;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Stint;
import org.jooq.Condition;

/**
 * Condition methods for the fact document {@code defects/voucher-guard-connection-not-loaded}: one step
 * from {@code stint}, which has no primary key a batch of its rows could be keyed by, to
 * {@code content}, joined by a condition alone.
 *
 * <p>Parameter 0 is the table the step departs and parameter 1 the one it arrives at. The body is not
 * the point.
 */
public final class VoucherGuardFixtures {

    private VoucherGuardFixtures() {}

    /** The content a stint is about. */
    public static Condition contentOf(Stint stint, Content content) {
        return stint.PERSON_ID.eq(content.CONTENT_ID);
    }
}
