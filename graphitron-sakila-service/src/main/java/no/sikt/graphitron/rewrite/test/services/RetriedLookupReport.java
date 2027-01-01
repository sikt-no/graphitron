package no.sikt.graphitron.rewrite.test.services;

/** A report holding a lookup that holds the lookup it retried. */
public record RetriedLookupReport(RetriedLookup lookup) {

    /** The report of {@link RetriedLookup#of}. */
    public static RetriedLookupReport of(Integer id) {
        return new RetriedLookupReport(RetriedLookup.of(id));
    }
}
