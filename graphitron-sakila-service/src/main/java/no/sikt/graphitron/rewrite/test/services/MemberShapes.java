package no.sikt.graphitron.rewrite.test.services;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A record with a member of each shape a field may be read off, for the facts judging whether the member
 * fits the field: one value and several, boxed and primitive, gathered in a list, a set and an array,
 * lists of elements of no stated class, and values of a class two steps below another.
 */
@SuppressWarnings("rawtypes")
public record MemberShapes(String text, Integer number, int size, long length, Object anything,
                           List<String> texts, Set<String> textSet, String[] textArray, Map<String, String> textMap,
                           FilmBlurb blurb, List<FilmBlurb> blurbs, Optional<FilmBlurb> maybeBlurb,
                           MemberShapes nested, List<?> unknowns, List raw, Integer[] numberArray,
                           int[] sizeArray, SignedStamp signed, List<SignedStamp> signedStamps, LocalDate day) {}
