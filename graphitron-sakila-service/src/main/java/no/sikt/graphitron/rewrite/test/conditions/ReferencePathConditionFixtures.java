package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Actor;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Address;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Category;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Customer;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.FilmActor;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.FilmCategory;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.FilmEndorsement;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.FilmsForActor;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.JtiEvent;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.JtiEventNote;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.JtiEventStream;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Language;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Payment;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Rental;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.RoleAssignment;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.SplitFilterParent;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.SplitFilterTarget;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Store;
import org.jooq.Condition;
import org.jooq.impl.DSL;

/**
 * Execution-tier fixtures: {@code @reference(path: [{condition: {...}}])} condition methods
 * used by the Sakila example schema to exercise the {@code @condition}-join SQL shape end-to-end.
 *
 * <p>Each method here expresses an existing FK relationship as a SQL predicate so the
 * condition-join emission path can be exercised against real data and its output compared with
 * the FK-equivalent navigation. Sakila's natural FKs are the source of truth; these methods are
 * intentionally non-novel so the execution-tier asserts the SQL shape itself (parent + condition
 * + parentInput JOIN; correlated subquery in the inline shape) rather than the predicate.
 *
 * <p>Every parameter names the concrete generated jOOQ table it joins: a condition alone says where
 * its path arrives by its second parameter, so one taking any table leaves the path with nowhere
 * to go, which is a defect.
 */
public final class ReferencePathConditionFixtures {

    private ReferencePathConditionFixtures() {}

    /**
     * Inline-TableField fixture: condition expressing the natural {@code customer.address_id =
     * address.address_id} FK as a Java predicate. Used by {@code Customer.addressByCondition}
     * to exercise the inline emission shape (correlated subquery wrapped in
     * {@code DSL.multiset(...)} with the condition method providing the WHERE-side predicate).
     */
    public static Condition customerToAddress(Customer customer, Address address) {
        return customer.ADDRESS_ID.eq(address.ADDRESS_ID);
    }

    /**
     * Narrows a step along a foreign key to a language: every language but Italian. A path carrying it
     * is filtered, so a step reaching one row may reach none for a key, and the rows it finds are not
     * one per key.
     */
    public static Condition languageOtherThanItalian(Film film, Language language) {
        return DSL.trim(language.NAME).ne("Italian");
    }

    /**
     * Condition expressing the {@code film -> film_actor -> actor}
     * junction as an EXISTS predicate. Used by {@code Film.actorsByCondition} to exercise the
     * split-rows emission shape ({@code FROM actor JOIN film ON cond(film, actor) JOIN
     * parentInput ON film.film_id = parentInput.film_id}). The EXISTS subquery is the only way
     * to express a junction-mediated relationship as a two-arg condition predicate.
     */
    public static Condition filmActorsViaCondition(Film film, Actor actor) {
        return DSL.exists(
            DSL.selectOne()
                .from(FilmActor.FILM_ACTOR)
                .where(FilmActor.FILM_ACTOR.FILM_ID.eq(film.FILM_ID))
                .and(FilmActor.FILM_ACTOR.ACTOR_ID.eq(actor.ACTOR_ID))
        );
    }

    /**
     * Bridging-hop fixture: the terminal {@code @condition} of an FK-then-condition path
     * ({@code [{key: "film_actor_film_id_fkey"}, {condition: filmActorJunctionToActor}]}), used by
     * {@code Film.actorsViaJunctionCondition}. The first hop is an FK to the {@code film_actor}
     * junction; this method is the second (terminal) hop joining the junction to {@code actor}, so
     * its parameters are the junction (source) and the leaf (target).
     *
     * <p>The parameters are the concrete jOOQ table types {@link FilmActor} and {@link Actor},
     * which are mutually incompatible, so the
     * argument order is type-checked at compile time: if the split-rows emitter reverses the two
     * aliases on this bridging hop (calling {@code filmActorJunctionToActor(actorAlias,
     * filmActorAlias)}), the generated resolver fails to compile in {@code compile-spec}. That is
     * the regression guard for the opptak {@code samordnaOrganisasjoner} incompatible-types defect,
     * which first-hop fixtures typed with the same table at both ends could not catch.
     */
    public static Condition filmActorJunctionToActor(FilmActor filmActor, Actor actor) {
        return filmActor.ACTOR_ID.eq(actor.ACTOR_ID);
    }

