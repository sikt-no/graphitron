package no.sikt.graphitron.rewrite.model;

import java.util.List;
import no.sikt.graphitron.model.jooq.TableRef;

/**
 * Classify-time entity-resolution metadata for a federation entity type.
 *
 * <p>Every type carrying an {@code @key} directive is recorded with one of these: an authored key,
 * or the {@code @key(fields: "id")} a federation-linked graph gives each resolvable node that does
 * not declare one. Held in the {@code entitiesByType} sidecar on
 * {@link no.sikt.graphitron.rewrite.GraphitronSchema} alongside the existing field maps.
 *
 * <p>{@code alternatives} carries one entry per {@code @key}, resolvable or not (a node's
 * synthesised key among them, which a consumer's explicit {@code @key(fields: "id", resolvable:
 * false)} replaces; see {@link no.sikt.graphitron.model.schema.federation.KeyNodeSynthesiser}). The runtime dispatcher
 * skips a non-resolvable alternative and selects the most-specific resolvable one whose required
 * fields are a subset of the representation's keys; ties broken by alternative size, then
 * declaration order. An entity with no resolvable alternative ({@link #resolvable()} is
 * {@code false}) is therefore not dispatched by {@code _entities}. {@code Query.node} does not read
 * these: it is resolved apart.
 *
 * <p>The resolved NodeId wire prefix (the {@code @node(typeId:)} value, defaulted to the type
 * name at classify time) is not held here: it lives on the type's {@link KeyAlternative.NodeId}
 * alternative as {@code expectedTypeId}, the single slot the dispatcher passes into
 * {@code NodeIdEncoder.decodeColumns}. A node keyed by its {@code id} has exactly one such
 * alternative; any other entity has none.
 */
public record EntityResolution(
    String typeName,
    TableRef table,
    List<KeyAlternative> alternatives
) {
    /**
     * Whether this subgraph resolves the entity: true when any alternative is resolvable.
     */
    public boolean resolvable() {
        return alternatives.stream().anyMatch(KeyAlternative::resolvable);
    }
}
