package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.AddressRecord;

/**
 * Compilation-tier fixture: the photo-negative of {@link AddressOccupantCarrier}. Where that
 * carrier is deliberately <em>top-level</em> (so its binary name has no {@code $} segment), this
 * carrier is a <em>nested</em> record ({@code Carrier} enclosed in this holder), so its binary name
 * is {@code NestedOccupantCarrierHolder$Carrier}.
 *
 * <p>Returned by {@link NestedOccupantCarrierService#byId}, so the SDL {@code NestedOccupantCarrier}
 * type binds as a {@code PojoResultType} whose {@code fqClassName} carries the {@code $}-qualified
 * binary name. The single-cardinality polymorphic {@code firstOccupant} child reads its hub off
 * the {@code address()} accessor, so the emitted cast to the parent backing class must spell
 * {@code NestedOccupantCarrierHolder.Carrier}; the binary name
 * {@code NestedOccupantCarrierHolder$Carrier} fails {@code javac}.
 */
public final class NestedOccupantCarrierHolder {

    private NestedOccupantCarrierHolder() {}

    /** Nested record carrier holding the hub {@link AddressRecord}; binary name has a {@code $}. */
    public record Carrier(AddressRecord address) {}
}
