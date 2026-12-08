package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import org.jooq.DSLContext;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Execution-tier fixture: an {@code @service}-backed mutation that returns the
 * payload's data field shape verbatim ({@code List<FilmRecord>} for MANY,
 * {@code FilmRecord} for ONE). The carrier's data field classifies as a record-sourced
 * {@code ChildField.BatchedTableField} with
 * {@code SourceKey.Wrap.TableRecord(FilmRecord)}; the FetcherEmitter's
 * {@code Wrap.TableRecord} arm reads the typed records, extracts PKs via
 * {@code record.get(Tables.FILM.FILM_ID)}, and runs the response SELECT outside the
 * service call.
 *
 * <p>The service hand-runs a SELECT against the database so the execution test exercises
 * the real round-trip: service returns records → data-field fetcher casts to
 * {@code List<FilmRecord>} → response SELECT runs against the requested columns →
 * graphql-java traverses the result.
 */
public final class FilmCarrierService {

    private FilmCarrierService() {}

    /**
     * MANY arm: returns films with the given IDs, in input order. Reads the rows in one
     * SELECT and walks the input order to project the result, so the producer's output
     * order matches the input array. The data-field fetcher then re-projects them through
     * the response SELECT (one-shot full-Film read against the received PKs), preserving
     * the producer's input-aligned order via the PK-keyed-map indirection.
     */
    public static List<FilmRecord> filmsByIds(List<Integer> ids, DSLContext dsl) {
        if (ids == null || ids.isEmpty()) return List.of();
        var fetched = dsl.selectFrom(Tables.FILM)
            .where(Tables.FILM.FILM_ID.in(ids))
            .fetch();
        java.util.Map<Integer, FilmRecord> byPk = new java.util.HashMap<>(fetched.size());
        for (FilmRecord r : fetched) byPk.put(r.get(Tables.FILM.FILM_ID), r);
        java.util.List<FilmRecord> ordered = new java.util.ArrayList<>(ids.size());
        for (Integer id : ids) {
            FilmRecord r = byPk.get(id);
            if (r != null) ordered.add(r);
        }
        return ordered;
    }

    /**
     * The films with the given IDs, in input order, each a record holding its primary key and nothing
     * else, which is all a handed table record is sure to hold. Nothing is read from the database: a
     * child reached off these records has only the key to go by.
     */
    public static List<FilmRecord> filmKeysByIds(List<Integer> ids) {
        if (ids == null) return List.of();
        java.util.List<FilmRecord> keys = new java.util.ArrayList<>(ids.size());
        for (Integer id : ids) {
            var key = new FilmRecord();
            key.setFilmId(id);
            keys.add(key);
        }
        return keys;
    }

    /**
     * The ids as a set: a list argument arrives as a {@code java.util.List} and is copied into one,
     * in the list's order; an argument read through a list cannot fill it, since each list it reads
     * through arrives as a {@code java.util.List}.
     */
    public static List<FilmRecord> filmsByIdSet(Set<Integer> ids, DSLContext dsl) {
        return filmsByIds(ids == null ? null : List.copyOf(ids), dsl);
    }

    /**
     * The films with the given IDs, in input order, as an {@code Iterable} that is no collection, so
     * whoever reads them can only iterate.
     */
    public static Iterable<FilmRecord> filmsByIdsAsIterable(List<Integer> ids, DSLContext dsl) {
        List<FilmRecord> films = filmsByIds(ids, dsl);
        return films::iterator;
    }

    /** The films rated any of {@code ratings}, by the rating's name; a collection, for the same reason. */
    public static List<FilmRecord> filmsByRatingNames(Collection<String> ratings, DSLContext dsl) {
        if (ratings == null || ratings.isEmpty()) return List.of();
        return dsl.selectFrom(Tables.FILM)
            .where(Tables.FILM.TEXT_RATING.in(ratings))
            .orderBy(Tables.FILM.FILM_ID)
            .fetch();
    }

    /** ONE arm: returns a single film by its ID, or {@code null} when the ID is unknown. */
    public static FilmRecord filmById(Integer id, DSLContext dsl) {
        if (id == null) return null;
        return dsl.selectFrom(Tables.FILM)
            .where(Tables.FILM.FILM_ID.eq(id))
            .fetchOne();
    }
}
