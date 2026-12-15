package no.sikt.graphitron.rewrite;

import graphql.schema.FieldCoordinates;
import no.sikt.graphitron.rewrite.model.GraphitronField;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Output-field classification registry: {@link #classify(FieldCoordinates, GraphitronField)}
 * writes to a private {@code Map<FieldCoordinates, GraphitronField>} and asserts no prior entry.
 * Input fields are not registered here; they are embedded in
 * {@code ArgumentRef.PlainInputArg.fields()} or the consuming carrier by their owner.
 */
public final class FieldRegistry {

    private final Map<FieldCoordinates, GraphitronField> fields = new LinkedHashMap<>();

    /**
     * Register an output field. No schema reaches a double-classification: the per-type pass
     * classifies each type's fields once, and graphql-java refuses a type declaring one field name
     * twice. A second write to a coordinate is therefore a generator bug and throws.
     */
    public void classify(FieldCoordinates coords, GraphitronField field) {
        Objects.requireNonNull(coords, "coords");
        Objects.requireNonNull(field, "field");
        var existing = fields.get(coords);
        if (existing != null) {
            throw new IllegalStateException("field " + coords + " classified more than once: already "
                + existing.getClass().getSimpleName() + ", attempted "
                + field.getClass().getSimpleName()
                + ", which neither the per-type pass nor graphql-java's schema admits");
        }
        fields.put(coords, field);
    }

    /** Returns the current output-field classification for {@code coords}, or {@code null}. */
    public GraphitronField get(FieldCoordinates coords) {
        return fields.get(coords);
    }

    /** Read-only view of all output-field classifications, in insertion order. */
    public Map<FieldCoordinates, GraphitronField> entries() {
        return Collections.unmodifiableMap(fields);
    }
}
