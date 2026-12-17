package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Party;
import org.jooq.Condition;
import org.jooq.impl.DSL;

/**
 * Condition methods on {@code party}, the table the participants of the joined-table {@code Party}
 * interface share: one a field carries as its own, and one an argument carries.
 */
public final class PartyConditionFixtures {

    private PartyConditionFixtures() {}

    /** A field's own condition: every party but the companies, whose detail sits on party_company. */
    public static Condition notCompany(Party party) {
        return party.PARTY_KIND.ne("COMPANY");
    }

    /** An argument's condition: parties whose display name starts with the prefix, every party where none is given. */
    public static Condition displayNamePrefix(Party party, String namePrefix) {
        return namePrefix == null ? DSL.noCondition() : party.DISPLAY_NAME.startsWith(namePrefix);
    }
}