    /**
     * Hop-filter fixture: the {@code condition:} half of a {@code {key:, condition:}} hop from the
     * {@code film_actor} junction to {@code actor}, keeping every actor but ED. The key still joins
     * the hop; this narrows it. Used by {@code FilmFacetFilter.castExceptEd}, where the missing
     * CHASE bucket (ED CHASE is the only CHASE) shows the condition reached the facet's join.
     */
    public static Condition actorIsNotEd(FilmActor filmActor, Actor actor) {
        return actor.FIRST_NAME.ne("ED");
    }

    /**
     * Hop-filter fixture: the {@code condition:} half of a {@code {table:, condition:}} hop from
     * {@code rental} to {@code customer}, keeping only active customers. The foreign key still joins
     * the hop; this narrows it, so a rental to an inactive customer reaches no row.
     */
    public static Condition customerIsActive(Rental rental, Customer customer) {
        return customer.ACTIVEBOOL.isTrue();
    }

    /**
     * Hop-filter fixture: the {@code condition:} half of a {@code {table:, condition:}} hop from
     * {@code rental} to {@code payment}, keeping a rental's latest payment alone. The foreign key still
     * joins the hop and reaches every payment of the rental; this is the author's word that one is meant.
     */
    public static Condition latestPaymentOfRental(Rental rental, Payment payment) {
        var other = Payment.PAYMENT.as("latest_payment");
        return payment.PAYMENT_ID.eq(DSL.select(DSL.max(other.PAYMENT_ID)).from(other)
            .where(other.RENTAL_ID.eq(rental.RENTAL_ID)));
    }

    /**
     * Hop-filter fixture: the {@code condition:} half of a {@code {table:, condition:}} hop from
     * {@code rental} to {@code payment} that narrows nothing, so a single record read along it keeps the
     * author's word that one payment is meant even where a rental has several, and is refused for it.
     */
    public static Condition anyPaymentOfRental(Rental rental, Payment payment) {
        return DSL.noCondition();
    }

    /**
     * Hop-filter fixture: the {@code condition:} half of a {@code {table:, condition:}} hop from
     * {@code film_category} to {@code category}, keeping every category but a root one, which has no
     * parent. The foreign key still joins the hop; this narrows it, so a film filed only under the
     * root genre reaches no category.
     */
    public static Condition categoryIsNotRoot(FilmCategory filmCategory, Category category) {
        return category.PARENT_CATEGORY_ID.isNotNull();
    }

    /**
     * Hop-filter fixture: the {@code condition:} half of a {@code {key:, condition:}} hop over the key
     * from {@code category} to itself, keeping every category but the comedies. The key still joins the
     * hop and says which way it goes; this narrows it, reading the category arrived at only.
     */
    public static Condition arrivedCategoryIsNoComedy(Category departed, Category arrived) {
        return arrived.NAME.ne("Comedy");
    }

    /**
     * Hop fixture: a {@code condition:} element written alone from a category to its parent, the join
     * the key from {@code category} to itself makes toward the row it points at. A list ends its path
     * on it to read the parents, where the key itself would be walked back to the children.
     */
    public static Condition categoryToParent(Category child, Category parent) {
        return child.PARENT_CATEGORY_ID.eq(parent.CATEGORY_ID);
    }

    /**
     * Hop-filter fixture: the {@code condition:} half of a {@code {table:, condition:}} hop out of
     * {@code films_for_actor}'s result to {@code film}, keeping only the films described as comedies.
     * The name-matched key still joins the hop; this narrows it.
     */
    public static Condition filmIsComedy(FilmsForActor films, Film film) {
        return film.DESCRIPTION.contains("Comedy");
    }

    /**
     * Hop fixture: a {@code condition:} element written alone out of {@code films_for_actor}'s result
     * to {@code film}, pairing no columns, so this is the whole join: each result row meets its film.
     */
    public static Condition filmOfActorFilm(FilmsForActor films, Film film) {
        return films.FILM_ID.eq(film.FILM_ID);
    }

