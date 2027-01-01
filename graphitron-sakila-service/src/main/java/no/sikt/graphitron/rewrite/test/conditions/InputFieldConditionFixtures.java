package no.sikt.graphitron.rewrite.test.conditions;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Address;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.City;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Content;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.CustomerRecord;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Customer;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.FilmsForActor;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Language;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.Project;
import org.jooq.Condition;
import org.jooq.Table;
import org.jooq.impl.DSL;

import java.util.HashMap;
import java.util.Map;

/**
 * Condition-method stubs for Phase 4 ({@code @condition} on {@code INPUT_FIELD_DEFINITION}) spec fixtures.
 *
 * <p>Phase 4b: nested-arg extraction is wired, so {@code filmId} arrives as the actual value
 * passed in the GraphQL input. Methods here return real jOOQ predicates so execution tests can
 * assert filtering behavior. A {@code null} input still maps to {@code noCondition()} to match
 * the "absent value == unconstrained" semantics of optional GraphQL input fields.
 */
public final class InputFieldConditionFixtures {

    @SuppressWarnings("unused")
    private static final Table<?> FILM_CATALOG_GUARD = Film.FILM;

    private InputFieldConditionFixtures() {}

    /**
     * Input-field {@code @condition} for a {@code filmId} field. Used on {@code FilmConditionInput}
     * (a {@code @table} input) and {@code PlainFilmIdInput} (a plain input). Produces
     * {@code filmTable.film_id = ?} for non-null {@code filmId}, {@code noCondition()} otherwise.
     * Resolving through {@code table.field(Film.FILM.FILM_ID)} keeps the predicate anchored in
     * the caller's aliased table so jOOQ renders the WHERE against the aliased FROM correctly.
     */
    public static Condition filmIdCondition(Table<?> table, String filmId) {
        if (filmId == null) {
            return DSL.noCondition();
        }
        return table.field(Film.FILM.FILM_ID).eq(Integer.parseInt(filmId));
    }

    /**
     * The projected-key shape: a {@code @condition} whose parameter is the decoded key rather than the
     * wire form, so an {@code argMapping} of {@code "filmId: in.filmId.film_id"} over an
     * {@code ID! @nodeId(typeName: "Film")} input field binds it directly. The sibling above takes a
     * {@code String} and parses, which is what an author writes when the decode is not available;
     * this is what they write when it is, and the two together are the before and after of the
     * key-column projection.
     */
    public static Condition filmIdKeyEquals(Table<?> table, Integer filmId) {
        if (filmId == null) {
            return DSL.noCondition();
        }
        return table.field(Film.FILM.FILM_ID).eq(filmId);
    }

    /** {@link #filmIdKeyEquals}, its parameter a name an {@code argMapping} could take for a sigil. */
    public static Condition filmIdOfDollar(Table<?> table, Integer $filmId) {
        return filmIdKeyEquals(table, $filmId);
    }

    /**
     * Input-field {@code @condition} narrowing customers by first name. A {@code null}
     * {@code firstName} maps to {@code noCondition()} (absent value == unconstrained), so a query
     * whose inline {@code @reference} filter argument is silently dropped returns UNFILTERED rows.
     * This is the reproducer for the defect: an inline (non-{@code @splitQuery}) reference
     * filter used to read its argument off the ancestor fetcher's {@code env} (which has no such
     * argument), collapsing the predicate to {@code noCondition()}. The fix reads it off the inline
     * field's own {@code SelectedField}, so the predicate narrows as the client asked.
     */
    public static Condition customerFirstNameEquals(Table<?> table, String firstName) {
        if (firstName == null) {
            return DSL.noCondition();
        }
        return table.field(Customer.CUSTOMER.FIRST_NAME).eq(firstName);
    }

    /**
     * Outer field-level {@code @condition(override: true)} method. Takes the enclosing
     * {@code filter} input argument as a record and produces {@code film.film_id >= 2}. Paired
     * with an inner {@code filmIdCondition} method via {@code filter.filmId = "1"}, the combined
     * WHERE is {@code (film_id >= 2) AND (film_id = 1)} which matches zero rows, pinning the
     * rewrite's override semantics (inner explicit methods survive across an outer override)
     * against the legacy "outer owns everything" rule that would drop the inner predicate and
     * return films 2..5.
     */
    public static Condition outerOverrideMethod(Table<?> table, FilmIdFilter filter) {
        return table.field(Film.FILM.FILM_ID).ge(2);
    }

