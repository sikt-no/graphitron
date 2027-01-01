package no.sikt.graphitron.rewrite.test.services;

import java.util.List;

/**
 * Compilation-tier fixture: the nested-carrier photo-negative of {@link FilmReviewPayload}.
 * Where {@code FilmReviewPayload} is a top-level record (binary name has no {@code $}), this payload
 * is a <em>nested</em> record ({@code Payload} enclosed here), so its binary name is
 * {@code NestedFilmReviewPayloadHolder$Payload}.
 *
 * <p>Returned by {@link NestedFilmReviewService#submit}, so the SDL {@code NestedFilmReviewPayload}
 * type binds as a class-backed {@code ResultReturnType} whose {@code fqClassName} carries the
 * {@code $}-qualified binary name, with an {@code errors} field. It is the compiling witness that
 * the emitted fetcher spells the nested name as the JLS-legal
 * {@code NestedFilmReviewPayloadHolder.Payload}, not the binary
 * {@code NestedFilmReviewPayloadHolder$Payload}, both in its return type and in its
 * {@code Outcome} channel. A regression to {@code ClassName.bestGuess} over the binary name fails the
 * {@code graphitron-sakila-example} compile gate on this fixture's generated output.
 *
 * <p>The payload carries no other field on purpose; see the {@link Payload} javadoc for why a
 * scalar data field would defeat this witness.
 */
public final class NestedFilmReviewPayloadHolder {

    private NestedFilmReviewPayloadHolder() {}

    /**
     * Nested record payload carrying <em>only</em> its {@code errors} component.
     *
     * <p>Deliberately no other data field, so this fixture is a witness for the two sites named on
     * the enclosing class alone.
     */
    public record Payload(List<?> errors) {}
}
