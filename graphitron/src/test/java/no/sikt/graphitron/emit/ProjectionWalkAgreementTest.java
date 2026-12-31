package no.sikt.graphitron.emit;

import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.SakilaExampleSchema;
import no.sikt.graphitron.rewrite.model.AliasOwner;
import no.sikt.graphitron.rewrite.model.ResultKeyAliasedField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the walk's field readers read agrees with what the store's units write, over the sakila
 * example's schema: the evidence for handing every unit to the store while the walk's field readers
 * still read it.
 *
 * <p>A field reader reads a result-key alias under the {@link AliasOwner} the walk stamped on its
 * field; the store's unit writes the name under the owner {@link ProjectionQuery.Arm#aliasOwner()}
 * states. {@link ProjectionAliasAgreementTest} holds the two spellings of a prefix equal; this holds
 * the owner each side spells equal, at every coordinate a reader reads by alias.
 */
@PipelineTier
class ProjectionWalkAgreementTest {

    private static GraphitronSchema schema;
    private static Map<String, ProjectionQuery.Unit> units;

    @BeforeAll
    static void capture() {
        schema = SakilaExampleSchema.walked();
        units = SakilaExampleSchema.read(graph -> ProjectionQuery.read(graph.handle()));
    }

    @Test
    @DisplayName("every field read by alias is owned by the type the store's unit writes it under")
    void aliasOwners() {
        // The walk's readers by alias: every field the model stamps an owner on, by coordinate.
        var walked = new TreeMap<String, String>();
        schema.fields().values().forEach(field -> {
            if (field instanceof ResultKeyAliasedField rk) {
                walked.put(field.parentTypeName() + "." + field.name(), owner(rk.aliasOwner()));
            }
            // A participant's cross-table field reads its participant unit's alias by the same two
            // stamps, outside the family.
            if (field instanceof no.sikt.graphitron.rewrite.model.ChildField.ParticipantColumnReferenceField pcrf) {
                walked.put(field.parentTypeName() + "." + field.name(), owner(pcrf.aliasOwner()));
            }
        });
        // The store's owners, by the coordinate of the field each arm reads, under every occurrence.
        var stored = new TreeMap<String, Set<String>>();
        units.values().forEach(unit -> walk(unit.arms(), arm -> stored
            .computeIfAbsent(arm.declaringType() + "." + arm.field(), k -> new TreeSet<>())
            .add(String.valueOf(arm.aliasOwner()))));

        assertThat(walked).as("the example's fields read by alias").hasSizeGreaterThanOrEqualTo(100);
        assertThat(walked.values().stream().filter(o -> !"null".equals(o)).count())
            .as("of them owned by a type, a discriminated participant's or its interface's")
            .isGreaterThanOrEqualTo(10);
        var unread = new TreeSet<>(walked.keySet());
        unread.removeAll(stored.keySet());
        assertThat(unread).as("every field read by alias is written by a store unit").isEmpty();
        var disagreeing = new TreeMap<String, String>();
        walked.forEach((coordinate, owner) -> {
            if (!stored.get(coordinate).equals(Set.of(owner))) {
                disagreeing.put(coordinate, "walk " + owner + ", store " + stored.get(coordinate));
            }
        });
        assertThat(disagreeing).as("and under the owner the reader reads it by").isEmpty();
    }

    private static String owner(AliasOwner owner) {
        return owner instanceof AliasOwner.QualifiedBy qualified ? qualified.owner() : "null";
    }

    /** Each arm among {@code arms} and every arm beneath it. */
    private static void walk(List<ProjectionQuery.Arm> arms, Consumer<ProjectionQuery.Arm> visit) {
        for (var arm : arms) {
            visit.accept(arm);
            walk(arm.nested(), visit);
        }
    }
}