    /**
     * FK-target {@code @nodeId} {@code @condition} method. The declared first parameter is
     * the concrete FK-target table {@link Address} (not the input's own {@code customer} table),
     * so the generated condition only compiles if the condition glue hands it an
     * aliased {@code Address} from the correlated {@code EXISTS} rather than the root
     * {@code customer} local. Filters on the FK-target table to prove the alias is bound there:
     * customers whose address is in district {@code Alberta}. {@code addressId} is unused, the
     * {@code override} suppressing the implicit key predicate; it is present so the binding shape
     * mirrors a real consumer method that receives the key alongside the table.
     *
     * <p>Declared as {@code Integer} and not as the wire string: the schema projects
     * {@code Address}'s key column into it with {@code argMapping}, a whole key landing only on the
     * node's record or a tuple of it. The override suppresses the predicate, never the decode.
     */
    public static Condition addressDistrictAlberta(Address address, Integer addressId) {
        return address.DISTRICT.eq("Alberta");
    }

    /**
     * Field-level {@code @condition(override: true)} paired with an FK-target {@code @nodeId}
     * input field, mirroring the opptak {@code soknadsmangeltyperCondition} shim shape. The declared
     * first parameter is the concrete root table {@link Customer} (the table the query selects from),
     * so the generated shim only compiles if it hands this method the root {@code table} local while
     * still wrapping the sibling FK-target term in a correlated EXISTS. Restricts to active
     * customers; combined with {@code addressDistrictAlberta} the shim is
     * {@code (customer.activebool = true) AND EXISTS(address district = 'Alberta')}.
     */
    public static Condition customersActiveOnly(Customer table) {
        return table.ACTIVEBOOL.eq(true);
    }

    /**
     * Composite-key FK-target {@code @nodeId} {@code @condition(override)}. project_note
     * reaches project through a composite FK {@code (org_id, project_id)}. The declared first
     * parameter is the concrete FK-target {@link Project}, so the generated code only compiles if
     * the condition glue hands it an aliased Project from the correlated EXISTS (whose
     * correlation ANDs both composite-FK slots) rather than the project_note table. Filters notes
     * whose project is named {@code Atlas}. {@code projectId} is unused, the {@code override}
     * suppressing the implicit key predicate.
     *
     * <p>The composite half of {@link #addressDistrictAlberta}'s contract: a node type whose key
     * spans two columns decodes to a typed jOOQ {@code Row2}, so that is what an authored parameter
     * bound to the slot declares. The override suppresses the predicate, never the decode.
     */
    public static Condition projectNameAtlas(Project table, org.jooq.Row2<Integer, Integer> projectId) {
        return table.NAME.eq("Atlas");
    }

    /**
     * Input-field {@code @condition(override: true)} on a routine's result: narrows
     * {@code films_for_actor}'s rows to titles starting with {@code titleStartsWith}, read off the
     * function table the child connection's page is cut from. A {@code null} value maps to
     * {@code noCondition()}.
     */
    public static Condition actorFilmTitleStartsWith(Table<?> table, String titleStartsWith) {
        if (titleStartsWith == null) {
            return DSL.noCondition();
        }
        return table.field(FilmsForActor.FILMS_FOR_ACTOR.TITLE).startsWith(titleStartsWith);
    }

    /**
     * Input-field {@code @condition} on an input-object field
     * ({@code RentalRateRange { fra, til }}) whose two {@code BigDecimal} parameters bind one
     * level in to the same-named nested fields BY NAME, with no {@code argMapping}. Filters films
     * whose {@code rental_rate} falls in {@code [fra, til]}; a {@code null} bound is unconstrained
     * on that side. Paired with an explicit-{@code argMapping} sibling query to prove the inferred
     * form filters identically. Resolving through {@code table.field(Film.FILM.RENTAL_RATE)} keeps
     * the predicate anchored in the caller's aliased table.
     */
    public static Condition rentalRateRange(Table<?> table, java.math.BigDecimal fra, java.math.BigDecimal til) {
        Condition c = DSL.noCondition();
        if (fra != null) {
            c = c.and(table.field(Film.FILM.RENTAL_RATE).ge(fra));
        }
        if (til != null) {
            c = c.and(table.field(Film.FILM.RENTAL_RATE).le(til));
        }
        return c;
    }

