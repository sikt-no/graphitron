package no.sikt.graphitron.emit.stub;

import graphql.schema.DataFetchingEnvironment;
import org.jooq.DSLContext;

/**
 * The request's connection a fetcher reaches, standing in for the generated runtime's: whatever context
 * a test set for the thread, so a child read after a write reads the write's own transaction.
 */
public final class CurrentDsl {

    private CurrentDsl() {}

    private static final ThreadLocal<DSLContext> CURRENT = new ThreadLocal<>();

    /** Sets the context fetchers on this thread reach, or clears it with null. */
    public static void set(DSLContext dsl) {
        if (dsl == null) CURRENT.remove();
        else CURRENT.set(dsl);
    }

    public static DSLContext dsl(DataFetchingEnvironment env) {
        return CURRENT.get();
    }
}
