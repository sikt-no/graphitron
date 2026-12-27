package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.nodeidfixture.tables.records.TooWideRecord;

import java.util.List;

/**
 * A {@code @service} handing back records of {@code nodeidfixture.too_wide}, whose 23-column primary key
 * is wider than jOOQ's typed records, so its records are lifted by untyped key rows. {@link #ordered}
 * hands back the keys of two of the table's rows, out of key order, for an execution test to read back;
 * {@link #all} and {@link #one} hand back nothing, for the pipeline tier.
 */
public final class TooWideService {

    private TooWideService() {}

    public static List<TooWideRecord> all() {
        return List.of();
    }

    public static TooWideRecord one() {
        return null;
    }

    /** The keys of the rows {@code c} and {@code a}, in that order, every other value unset. */
    public static List<TooWideRecord> ordered() {
        return List.of(keyed("c"), keyed("a"));
    }

    private static TooWideRecord keyed(String row) {
        var values = new Object[23];
        for (int i = 0; i < values.length; i++) {
            values[i] = row + (i + 1);
        }
        var record = new TooWideRecord();
        record.fromArray(values);
        return record;
    }
}
