package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Stint;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.StintCrew;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.StintPerson;
import org.jooq.Condition;

/**
 * Condition methods for the fact document {@code scenarios/nested-child-load-occurrences}: one step to
 * {@code stint_crew}, joined by a condition, declared for each table a field of a type with no table of
 * its own is reached from, one of which has no primary key a batch of its rows could be keyed by.
 *
 * <p>Parameter 0 is the table the step departs and parameter 1 the one it arrives at. The bodies are
 * not the point.
 */
public final class NestedOccurrenceFixtures {

    private NestedOccurrenceFixtures() {}

    /** The crew member a person is: the overload a step from stint_person takes. */
    public static Condition crewOf(StintPerson person, StintCrew crew) {
        return person.PERSON_ID.eq(crew.PERSON_ID);
    }

    /** The crew member a stint is served by: the overload a step from stint takes. */
    public static Condition crewOf(Stint stint, StintCrew crew) {
        return stint.PERSON_ID.eq(crew.PERSON_ID);
    }
}
