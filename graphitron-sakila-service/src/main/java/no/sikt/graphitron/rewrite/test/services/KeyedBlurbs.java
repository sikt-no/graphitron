package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * A bean every getter of which takes an argument, so a field reads it by the getter its arguments
 * fill: an object, a list, a holder of an object and a record handed back, and a parameter of each
 * class an argument arrives as. {@link GetterArgumentsService#keyedBlurbs} hands it over.
 */
public final class KeyedBlurbs {

    /** One object per name. */
    public FilmBlurb getBlurb(String name) {
        return new FilmBlurb("blurb " + name);
    }

    /** As many as asked for. */
    public List<FilmBlurb> getBlurbs(Integer count) {
        var out = new ArrayList<FilmBlurb>();
        for (int i = 0; i < count; i++) {
            out.add(new FilmBlurb("blurb " + i));
        }
        return out;
    }

    /** An object whose own member is read on. */
    public FilmBlurbHolder getHolder(String name) {
        return new FilmBlurbHolder(new FilmBlurb("held " + name));
    }

    /** A generated enum's constant. */
    public String getRated(MpaaRating rating) {
        return rating == null ? "unrated" : "rated " + rating.getLiteral();
    }

    /** A list argument as a set. */
    public String getTagged(Set<String> tags) {
        return "tagged " + new TreeSet<>(tags);
    }

    /** An input object as a bean. */
    public String getPicked(FilmNumberBean pick) {
        return "picked " + pick.filmId();
    }

    /** An input object as the map it arrives as. */
    public String getFiltered(Map<String, Object> filter) {
        return "filtered " + new TreeMap<>(filter);
    }

    /** A node id as its record. */
    public String getIdentified(FilmRecord film) {
        return "identified " + film.getFilmId();
    }

    /** This bean again, a getter handing back the class it is on. */
    public KeyedBlurbs getSelf(String name) {
        return this;
    }

    /** As many film keys, the first ones, as asked for. */
    public List<Integer> getFilmKeys(Integer count) {
        return java.util.stream.IntStream.rangeClosed(1, count).boxed().toList();
    }

    /** Keys of no stated class. */
    public List<?> getUnknowns(Integer count) {
        return getFilmKeys(count);
    }

    /** Keys in a list that states no elements. */
    @SuppressWarnings("rawtypes")
    public List getRaw(Integer count) {
        return getFilmKeys(count);
    }

    /** Keys in an array. */
    public Integer[] getNumberArray(Integer count) {
        return getFilmKeys(count).toArray(Integer[]::new);
    }

    /** A value of a class two steps below another. */
    public SignedStamp getSigned(String name) {
        return new SignedStamp(name);
    }

    /** A date, of a class of the platform's. */
    public java.time.LocalDate getDay(Integer day) {
        return java.time.LocalDate.ofEpochDay(day);
    }

    /** A record, whose row a table-bound field reads by its key. */
    public FilmRecord getFilm(Integer id) {
        var film = new FilmRecord();
        film.setFilmId(id);
        return film;
    }
}
