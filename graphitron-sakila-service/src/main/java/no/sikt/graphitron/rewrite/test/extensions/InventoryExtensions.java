package no.sikt.graphitron.rewrite.test.extensions;

import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Inventory;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import no.sikt.graphitron.rewrite.test.services.FilmCardData;
import no.sikt.graphitron.rewrite.test.services.FilmRecordBundle;
import org.jooq.Converter;
import org.jooq.Field;
import org.jooq.Record2;
import org.jooq.impl.DSL;

import java.util.List;

/**
 * Execution-tier fixtures: {@code @externalField} methods returning
 * {@code Field<TableRecord<?>>} and {@code Field<CustomJavaRecord>} where the custom record
 * carries a typed {@code TableRecord} accessor.
 *
 * <p>Both methods use jOOQ's {@code Field.convert(Converter)} to lift a per-row scalar
 * (the parent inventory's {@code film_id}) into a typed {@code FilmRecord} (or a custom
 * record wrapping one). Only the PK is set on the {@code FilmRecord}; the framework
 * batch-fetches any non-PK columns on demand via the standard {@code @record}-parent paths
 * ({@code KeyLift.FkColumns} via FK; the {@code @record(JavaRecord)} variant additionally fires
 * the {@code KeyLift.Accessor} lift via the typed {@code film()} accessor on
 * {@code FilmCardData}).
 */
public final class InventoryExtensions {

    private InventoryExtensions() {}

    /**
     * Per-inventory {@code Field<FilmRecord>} carrying only the PK ({@code film_id}). Wired
     * by {@code Inventory.filmRef} on the {@code @table}-typed Inventory parent.
     */
    public static Field<FilmRecord> filmRef(Inventory table) {
        return table.FILM_ID.convert(Converter.from(Integer.class, FilmRecord.class, filmId -> {
            FilmRecord f = new FilmRecord();
            f.setFilmId(filmId);
            return f;
        }));
    }

    /**
     * Per-inventory {@code Field<FilmCardData>} where {@link FilmCardData} is a Java record
     * carrying a single typed {@code FilmRecord film} component. The classifier picks the
     * canonical {@code film()} accessor on {@code FilmCardData} and produces a
     * {@code KeyLift.Accessor} lift for the
     * GraphQL child field {@code film: Film}, lifting the embedded record back into Graphitron
     * scope so the framework can batch-fetch the full Film row by PK at request time.
     */
    public static Field<FilmCardData> filmCardData(Inventory table) {
        return table.FILM_ID.convert(Converter.from(Integer.class, FilmCardData.class, filmId -> {
            FilmRecord f = new FilmRecord();
            f.setFilmId(filmId);
            return new FilmCardData(f);
        }));
    }

    /**
     * Execution-tier fixture: a nullable to-one accessor whose embedded {@link FilmRecord}
     * is {@code null} for even {@code film_id}s (the related row is absent) and present for odd
     * ones. The parent {@link FilmCardData} is always non-null, so the child {@code film: Film}
     * fetcher reaches {@code GeneratorUtils.buildAccessorKeySingle} and must short-circuit the
     * null {@code film()} return to {@code completedFuture(null)} rather than NPEing on
     * {@code element.into(...)}. Wired by {@code Inventory.filmCardDataMaybeMissing}.
     */
    public static Field<FilmCardData> filmCardDataMaybeMissing(Inventory table) {
        return table.FILM_ID.convert(Converter.from(Integer.class, FilmCardData.class, filmId -> {
            if (filmId % 2 == 0) {
                return new FilmCardData(null);
            }
            FilmRecord f = new FilmRecord();
            f.setFilmId(filmId);
            return new FilmCardData(f);
        }));
    }

    /** The inventory's films by title, held by a plain record: a list the expression sorts itself. */
    public static Field<FilmRecordBundle> filmBundle(Inventory table) {
        var film = Tables.FILM.as("bundled");
        return DSL.multiset(DSL.selectFrom(film).where(film.FILM_ID.eq(table.FILM_ID)).orderBy(film.TITLE))
            .convertFrom(films -> new FilmRecordBundle("bundle", films.into(FilmRecord.class)));
    }

    /** The titles of the inventory's films, longest first: a list of plain values the expression sorts itself. */
    public static Field<List<String>> filmTitles(Inventory table) {
        var film = Tables.FILM.as("titled");
        return DSL.multiset(DSL.select(film.TITLE).from(film).where(film.FILM_ID.eq(table.FILM_ID))
            .orderBy(DSL.length(film.TITLE).desc())).convertFrom(titles -> titles.getValues(film.TITLE));
    }

    /** The inventory's id and its film's as one record of no table, which holds its values by name. */
    public static Field<Record2<Integer, Integer>> filmPair(Inventory table) {
        return DSL.field(DSL.row(table.INVENTORY_ID, table.FILM_ID));
    }
}