    /**
     * Input-field {@code @condition} taking its input object whole as a record, built at each field
     * consuming the filter: films whose {@code rental_rate} falls in {@code [fra, til]}, a
     * {@code null} bound unconstrained on that side.
     */
    public static Condition rentalRateBand(Table<?> table, RentalRateBand rentalRateRange) {
        return rentalRateRange == null
            ? DSL.noCondition()
            : rentalRateRange(table, rentalRateRange.fra(), rentalRateRange.til());
    }

    /**
     * Input-field {@code @condition} taking a list of input objects as a list of records: films whose
     * {@code text_rating} is one of the choices, each choice's {@code rating} the database string the
     * {@code TextRating} value maps to. An absent list is unconstrained.
     */
    public static Condition textRatingChoices(Table<?> table, java.util.List<TextRatingChoice> ratings) {
        if (ratings == null) {
            return DSL.noCondition();
        }
        return table.field(Film.FILM.TEXT_RATING)
            .in(ratings.stream().map(TextRatingChoice::rating).toList());
    }

    /**
     * Arg-level {@code @condition(override: true)} prefix-match on {@code language.name}. Serves
     * two call-site shapes that share one method: the authored non-key filter on a lookup
     * coordinate ({@code Query.languagesByKeyFiltered}, composed beside the VALUES join) and the
     * authored filter on a field nested inside a plain nesting type
     * ({@code FilmInlineBundle.languageFiltered}, emitted through the sfName-threaded inline
     * path). A {@code null} prefix is unconstrained.
     */
    public static Condition languageNameStartsWith(Table<?> table, String name) {
        if (name == null) {
            return DSL.noCondition();
        }
        return table.field(Language.LANGUAGE.NAME).startsWith(name);
    }

    /**
     * Field-level {@code @condition(contextArguments: ["userId"])} on a {@code @splitQuery}
     * child ({@code Store.customersSeenByUser}): the {@code userId} value arrives from the
     * request context (threaded through {@code Graphitron.newExecutionInput(dsl, userId)}), not
     * from a field argument, and narrows to customers whose first name matches it
     * case-insensitively. A {@code null} context value matches no rows rather than all, so a
     * dropped context read is loud in behaviour tests.
     */
    public static Condition customerSeenByUser(Customer table, String userId) {
        if (userId == null) {
            return DSL.falseCondition();
        }
        return table.FIRST_NAME.equalIgnoreCase(userId);
    }

    /**
     * Field-level {@code @condition(argMapping: "principal: $session.principal")}: the value is a
     * member of the session handle the {@code <sessionState>} mount returned, read off the
     * statement's own connection, not a field argument or a context argument. Narrows to customers
     * whose first name matches the mounted principal case-insensitively; a {@code null} principal
     * matches no rows, so a dropped session read is loud in behaviour tests.
     */
    public static Condition customerOfPrincipal(Customer table, String principal) {
        if (principal == null) {
            return DSL.falseCondition();
        }
        return table.FIRST_NAME.equalIgnoreCase(principal);
    }

    /**
     * {@link #customerOfPrincipal} for a field over participants on tables of their own
     * ({@code Query.occupantsOfPrincipal}): called once per participant with that participant's
     * table, so it takes any table and reads its {@code first_name} by name. A {@code null}
     * principal matches no rows.
     */
    public static Condition occupantOfPrincipal(Table<?> table, String principal) {
        if (principal == null) {
            return DSL.falseCondition();
        }
        return table.field(DSL.name("first_name"), String.class).equalIgnoreCase(principal);
    }

    /**
     * Field-level {@code @condition} on a routine-backed read ({@code Query.tilgangerAdmin}).
     * The table handed in is the table-valued function's result, aliased into the FROM of the
     * statement that calls it, so the predicate lands in that statement's WHERE like any other
     * developer condition. Resolving the column off the passed table (rather than off a catalog
     * singleton) is what keeps it anchored to the caller's alias.
     */
    public static Condition tilgangAdminOnly(Table<?> table) {
        return table.field("rollekode", String.class).eq("admin");
    }

