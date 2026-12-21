package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmActorRecord;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmEndorsementRecord;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.LanguageRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.FILM;
import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.LANGUAGE;

/**
 * Multi-tenant fixture: {@code @service} methods whose arguments name the tenant, child services
 * that bind a connection under a tenant-bound parent, and one root over global data. Each reports
 * {@code current_database()} on the connection it was handed, so the execution tier can see which
 * database served it. The tenant databases carry the tenant-scoped tables plus slim copies of the
 * global {@code language} and {@code store} tables, so the film reads select the two columns they
 * hold.
 */
public final class FilmRatingService {

    private FilmRatingService() {}

    /** Rates films named by decoded node ids; the rows come back from the connection it ran on. */
    public static RateFilmsPayload rateFilms(DSLContext dsl, List<FilmRating> ratings) {
        return payload(dsl, ratings.stream().map(r -> r.film().getFilmId()).toList());
    }

    /**
     * {@link #rateFilms}, writing each rating as a note on its film in the tenant's database first,
     * and registering an action labelled {@code noted} after each, watched under the rating.
     */
    public static RateFilmsPayload rateFilmsAfterCommit(DSLContext dsl, List<FilmRating> ratings) {
        for (var rating : ratings) {
            dsl.execute("insert into film_actor_note (actor_id, film_id, lang_code, note_txt) values (0, ?, 'ac', ?)",
                rating.film().getFilmId(), rating.rating());
            AfterCommitService.afterCommit(dsl, rating.rating(), "noted");
        }
        return rateFilms(dsl, ratings);
    }

    /**
     * Binds no connection: hands back the decoded records themselves, keyed but otherwise empty.
     * The tenant still rides down to them, so their tenant-scoped children route.
     */
    public static RateFilmsPayload rateFilmsOffline(List<FilmRating> ratings) {
        return new RateFilmsPayload(null, ratings.stream().map(FilmRating::film).toList());
    }

    /** {@link #rateFilms} on the error channel. */
    public static RateFilmsCheckedPayload rateFilmsChecked(DSLContext dsl, List<FilmRating> ratings) {
        var payload = rateFilms(dsl, ratings);
        return new RateFilmsCheckedPayload(payload.ranOn(), payload.films(), List.of());
    }

    /**
     * The carrier shape: hands back the rated films' records, which the payload's data field
     * re-reads. An empty batch names no tenant, so graphitron answers it without calling here;
     * the throw proves the call was skipped.
     */
    public static List<FilmRecord> rateFilmsAsRecords(DSLContext dsl, List<FilmRating> ratings) {
        return ratedFilms(dsl, ratings);
    }

    /** {@link #rateFilmsAsRecords} behind a {@code @table} list return, re-selected by key. */
    public static List<FilmRecord> rateFilmsAsFilms(DSLContext dsl, List<FilmRating> ratings) {
        return ratedFilms(dsl, ratings);
    }

    private static List<FilmRecord> ratedFilms(DSLContext dsl, List<FilmRating> ratings) {
        if (ratings.isEmpty()) {
            throw new IllegalStateException("called with an empty batch, which names no tenant");
        }
        return payload(dsl, ratings.stream().map(r -> r.film().getFilmId()).toList()).films();
    }

    /** The same over a jOOQ record parameter whose composite key carries the tenant at position 1. */
    public static RateFilmsPayload rateFilmActors(DSLContext dsl, List<FilmActorRecord> actors) {
        return payload(dsl, actors.stream().map(FilmActorRecord::getFilmId).toList());
    }

    /**
     * Rates films named by a plain {@code filmId} the schema marks {@code @tenant}: the call is
     * routed on that value, so the rows come back from the tenant it names.
     */
    public static RateFilmsPayload rateFilmsByFilmId(DSLContext dsl, List<FilmIdRating> ratings) {
        return payload(dsl, ratings.stream().map(FilmIdRating::getFilmId).toList());
    }

