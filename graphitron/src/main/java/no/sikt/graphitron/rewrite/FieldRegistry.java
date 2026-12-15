package no.sikt.graphitron.rewrite;

import graphql.language.SourceLocation;
import graphql.schema.FieldCoordinates;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.InputField;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import no.sikt.graphitron.model.diagnostics.Rejection;

/**
 * Field-axis classification registry. Two named operations:
 *
 * <ul>
 *   <li>{@link #classify(FieldCoordinates, GraphitronField)} — output-field path. Writes
 *       to a private {@code Map<FieldCoordinates, GraphitronField>} (the previously bare
 *       {@code fields} map in {@code GraphitronSchemaBuilder.buildSchema}, lifted into the
 *       registry). Asserts no prior entry.
 *   <li>{@link #classifyInput(String, String, SourceLocation, InputFieldResolution)} —
 *       input-field path. A no-op: input fields are embedded in
 *       {@code ArgumentRef.PlainInputArg.fields()} or the consuming carrier
 *       by their owner, not stored in a central map, so the registry doesn't own their
 *       persistence. It used to emit a classifier trace record, which is gone; the method
 *       stays only until its one caller stops calling it.
 * </ul>
 */
public final class FieldRegistry {

    private final Map<FieldCoordinates, GraphitronField> fields = new LinkedHashMap<>();

    /**
     * Register an output field. No schema reaches a double-classification: the per-type pass
     * classifies each type's fields once, and graphql-java refuses a type declaring one field name
     * twice. A second write to a coordinate is therefore a generator bug and throws; a pass that
     * legitimately replaces a classification goes through {@link #reclassify}.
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

    /**
     * Replace an existing classification for {@code coords}, or admit a first-time write. Used by
     * the @mutation classifier's DELETE arm in {@link no.sikt.graphitron.rewrite.FieldBuilder}: a
     * DELETE-carrier's data field may already be classified by the standard per-field classifier
     * (e.g. as a ColumnBackedField on the payload SDL) by the time the @mutation classifier visits the
     * parent; this method swaps in the DELETE-specific carrier
     * ({@link no.sikt.graphitron.rewrite.model.ChildField.SingleRecordIdFieldFromReturning}).
     *
     * <p>{@code expectedExistingClass} optionally pins a structural guard: when non-null and an
     * existing entry is present, the reclassification fails fast if the existing entry is not an
     * instance of the expected class. When {@code null}, any pre-existing entry (or none) is
     * accepted.
     *
     * <p>{@link #classify} stays the duplicate-rejecting entry point for every other call site;
     * this method is the explicit, named exception.
     */
    public void reclassify(FieldCoordinates coords, GraphitronField field,
                           Class<? extends GraphitronField> expectedExistingClass) {
        Objects.requireNonNull(coords, "coords");
        Objects.requireNonNull(field, "field");
        var existing = fields.get(coords);
        if (existing == null) {
            // No pre-existing classification — admit; behave like classify().
            fields.put(coords, field);
            return;
        }
        if (expectedExistingClass != null && !expectedExistingClass.isInstance(existing)) {
            throw new IllegalStateException("reclassify(" + coords + "): expected existing "
                + expectedExistingClass.getSimpleName() + " but got " + existing.getClass().getSimpleName());
        }
        fields.put(coords, field);
    }

    /**
     * Accepts an input-field classification and stores nothing: input fields are persisted by
     * their owner. Kept only until its one caller stops calling it.
     */
    public void classifyInput(String parentTypeName, String fieldName, SourceLocation location,
            InputFieldResolution resolution) {
        Objects.requireNonNull(parentTypeName, "parentTypeName");
        Objects.requireNonNull(fieldName, "fieldName");
        Objects.requireNonNull(resolution, "resolution");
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
