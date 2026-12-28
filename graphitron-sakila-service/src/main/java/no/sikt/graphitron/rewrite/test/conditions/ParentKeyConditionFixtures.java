package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Actor;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.ActorCategoryFilmCount;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.FilmActor;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Language;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.SplitParentTag;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.ActorRecord;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import org.jooq.Condition;
import org.jooq.Record1;
import org.jooq.Record2;
import org.jooq.Row1;
import org.jooq.Row2;
import org.jooq.impl.DSL;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.FILM_ACTOR;

/**
 * Fixtures for a {@code @condition} taking the batch's parent keys through {@code $parentKeys}:
 * {@code actor_category_film_count}, a grouping view each actor's films are counted per category in,
 * is reached from its parent through a {@code condition:} hop, which no foreign key backs, and each
 * method below restricts the view by the batch's keys, so the planner counts the batch's actors only.
 *
 * <p>One method per shape the keys may be declared in: a {@code Set} of {@code Record1}, a
 * {@code List} of {@code Row1}, a {@code List} of the parent table's records, a {@code Set} of
 * {@code Record2} for a parent with a composite key, and a two-hop field's, whose parent keys are
 * films the method turns into actors.
 */
public final class ParentKeyConditionFixtures {

    private ParentKeyConditionFixtures() {}

    /** Every call's keys, in the order the calls came, for a test reading what a method was handed. */
    public static final List<Collection<?>> RECEIVED = java.util.Collections.synchronizedList(new ArrayList<>());

    /** The {@code condition:} hop from an actor to its counts, a join no foreign key states. */
    public static Condition countsOfActor(Actor actor, ActorCategoryFilmCount counts) {
        return counts.ACTOR_ID.eq(actor.ACTOR_ID);
    }

    /** The {@code condition:} hop from any parent with an {@code actor_id} to that actor's counts. */
    public static Condition countsOfAnyParent(org.jooq.Table<?> parent, ActorCategoryFilmCount counts) {
        return counts.ACTOR_ID.eq(parent.field("actor_id", Integer.class));
    }

    /** The {@code condition:} hop from a film's cast entry to that actor's counts. */
    public static Condition countsOfFilmActor(FilmActor filmActor, ActorCategoryFilmCount counts) {
        return counts.ACTOR_ID.eq(filmActor.ACTOR_ID);
    }

    /** The batch's actors as records of their key: the view restricted to them. */
    public static Condition countsOfBatch(ActorCategoryFilmCount counts, Set<Record1<Integer>> actors) {
        RECEIVED.add(actors);
        return counts.ACTOR_ID.in(actors.stream().map(Record1::value1).toList());
    }

    /** The batch's actors as rows of their key, compared whole. */
    public static Condition countsOfBatchRows(ActorCategoryFilmCount counts, List<Row1<Integer>> actors) {
        RECEIVED.add(actors);
        return DSL.row(counts.ACTOR_ID).in(actors);
    }

    /** The batch's actors as their table's records, holding the key alone. */
    public static Condition countsOfBatchRecords(ActorCategoryFilmCount counts, List<ActorRecord> actors) {
        RECEIVED.add(actors);
        return counts.ACTOR_ID.in(actors.stream().map(ActorRecord::getActorId).toList());
    }

    /**
     * The batch's cast entries, keyed on {@code (actor_id, film_id)}: the view restricted by the actor
     * half, a superset of the rows the keys select, which the statement's join narrows to each parent.
     */
    public static Condition countsOfCastEntries(ActorCategoryFilmCount counts,
                                                Set<Record2<Integer, Integer>> castEntries) {
        RECEIVED.add(castEntries);
        return counts.ACTOR_ID.in(castEntries.stream().map(Record2::value1).toList());
    }

    /** The batch's cast entries as rows of their composite key, compared whole. */
    public static Condition countsOfCastEntryRows(ActorCategoryFilmCount counts,
                                                  List<Row2<Integer, Integer>> castEntries) {
        RECEIVED.add(castEntries);
        return DSL.row(counts.ACTOR_ID).in(castEntries.stream()
            .map(entry -> DSL.row(entry.field1())).toList());
    }

    /**
     * A two-hop field's batch is the films: the view restricted to the actors those films cast, a
     * value the method computes from the keys.
     */
    public static Condition countsOfFilms(ActorCategoryFilmCount counts, Set<Record1<Integer>> films) {
        RECEIVED.add(films);
        return counts.ACTOR_ID.in(DSL.select(FILM_ACTOR.ACTOR_ID).from(FILM_ACTOR)
            .where(FILM_ACTOR.FILM_ID.in(films.stream().map(Record1::value1).toList())));
    }

    /**
     * Films filtered by nothing the keys say, for the store's documents: where a field over film may
     * take {@code $parentKeys} and where it is refused.
     */
    public static Condition filmsOfBatch(Film film, Set<Record1<Integer>> parents) {
        RECEIVED.add(parents);
        return DSL.noCondition();
    }

    /**
     * Languages filtered by nothing the keys say: a field following its parent's own foreign key to
     * a language is keyed on the language, which {@code $parentKeys} does not name.
     */
    public static Condition languagesOfBatch(Language language, Set<Record1<Integer>> parents) {
        RECEIVED.add(parents);
        return DSL.noCondition();
    }

    /**
     * Tags filtered by nothing the keys say: a field leaving its parent by a unique key, not its
     * primary key, is batched on that key, which {@code $parentKeys} does not name.
     */
    public static Condition tagsOfBatch(SplitParentTag tag, Set<Record1<String>> parents) {
        RECEIVED.add(parents);
        return DSL.noCondition();
    }

    /** The keys declared as bare ids, which nothing puts a parent's key into. */
    public static Condition countsOfBatchIds(ActorCategoryFilmCount counts, Set<Integer> actors) {
        return counts.ACTOR_ID.in(actors);
    }

    /** The keys declared as another table's records, which an actor's row is not. */
    public static Condition countsOfBatchFilms(ActorCategoryFilmCount counts, Set<FilmRecord> films) {
        return DSL.noCondition();
    }
}