    /**
     * Hop fixture: a {@code condition:} element written alone out of {@code films_for_actor}'s result
     * to {@code role_assignment}, a table with no primary key, so a read whose path ends there has no
     * order of its own and is refused before it runs.
     */
    public static Condition roleAssignmentOfActorFilm(FilmsForActor films, RoleAssignment roles) {
        return roles.HOLDER_ID.eq(films.FILM_ID);
    }

    /**
     * Filter-path fixture: the natural {@code customer.address_id = address.address_id} FK as a
     * predicate, with <em>concrete</em> parameter types. A filter site carries no return-type
     * {@code @table} binding, so the target table is read off this signature. Reaching a joined column from a
     * filter is the same relationship the inline fixture navigates, expressed for the position
     * that has to reflect.
     */
    public static Condition customerToAddressConcrete(Customer customer, Address address) {
        return customer.ADDRESS_ID.eq(address.ADDRESS_ID);
    }

    /**
     * Filter-path fixture: {@code film -> film_actor} on the junction's own FK column, concrete
     * parameters for the same reason as {@link #customerToAddressConcrete}. One film reaches many
     * junction rows, so a filter through this hop is the grain proof: the correlated
     * {@code EXISTS} must return each film once however many junction rows match.
     */
    public static Condition filmToFilmActor(Film film, FilmActor filmActor) {
        return film.FILM_ID.eq(filmActor.FILM_ID);
    }

    /**
     * Grain-proof fixture: a hop-0 {@code {key:, condition:}} filter on a single-cardinality
     * {@code @splitQuery} whose predicate reads a <em>parent</em> column
     * ({@code split_filter_parent.include}). The parameters are the concrete parent and target
     * jOOQ tables, so the argument order is type-checked at compile time: the earlier emitter
     * bound the hop-0 <em>target</em> alias ({@link SplitFilterTarget}) as both parameters, which
     * fails javac against the declared {@code (SplitFilterParent, SplitFilterTarget)} signature.
     * The current emitter binds the parent alias as the source, so the filter is evaluated per
     * parent (parent-PK grain) rather than per shared target row.
     */
    public static Condition splitFilterParentIncluded(SplitFilterParent parent, SplitFilterTarget target) {
        return parent.INCLUDE.isTrue();
    }

    /**
     * A hop-0 {@code {key:, condition:}} filter on a joined-table participant's join to its base: the
     * base row only where it carries a title. A participant field reached over such a hop is read off
     * the participant's own row, not the base row a page of the interface holds.
     */
    public static Condition noteEventTitled(JtiEventNote note, JtiEvent event) {
        return event.TITLE.isNotNull();
    }

    /**
     * A {@code {key:, condition:}} hop on a joined-table participant's join to its base that the rows
     * tell apart: the base row only where its title starts with "Kick". Event 1's note reaches it and
     * event 4 has no note row, so a participant field over this hop answers on one and not the other.
     */
    public static Condition noteEventKickoff(JtiEventNote note, JtiEvent event) {
        return event.TITLE.startsWith("Kick");
    }

    /**
     * A condition straight off a joined-table participant's table to a table no key of it reaches: the
     * stream of the event the note specialises.
     */
    public static Condition noteStream(JtiEventNote note, JtiEventStream stream) {
        var event = no.sikt.graphitron.rewrite.test.jooq.public_.Tables.JTI_EVENT;
        return DSL.exists(DSL.selectOne().from(event)
            .where(event.EVENT_ID.eq(note.EVENT_ID), event.STREAM_ID.eq(stream.STREAM_ID)));
    }

    /**
     * The note the multi-tenant fixture's endorsements carry, so a condition path and a root
     * filter both read only the rows that fixture inserted into the shared default database.
     */
    public static final String TENANT_ENDORSEMENT_NOTE = "parent-row tenant fixture";

    /**
     * Every fixture endorsement, whatever the store: the multi-tenant schema's
     * {@code Store.endorsements} path, which reaches endorsements of films in other tenants from
     * below a tenant-bound root. Store and endorsement are both global, so the statement stays on
     * the default source.
     */
    public static Condition everyTenantFixtureEndorsement(Store store, FilmEndorsement endorsement) {
        return endorsement.NOTE.eq(TENANT_ENDORSEMENT_NOTE);
    }
}
