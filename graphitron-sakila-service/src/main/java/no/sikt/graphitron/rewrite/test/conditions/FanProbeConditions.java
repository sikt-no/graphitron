package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.FanBase;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.FanTarget;
import org.jooq.Condition;
import org.jooq.impl.DSL;

/**
 * The {@code condition:} hops from a {@code fan_base} row to its participant's {@code fan_target},
 * each joined through {@code fan_kind_probe}, which raises when it is called for a row of another
 * participant. A query selecting both participants' probed targets over mixed rows therefore
 * succeeds only where each participant's subquery runs for that participant's rows alone.
 */
public final class FanProbeConditions {

    private FanProbeConditions() {}

    /** {@code FanAlpha}'s target over its own foreign key column, probed for {@code ALPHA} rows. */
    public static Condition alphaTarget(FanBase base, FanTarget target) {
        return target.FAN_TARGET_ID.eq(probe(base, "ALPHA", base.ALPHA_TARGET_ID));
    }

    /** {@code FanBeta}'s target over its own foreign key column, probed for {@code BETA} rows. */
    public static Condition betaTarget(FanBase base, FanTarget target) {
        return target.FAN_TARGET_ID.eq(probe(base, "BETA", base.BETA_TARGET_ID));
    }

    private static org.jooq.Field<Integer> probe(FanBase base, String expected, org.jooq.Field<Integer> targetId) {
        return DSL.function(DSL.name("public", "fan_kind_probe"), Integer.class,
            base.FAN_KIND, DSL.inline(expected), targetId);
    }
}
