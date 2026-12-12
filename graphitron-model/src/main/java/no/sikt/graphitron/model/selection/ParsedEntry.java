package no.sikt.graphitron.model.selection;

import java.util.List;

/**
 * One {@code key: dotted.path} entry parsed from a comma-separated list.
 *
 * <p>The lexer accepts dots inside name tokens, so {@code input.kvotesporsmalId} arrives as a
 * single name; {@link GraphQLSelectionParser#parseEntries(String)} splits on {@code .} to
 * produce the segment list. {@code segments.get(0)} is the head; subsequent entries are tail
 * segments.
 */
public record ParsedEntry(String key, List<String> segments) {}
