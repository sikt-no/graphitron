package no.sikt.graphitron.rewrite.generators.util;

import no.sikt.graphitron.emit.EntityKeyQuery;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link EntityTenantRouting#fromWalk}'s agreement between the walk and the store on which entities
 * exist: the store is the authority, so an entity it resolves that the walk lost would be dispatched
 * with no tenant routing at all, and is a generator defect rather than an empty routing.
 */
@UnitTier
class EntityTenantRoutingTest {

    private static EntityKeyQuery.Entity city(boolean resolvable) {
        var cityId = new EntityKeyQuery.KeyField("cityId",
            new EntityKeyQuery.Column("city_id", "CITY_ID", Integer.class.getName(), Integer.class.getName()));
        return new EntityKeyQuery.Entity("City", "public", "city", "test.City", "CITY", "test.Tables",
            List.of(new EntityKeyQuery.Alternative.Direct(0, List.of(cityId), resolvable)));
    }

    @Test
    void aResolvableStoreEntityTheWalkLacksThrows() {
        assertThatThrownBy(() -> EntityTenantRouting.fromWalk(Map.of(), Map.of(), List.of(city(true))))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("'City'")
            .hasMessageContaining("walk");
    }

    @Test
    void aStoreEntityNotResolvedHereNeedsNoWalkEntry() {
        assertThat(EntityTenantRouting.fromWalk(Map.of(), Map.of(), List.of(city(false))).boundOf("City"))
            .isEmpty();
    }
}
