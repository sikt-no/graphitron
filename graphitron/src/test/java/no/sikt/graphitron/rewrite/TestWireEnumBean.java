package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating;

/**
 * Site-E fixture: a consumer input bean whose member is a jOOQ enum ({@link MpaaRating},
 * constants {@code G, PG, PG_13, R, NC_17}). Bound to an SDL enum that carries a value name with no
 * matching Java constant, the generated {@code MpaaRating.valueOf((String) ...)} throws
 * {@code IllegalArgumentException} at runtime; the store refuses that as
 * {@code ENUM_CONSTANT_MISSING}.
 */
public record TestWireEnumBean(MpaaRating rating) {}