    /**
     * Argument-level {@code @condition(override: true)} on {@code Query.filmsByTitlePrefix}, whose
     * {@code titlePrefix} argument matches no column of {@code film}: the method owns the
     * predicate, so the argument needs no column. A {@code null} prefix is unconstrained.
     */
    public static Condition filmTitlePrefixCondition(Table<?> table, String titlePrefix) {
        if (titlePrefix == null) {
            return DSL.noCondition();
        }
        return table.field(Film.FILM.TITLE).startsWith(titlePrefix);
    }

    /**
     * An input field's {@code @condition(override: true)} over a {@code @reference} path to
     * {@code address}, the field naming no column: the sis shape, a flag the method owns. True keeps
     * customers whose address is in Alberta, false those whose address is elsewhere; the method is
     * not called where the flag is absent.
     */
    public static Condition addressInAlberta(Address address, Boolean inAlberta) {
        return Boolean.TRUE.equals(inAlberta) ? address.DISTRICT.eq("Alberta") : address.DISTRICT.ne("Alberta");
    }

    /**
     * An argument's {@code @condition(override: true)} over a {@code @reference} path to
     * {@code address}, the argument naming no column, taking the table as any table: the predicate
     * reads {@code address.district} off the table handed in, so a method handed the row's own
     * {@code customer} table fails rather than compiling and passing.
     */
    public static Condition addressInDistrict(Table<?> table, String inDistrict) {
        return java.util.Objects.requireNonNull(table.field(Address.ADDRESS.DISTRICT),
            "handed a table with no district column").eq(inDistrict);
    }

    /**
     * An input field's {@code @condition(override: true)} over a two-step {@code @reference} path,
     * {@code customer} to {@code address} to {@code city}: customers whose address's city is named
     * {@code cityName}.
     */
    public static Condition cityNamed(City city, String cityName) {
        return city.CITY_.eq(cityName);
    }

    /**
     * An input field's own {@code @condition} over a to-many {@code @reference} path, from
     * {@code address} to the customers living there: the resident is inactive. Beside the field's
     * implicit comparison, both must hold on the same resident.
     */
    public static Condition residentInactive(no.sikt.graphitron.rewrite.test.jooq.public_.tables.Customer customer,
                                             String firstName) {
        return customer.ACTIVEBOOL.isFalse();
    }

    /**
     * The node-id sibling of {@link #residentInactive}: the resident a node id names over a to-many
     * path from {@code address}, whose own {@code @condition} takes the decoded record.
     */
    public static Condition residentInactiveById(no.sikt.graphitron.rewrite.test.jooq.public_.tables.Customer customer,
                                                 CustomerRecord residentId) {
        return customer.ACTIVEBOOL.isFalse();
    }

    /**
     * How many times each counted fixture below was called on this thread since {@link #resetCalls()},
     * by method name. A condition method is called while the condition is built, on the caller's
     * thread, so a test reads how often the emitted condition calls it without reading the code.
     */
    private static final ThreadLocal<Map<String, Integer>> CALLS = ThreadLocal.withInitial(HashMap::new);

    /** Forgets this thread's counted calls. */
    public static void resetCalls() {
        CALLS.get().clear();
    }

    /** The calls this thread made to the named counted fixture since {@link #resetCalls()}. */
    public static int calls(String method) {
        return CALLS.get().getOrDefault(method, 0);
    }

    private static void called(String method) {
        CALLS.get().merge(method, 1, Integer::sum);
    }

    /**
     * An argument's {@code @condition(override: true)} on a field whose rows are the single-table
     * interface over {@code content}: content whose title starts with the prefix. Counted.
     */
    public static Condition contentTitlePrefix(Content content, String contentPrefix) {
        called("contentTitlePrefix");
        return contentPrefix == null ? DSL.noCondition() : content.TITLE.startsWith(contentPrefix);
    }

    /**
     * An input field's {@code @condition(override: true)} over {@code content_film_id_fkey} from that
     * interface's table: content of a film whose title starts with the prefix. Counted.
     */
    public static Condition contentFilmTitlePrefix(Film film, String filmPrefix) {
        called("contentFilmTitlePrefix");
        return film.TITLE.startsWith(filmPrefix);
    }

}
