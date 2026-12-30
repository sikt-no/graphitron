package no.sikt.graphitron.rewrite.test.services;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A record with a member of each shape a field may be read off, for the facts judging whether the member
 * fits the field: one value and several, boxed and primitive, gathered in a list, a set and an array.
 */
public record MemberShapes(String text, Integer number, int size, long length, Object anything,
                           List<String> texts, Set<String> textSet, String[] textArray, Map<String, String> textMap,
                           FilmBlurb blurb, List<FilmBlurb> blurbs, Optional<FilmBlurb> maybeBlurb,
                           MemberShapes nested) {}
