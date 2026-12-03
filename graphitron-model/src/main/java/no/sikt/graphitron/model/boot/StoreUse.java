package no.sikt.graphitron.model.boot;

/**
 * What a caller will do with the store it opens, which is what decides how many prepared
 * statements each of the store's sessions keeps, and whether a file-backed store's file outlives
 * it.
 *
 * <p>The statements a capture runs are a set the code fixes rather than the schema captured, run in
 * the same order every round. In the test population a store's captures ran 1,750 to 2,300
 * distinct ones together on 2026-12-03, three quarters of them reading or writing a stage table,
 * since a staged relation is written through its stage's emptying, filling, merging and pruning. A
 * statement cache holds a statement only while it is among the last few used, so a cache smaller
 * than a set that repeats evicts each statement just before it comes round again and saves
 * nothing, and every execution plans afresh. {@code StatementCacheFitGateTest} fails the build
 * when a catalog's captures in the population run more than three quarters of its cache.
 *
 * <p>Two sets repeat. Within one capture, {@link no.sikt.graphitron.model.derive.OccurrenceDepths}
 * runs the same statements once per depth of the occurrence tree, about a hundred and fifty since
 * staging, the depth a bound parameter, so from the second depth on each statement's text is one
 * the capture has already prepared, and a cache with room for one depth's statements plans each of
 * them once rather than once a depth. Across captures on one connection the whole set repeats, and
 * a cache with room for all of it plans none of it again.
 *
 * <p>The cache costs memory, tens of kilobytes a statement and about 60 KB for a rule's text, paid
 * by every session that fills it, and a build running modules in parallel holds one session per
 * module. The size is the database's, so every session of a store takes it, readers included.
 * Room for one depth is a few megabytes a session; room for the whole set cost the population's
 * warm about 200 MB of live heap over its fifteen stores, at 4,096 against 1,024. So a caller that
 * captures once keeps the first and a caller that captures repeatedly on one connection the
 * second, and which it is is the caller's to say.
 *
 * <p>The size is a database-level setting that H2 reads when the first connection opens the
 * database and never again, so it belongs to whoever opens a database first: a store reopened by
 * another handle in the same JVM keeps the size its first opener gave it.
 *
 * <p>The system property {@value #CACHE_SIZE_PROPERTY} replaces the number for every use in one
 * JVM, for an operator or a measurement; callers still state the use.
 *
 * <p>A file is kept for the next open by every use but the test population's, whose files are the
 * run's alone and deleted with it. The last handle to close on a file decides by its own use:
 * {@link GraphitronModelStore#close} compacts a file that use keeps and only shuts down one it does
 * not, since compacting rewrites every live page of a file nobody will read again.
 */
public enum StoreUse {

    /**
     * One capture per connection, then close: a build's module, a one-shot run. Room for the
     * statements one depth of {@link no.sikt.graphitron.model.derive.OccurrenceDepths} runs, so
     * each depth after the first reuses what the depth before it prepared, and no more: a capture's
     * other statements run once each, and keeping them would only cost memory.
     */
    ONE_CAPTURE(256, true),

    /**
     * A connection that captures again and again, or reads again and again, and lives long enough
     * for the second round to matter: the dev loop, a language server or tool server, a test
     * harness capturing many graphs into one store. A capture's statements outgrow this size since
     * staging, so each recapture plans them again. It is not raised with the population's, since
     * every session of the store takes it, the dev loop's readers among them, whose statements
     * rarely repeat and would fill a larger cache over a long session; the set has to shrink, or
     * those readers stop keeping what they run, before this grows.
     */
    LONG_LIVED(1024, true),

    /**
     * Many captures into one store held open for a whole test run, beside other such stores: the
     * test population. Room for every statement the store's captures run, with headroom over the
     * 1,750 to 2,300 of 2026-12-03, since a capture repeats the statements every capture before it
     * in the store prepared and preparing them is most of what a capture costs; a cache too small
     * for the set evicts each one just before it comes round again. A cached statement keeps its compiled plan and the tokens it was
     * parsed from, so this is paid per store, and the population keeps its stores few for that
     * reason. The system property {@value #POPULATION_CACHE_SIZE_PROPERTY} replaces the number, for a
     * measurement. Its file is deleted with the run, so closing the store does not compact it.
     */
    POPULATION(4096, false);

    /** The system property that replaces the cache size of every use for one JVM. */
    public static final String CACHE_SIZE_PROPERTY = "graphitron.queryCacheSize";

    /** The system property that sizes {@link #POPULATION} alone for one JVM. */
    public static final String POPULATION_CACHE_SIZE_PROPERTY = "graphitron.populationCacheSize";

    private final int cacheSize;
    private final boolean keepsFile;

    StoreUse(int cacheSize, boolean keepsFile) {
        this.cacheSize = cacheSize;
        this.keepsFile = keepsFile;
    }

    /** Whether a file-backed store opened for this use leaves its file for the next open. */
    boolean keepsFile() {
        return keepsFile;
    }

    /** Prepared statements each session of a store opened for this use keeps. */
    int cacheSize() {
        int own = this == POPULATION ? Integer.getInteger(POPULATION_CACHE_SIZE_PROPERTY, cacheSize) : cacheSize;
        return Integer.getInteger(CACHE_SIZE_PROPERTY, own);
    }
}
