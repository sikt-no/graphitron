package no.sikt.graphitron.rewrite.model;

import com.palantir.javapoet.ClassName;
import no.sikt.graphitron.command.LaunchSource;
import no.sikt.graphitron.command.UnitRef;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.TableRef;
import no.sikt.graphitron.rewrite.TestFixtures;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which batched children restrict their target to the batch's keys, pinned per step-0 correlation
 * arm: exactly the target lifts, the lifted key and a one-hop foreign key in either direction, each
 * column restricted to the key column whose batch values it equals. A two-hop path, a parent-anchored
 * correlation, a routine's lateral call and a single-table interface child are source lifts and
 * answer empty, so the boundary is a decision rather than whatever the emitters happen to read.
 */
@UnitTier
class KeyRestrictionTest {

    private static final ColumnRef CITY_ID = TestFixtures.col("city_id", "CITY_ID", "java.lang.Integer");
    private static final ColumnRef COUNTRY_ID = TestFixtures.col("country_id", "COUNTRY_ID", "java.lang.Integer");
    private static final ColumnRef ADDRESS_ID = TestFixtures.col("address_id", "ADDRESS_ID", "java.lang.Integer");

    private static final TableRef COUNTRY = TestFixtures.tableRef("country", "COUNTRY", "Country", List.of(COUNTRY_ID));
    private static final TableRef CITY = TestFixtures.tableRef("city", "CITY", "City", List.of(CITY_ID));
    private static final TableRef ADDRESS = TestFixtures.tableRef("address", "ADDRESS", "Address", List.of(ADDRESS_ID));

    /** country -> city, the parent holding the referenced key: city.country_id = country.country_id. */
    private static JoinStep.Hop countryToCities() {
        return TestFixtures.fkJoin(TestFixtures.foreignKeyRef("city_country_id_fkey"),
            COUNTRY, List.of(COUNTRY_ID), CITY, List.of(COUNTRY_ID), null, "city_0");
    }

    /** city -> country, the parent holding the foreign key: country.country_id = city.country_id. */
    private static JoinStep.Hop cityToCountry() {
        return TestFixtures.fkJoin(TestFixtures.foreignKeyRef("city_country_id_fkey"),
            CITY, List.of(COUNTRY_ID), COUNTRY, List.of(COUNTRY_ID), null, "country_0");
    }

    /** city -> address, the second hop of country -> city -> address. */
    private static JoinStep.Hop cityToAddresses() {
        return TestFixtures.fkJoin(TestFixtures.foreignKeyRef("address_city_id_fkey"),
            CITY, List.of(CITY_ID), ADDRESS, List.of(CITY_ID), null, "address_1");
    }

    @Test
    void aLiftedKey_restrictsEachKeyColumnToItself() {
        var lifted = new ParentCorrelation.OnLiftedSlots(CITY, List.of(CITY_ID, COUNTRY_ID));
        assertThat(KeyRestriction.of(lifted, List.of())).hasValueSatisfying(r -> {
            assertThat(r.keyOwner()).isSameAs(CITY);
            assertThat(r.columns()).containsExactly(
                new KeyRestriction.Column(CITY_ID, CITY_ID),
                new KeyRestriction.Column(COUNTRY_ID, COUNTRY_ID));
        });
    }

    @Test
    void oneHopFromTheReferencedKey_restrictsTheTargetsForeignKey() {
        var hop = countryToCities();
        var fk = new ParentCorrelation.OnFkSlots(hop);
        assertThat(KeyRestriction.of(fk, List.of(hop))).hasValueSatisfying(r -> {
            assertThat(r.keyOwner()).isSameAs(COUNTRY);
            // city.country_id restricted to the batch's country ids.
            assertThat(r.columns()).containsExactly(new KeyRestriction.Column(COUNTRY_ID, COUNTRY_ID));
        });
    }

    @Test
    void oneHopFromTheForeignKey_restrictsTheTargetsKey() {
        var hop = cityToCountry();
        var fk = new ParentCorrelation.OnFkSlots(hop);
        assertThat(KeyRestriction.of(fk, List.of(hop))).hasValueSatisfying(r -> {
            assertThat(r.keyOwner()).isSameAs(CITY);
            assertThat(r.columns()).containsExactly(new KeyRestriction.Column(COUNTRY_ID, COUNTRY_ID));
        });
    }

    @Test
    void twoHops_isASourceLift_andRestrictsNothing() {
        var first = countryToCities();
        var fk = new ParentCorrelation.OnFkSlots(first);
        assertThat(KeyRestriction.of(fk, List.of(first, cityToAddresses()))).isEmpty();
    }

    @Test
    void aParentAnchoredCorrelation_restrictsNothing() {
        var conditionHop = TestFixtures.conditionJoin(
            TestFixtures.staticOnlyMethodRef("no.sikt.graphitron.rewrite.TestConditionStub", "join",
                ClassName.get("org.jooq", "Condition")),
            CITY, "city_0");
        var pj = new ParentCorrelation.OnParentJoin(conditionHop, COUNTRY);
        assertThat(KeyRestriction.of(pj, List.of(conditionHop))).isEmpty();
    }

    @Test
    void aSingleTableInterfaceChild_restrictsNothing_onEvenOneHop() {
        // The store keys a child returning a single-table interface as a source lift, a need per
        // member type, so the chain answers empty though its correlation alone would restrict.
        var hop = countryToCities();
        var discriminated = new LaunchSource.DiscriminatedTable(CITY, COUNTRY_ID, List.of(), List.of(), List.of(),
            new LaunchSource.DiscriminatedTable.SelectionRestriction(new UnitRef("test", "Selection"), List.of()));
        var chain = new LaunchSource.DiscriminatedCorrelatedChain(discriminated, List.of(hop),
            new ParentCorrelation.OnFkSlots(hop));
        assertThat(KeyRestriction.of(chain.correlation(), chain.joinPath())).isPresent();
        assertThat(chain.keyRestriction()).isEmpty();
    }

    @Test
    void aRoutinesLateralCall_restrictsNothing() {
        var routineHop = new JoinStep.Hop(
            new TableExpr.RoutineCall(new RoutineRef(ClassName.get("test", "Routines"), "citiesOf", List.of()), CITY),
            new On.Lateral(), COUNTRY, null, "r_0");
        var la = new ParentCorrelation.OnLateralArgs(routineHop);
        assertThat(KeyRestriction.of(la, List.of(routineHop))).isEmpty();
    }
}
