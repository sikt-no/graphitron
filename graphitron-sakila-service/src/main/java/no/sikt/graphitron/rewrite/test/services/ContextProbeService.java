package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/**
 * Services that record the {@code DSLContext} Graphitron handed them, under a key only the asking
 * test uses, so the test can read what code below a service method that holds only the context
 * reads: the request's session handle through the generated {@code Graphitron.sessionHandle(ctx)}
 * and application data off the context's configuration. This module cannot name the generated
 * facade, so the read is the test's, on the contexts recorded here.
 */
public final class ContextProbeService {

    private static final Map<String, List<DSLContext>> SEEN = new ConcurrentHashMap<>();

    private ContextProbeService() {}

    /**
     * The contexts recorded under {@code key}, in the order the service saw them, and forgets
     * them.
     */
    public static List<DSLContext> takeContexts(String key) {
        List<DSLContext> seen = SEEN.remove(key);
        return seen == null ? List.of() : List.copyOf(seen);
    }

    private static void record(String key, DSLContext dsl) {
        SEEN.computeIfAbsent(key, k -> new CopyOnWriteArrayList<>()).add(dsl);
    }

    /**
     * Records the context this service was handed under {@code marker}, then the context inside
     * a transaction it opens.
     */
    public static String recordInAndInsideATransaction(DSLContext dsl, String marker) {
        record(marker, dsl);
        dsl.transaction(tx -> record(marker, tx.dsl()));
        return marker;
    }

    /**
     * A batched child service on the tenant-scoped {@code Film}: under fan-out each tenant's batch
     * runs on its own connection. The batch's context is recorded under a token minted for the
     * batch, which every film in it answers, so the test finds each film's context by its token.
     */
    public static Map<FilmRecord, String> recordFilmContexts(Set<FilmRecord> films, DSLContext dsl) {
        String token = "context-" + UUID.randomUUID();
        record(token, dsl);
        return films.stream().collect(Collectors.toMap(film -> film, film -> token));
    }

    /**
     * A write outside any transaction, for a {@code transactionControl: SERVICE} field: the write
     * commits on its own and the runtime warns once for this calling method.
     */
    public static String writeOutsideATransactionWithABase(DSLContext dsl, String marker) {
        dsl.insertInto(DSL.table("mutation_scope_marker"), DSL.field("marker", String.class))
            .values(marker)
            .execute();
        return marker;
    }
}
