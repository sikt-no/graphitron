package no.sikt.graphitron.rewrite.test.backing;

/**
 * A record with a class-typed component, so a type read off {@code detail} is reached by a hop onto
 * {@link TitleBean} rather than grounded by a producer of its own; a type both reached that way and
 * grounded elsewhere is where the grounding has to win.
 */
public record TitleCard(Integer filmId, TitleBean detail) {}