    /** The same with a decoded film beside the marked value; both name the tenant. */
    public static RateFilmsPayload rateFilmsByFilmIdAndFilm(DSLContext dsl,
                                                            List<FilmIdAndFilmRating> ratings) {
        return payload(dsl, ratings.stream().map(FilmIdAndFilmRating::filmId).toList());
    }

    /** {@link #rateFilms} whose payload also hands back a global row, keyed on language 1. */
    public static RatedFilmsLanguagePayload rateFilmsWithLanguage(DSLContext dsl, List<FilmRating> ratings) {
        var payload = rateFilms(dsl, ratings);
        return new RatedFilmsLanguagePayload(payload.ranOn(), payload.films(), languageKey(1));
    }


    /**
     * A root over global data returning the language rows its connection holds; graphitron re-reads
     * them on the same connection.
     */
    public static List<LanguageRecord> languagesOnConnection(DSLContext dsl) {
        return dsl.selectFrom(LANGUAGE).orderBy(LANGUAGE.LANGUAGE_ID).fetch();
    }

    /** A child service on a global parent, taking the {@code DSLContext} as a parameter. */
    public static Map<LanguageRecord, String> languageServedBy(Set<LanguageRecord> languages, DSLContext dsl) {
        String database = database(dsl);
        return languages.stream().collect(Collectors.toMap(Function.identity(), language -> database));
    }

        /** A child service taking the {@code DSLContext} as a parameter. */
    public static Map<FilmRecord, String> servedBy(Set<FilmRecord> films, DSLContext dsl) {
        return byFilm(films, database(dsl));
    }

    /**
     * A child service on a global parent answering the film its endorsement names, by a key landing on
     * the tenant column: its parents would be grouped by the tenant each names.
     */
    public static Map<FilmEndorsementRecord, FilmRecord> endorsedFilm(Set<FilmEndorsementRecord> endorsements,
                                                                     DSLContext dsl) {
        var films = dsl.selectFrom(FILM)
            .where(FILM.FILM_ID.in(endorsements.stream().map(FilmEndorsementRecord::getEndorsedFilm).toList()))
            .fetchMap(FILM.FILM_ID);
        return endorsements.stream().filter(e -> films.containsKey(e.getEndorsedFilm()))
            .collect(Collectors.toMap(Function.identity(), e -> films.get(e.getEndorsedFilm())));
    }

    /** A child service on a global parent answering a tenant's rows by a key naming no tenant. */
    public static Map<LanguageRecord, List<FilmRecord>> languageFilms(Set<LanguageRecord> languages, DSLContext dsl) {
        Map<Integer, List<FilmRecord>> films = dsl.selectFrom(FILM)
            .where(FILM.LANGUAGE_ID.in(languages.stream().map(LanguageRecord::getLanguageId).toList()))
            .fetch().stream().collect(Collectors.groupingBy(FilmRecord::getLanguageId));
        return languages.stream().collect(Collectors.toMap(Function.identity(),
            language -> films.getOrDefault(language.getLanguageId(), List.of())));
    }

    static Map<FilmRecord, String> byFilm(Set<FilmRecord> films, String database) {
        return films.stream().collect(Collectors.toMap(Function.identity(), film -> database));
    }

    static String database(DSLContext dsl) {
        return dsl.fetchValue(DSL.field("current_database()", String.class));
    }

    private static LanguageRecord languageKey(int languageId) {
        var language = new LanguageRecord();
        language.setLanguageId(languageId);
        return language;
    }

    private static RateFilmsPayload payload(DSLContext dsl, List<Integer> filmIds) {
        var films = dsl.select(FILM.FILM_ID, FILM.TITLE)
            .from(FILM)
            .where(FILM.FILM_ID.in(filmIds))
            .orderBy(FILM.FILM_ID)
            .fetchInto(FilmRecord.class);
        return new RateFilmsPayload(database(dsl), films);
    }
}
