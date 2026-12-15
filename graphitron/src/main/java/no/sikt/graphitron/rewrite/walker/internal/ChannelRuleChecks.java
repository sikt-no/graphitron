package no.sikt.graphitron.rewrite.walker.internal;

import no.sikt.graphitron.rewrite.model.GraphitronType.ErrorType;

import java.util.LinkedHashMap;
import java.util.Optional;

/**
 * The channel-level handler rule the DML payload scan in {@code BuildContext} still applies to a
 * resolved {@code @error}-type list. A second {@code VALIDATION} handler on one channel is the
 * store's to refuse ({@code ERRORS_FIELD_VALIDATION_TWICE}) before the walk reads the payload.
 *
 * <p>Returns the detail (the actionable second half of the diagnostic, no type/field prefix) when
 * the rule fires, or {@code null} when the channel is well-formed; the caller supplies the
 * errors-field name.
 */
public final class ChannelRuleChecks {

    private ChannelRuleChecks() {}

    /**
     * Rejects a channel whose flattened handler list contains two intra-variant handlers
     * with identical match-criteria. The runtime's source-order {@code findFirst} on
     * {@code MAPPINGS} would make the second mapping unreachable. Cross-variant overlap is
     * intentionally allowed (a {@code GENERIC} {@code ExceptionHandler(SQLException)} and a
     * {@code DATABASE} {@code DatabaseHandler} reach different exceptions with {@code matches}).
     * A {@code DatabaseHandler} keys on {@code (discriminator, matches)}. {@link
     * ErrorType.ValidationHandler} is excluded; the store caps it at one per channel and it has no
     * discriminator. Returns the first duplicate's detail string, or {@code null} when no
     * duplicates exist.
     */
    public static String checkDuplicateMatchCriteria(java.util.List<ErrorType> mappedErrorTypes) {
        record CriteriaKey(String variant, String discriminator, Optional<String> matches) {}
        var seen = new LinkedHashMap<CriteriaKey, String>();
        for (var et : mappedErrorTypes) {
            for (var h : et.handlers()) {
                CriteriaKey key;
                String fingerprint;
                if (h instanceof ErrorType.ExceptionHandler eh) {
                    key = new CriteriaKey("ExceptionHandler", eh.exceptionClassName(), eh.matches());
                    fingerprint = "ExceptionHandler(className=\"" + eh.exceptionClassName() + "\""
                        + matchesSuffix(eh.matches()) + ")";
                } else if (h instanceof ErrorType.DatabaseHandler dh) {
                    String discriminator = switch (dh.discriminator()) {
                        case ErrorType.DatabaseHandler.Discriminator.SqlState s -> "sqlState=\"" + s.sqlState() + "\"";
                        case ErrorType.DatabaseHandler.Discriminator.VendorCode v -> "code=\"" + v.vendorCode() + "\"";
                        case ErrorType.DatabaseHandler.Discriminator.Any ignored -> "";
                    };
                    key = new CriteriaKey("DatabaseHandler", discriminator, dh.matches());
                    String matchesPart = matchesSuffix(dh.matches());
                    fingerprint = "DatabaseHandler(" + (discriminator.isEmpty() && !matchesPart.isEmpty()
                        ? matchesPart.substring(2) : discriminator + matchesPart) + ")";
                } else {
                    continue;
                }
                String trace = et.name() + " " + fingerprint;
                String prior = seen.putIfAbsent(key, trace);
                if (prior != null) {
                    return "@error channel has two handlers with identical match-criteria: "
                        + prior + " and " + trace
                        + "; the runtime's source-order findFirst on MAPPINGS would make the "
                        + "second mapping unreachable — collapse the duplicate or differentiate "
                        + "the criteria";
                }
            }
        }
        return null;
    }

    private static String matchesSuffix(Optional<String> matches) {
        return matches.isPresent() ? ", matches=\"" + matches.get() + "\"" : "";
    }
}
