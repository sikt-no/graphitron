package no.sikt.graphitron.rewrite.test.querydb;

import graphql.ExecutionResult;
import graphql.GraphQL;
import no.sikt.graphitron.generated.issuing.Graphitron;
import no.sikt.graphitron.generated.issuing.schema.ConnectionSource;
import no.sikt.graphitron.generated.issuing.schema.VoucherCodec;
import no.sikt.graphitron.generated.issuing.schema.VoucherKeys;
import no.sikt.graphitron.generated.issuing.schema.VoucherRejectedException;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.FILM;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The issuing side end to end, over the {@code issuing} package: every film a language returns gets a
 * voucher that the codec verifies for {@code FilmVoucher} under the field's scope, carrying the film's
 * title as vouched for, in the form the field's scalar serializes it; all of one operation's vouchers share one vouch id and expire the
 * field's lifetime after the operation started, and another operation mints another vouch id. A
 * connection of films mints a voucher for each node it pages as the list does, under the same vouch id.
 */
@ExecutionTier
class VoucherIssueExecutionTest {

    private static final String CLAIMS = "{\"sub\":\"test-user\"}";
    private static final String QUERY = "{ languages { films { filmId internalGraphitronVoucher } } }";

    @AutoClose
    static DSLContext dsl;
    static KeyPair pair;
    static VoucherKeys keys;
    static GraphQL graphql;
    static DataSource pool;

    @BeforeAll
    static void start() throws Exception {
        String url = SakilaDatabase.url();
        String user = SakilaDatabase.user();
        String password = SakilaDatabase.password();
        dsl = SakilaDatabase.dsl();
        pool = (DataSource) Proxy.newProxyInstance(VoucherIssueExecutionTest.class.getClassLoader(),
            new Class<?>[] {DataSource.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getConnection" -> SakilaDatabase.connect(url, user, password);
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "voucherIssueDataSource";
                default -> throw new UnsupportedOperationException(method.getName());
            });
        pair = KeyPairGenerator.getInstance(VoucherKeys.ALGORITHM).generateKeyPair();
        keys = VoucherKeys.ed25519("k1", pair.getPrivate(), Map.of("k1", pair.getPublic()));
        graphql = Graphitron.runtime(SQLDialect.POSTGRES, keys)
            .newGraphQL(Graphitron.buildSchema(b -> {}))
            .build();
    }

    private static ConnectionSource session() {
        return Sources.issuing(CLAIMS, pool);
    }

    private static List<String> vouchers(ExecutionResult result) {
        return films(result).stream().map(film -> (String) film.get("internalGraphitronVoucher")).toList();
    }

    /** Each film the languages return, its published id beside its voucher. */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> films(ExecutionResult result) {
        assertThat(result.getErrors()).isEmpty();
        var languages = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("languages");
        return languages.stream()
            .flatMap(language -> ((List<Map<String, Object>>) language.get("films")).stream())
            .toList();
    }

    private static ExecutionResult run() {
        return graphql.execute(Graphitron.newOwnedExecutionInput(session()).query(QUERY).build());
    }

    private static VoucherCodec.Token verify(VoucherCodec.Verifier verifier, String voucher) {
        return verifier.verify("FilmVoucher", voucher, "films", Set.of("title"));
    }

    /** The last of sakila's seeded film ids, 1 to 5; other execution tests write films of their own above it. */
    private static final int LAST_SEEDED_FILM = 5;

    /**
     * Judged on the seeded films: a film another test writes can change or go between the query and
     * the titles read beside it, so its voucher is verified and its vouched-for value left unjudged.
     */
    @Test
    void everyFilmGetsAVoucherVouchingForItsTitleAndNoLookup() {
        var before = Instant.now().minusSeconds(1);
        var films = films(run());
        var titles = dsl.select(FILM.FILM_ID, FILM.TITLE).from(FILM).fetchMap(FILM.FILM_ID, FILM.TITLE);
        assertThat(films).isNotEmpty();
        var verifier = VoucherCodec.verifier(keys, Instant.now());
        for (var film : films) {
            var token = verify(verifier, (String) film.get("internalGraphitronVoucher"));
            assertThat(token.keyId()).isEqualTo("k1");
            var filmId = (String) film.get("filmId");
            if (Integer.valueOf(filmId) <= LAST_SEEDED_FILM) {
                assertThat(token.vouchedFor())
                    .containsExactly(Map.entry("title", titles.get(Integer.valueOf(filmId))));
            }
            assertThat(token.expires()).isBetween(before.plus(Duration.ofMinutes(5)).minusSeconds(1),
                Instant.now().plus(Duration.ofMinutes(5)));
        }
    }

    /**
     * A single, nullable field into an issuing type answers the referenced row, not {@code null}: the
     * type's written fields are sealed into the voucher, so no presence column could tell the row
     * absent, and the row's existence decides.
     */
    @Test
    @SuppressWarnings("unchecked")
    void aSingleFieldIntoAnIssuingTypeAnswersItsRowWithAVoucher() {
        var result = graphql.execute(Graphitron.newOwnedExecutionInput(session())
            .query("{ inventories { inventoryId film { internalGraphitronVoucher } } }").build());
        assertThat(result.getErrors()).isEmpty();
        var inventories = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("inventories");
        assertThat(inventories).isNotEmpty();
        var verifier = VoucherCodec.verifier(keys, Instant.now());
        for (var inventory : inventories) {
            var film = (Map<String, Object>) inventory.get("film");
            assertThat(film).as("inventory %s's film", inventory.get("inventoryId")).isNotNull();
            assertThat(verify(verifier, (String) film.get("internalGraphitronVoucher")).keyId()).isEqualTo("k1");
        }
    }

    /**
     * A vouched-for {@code String} over the {@code mpaa_rating} enum column carries the value the field
     * answers, the one the database stores: film 3's {@code NC-17}, not the generated constant's name
     * {@code NC_17}, which names no value of the column an accepting side could compare it with.
     */
    @Test
    @SuppressWarnings("unchecked")
    void aVouchedForTextOverADatabaseEnumCarriesTheStoredValueTheFieldAnswers() {
        var result = graphql.execute(Graphitron.newOwnedExecutionInput(session())
            .query("{ ratedFilms { filmId rating internalGraphitronVoucher } }").build());
        assertThat(result.getErrors()).isEmpty();
        var films = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("ratedFilms");
        var film = films.stream().filter(f -> "3".equals(f.get("filmId"))).findFirst().orElseThrow();
        assertThat(film).containsEntry("rating", "NC-17");
        var token = VoucherCodec.verifier(keys, Instant.now())
            .verify("FilmRatingVoucher", (String) film.get("internalGraphitronVoucher"), "film-ratings", Set.of("rating"));
        assertThat(token.vouchedFor()).containsExactly(Map.entry("rating", "NC-17"));
    }

    @Test
    void anOperationsVouchersShareOneVouchIdAndAnotherOperationMintsAnother() {
        var verifier = VoucherCodec.verifier(keys, Instant.now());
        var first = vouchers(run()).stream().map(v -> verify(verifier, v).vouchId()).distinct().toList();
        var second = vouchers(run()).stream().map(v -> verify(verifier, v).vouchId()).distinct().toList();
        assertThat(first).hasSize(1);
        assertThat(second).hasSize(1);
        assertThat(first.get(0)).isNotEqualTo(second.get(0));
    }

    @Test
    void aVoucherIsBoundToItsTypeAndToNoCaller() {
        var voucher = vouchers(run()).get(0);
        assertThat(java.util.Arrays.stream(VoucherCodec.Token.class.getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName))
            .doesNotContain("caller");
        assertThatThrownBy(() -> VoucherCodec.verifier(keys, Instant.now())
                .verify("Film", voucher, "films", Set.of("title")))
            .isInstanceOfSatisfying(VoucherRejectedException.class,
                e -> assertThat(e.reason()).isEqualTo(VoucherRejectedException.Reason.SIGNATURE));
    }

    /**
     * The {@code filmsPage} connections of the seeded languages, by name: other execution tests write
     * languages of their own, and the name column is a {@code char(20)}, so it is read stripped.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> seededPages(ExecutionResult result) {
        assertThat(result.getErrors()).isEmpty();
        var languages = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("languages");
        return languages.stream()
            .filter(language -> Set.of("English", "Italian", "Japanese").contains(((String) language.get("name")).strip()))
            .collect(Collectors.toMap(language -> ((String) language.get("name")).strip(),
                language -> (Map<String, Object>) language.get("filmsPage")));
    }

    /** The vouchers of a page's nodes, read off its edges, in page order. */
    private static List<String> edgeVouchers(Map<String, Object> page) {
        return edgeNodes(page).stream().map(node -> (String) node.get("internalGraphitronVoucher")).toList();
    }

    /** The film ids of a page's nodes, read beside their vouchers, in page order. */
    private static List<String> edgeFilmIds(Map<String, Object> page) {
        return edgeNodes(page).stream().map(node -> (String) node.get("filmId")).toList();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> edgeNodes(Map<String, Object> page) {
        return ((List<Map<String, Object>>) page.get("edges")).stream()
            .map(edge -> (Map<String, Object>) edge.get("node"))
            .toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> pageInfo(Map<String, Object> page) {
        return (Map<String, Object>) page.get("pageInfo");
    }

    private static ExecutionResult page(String arguments) {
        return graphql.execute(Graphitron.newOwnedExecutionInput(session()).query("{ languages { name filmsPage("
            + arguments + ") { totalCount edges { cursor node { filmId internalGraphitronVoucher } }"
            + " pageInfo { hasNextPage endCursor } } } }").build());
    }

    /**
     * Each node a connection of an issuing type pages gets a voucher that verifies as the list's do,
     * carrying the film's title as vouched for. English holds the seeded
     * films, the lowest ids, so its first page is films 1 and 2 by the key the connection orders on;
     * films other tests write are English too, so its count is at least the seeded five. Italian and
     * Japanese have no films, and their pages are empty, counting none.
     */
    @Test
    void aConnectionOfAnIssuingTypeMintsAVoucherForEachNodeItPages() {
        var pages = seededPages(page("first: 2"));
        var titles = dsl.select(FILM.FILM_ID, FILM.TITLE).from(FILM).where(FILM.FILM_ID.le(LAST_SEEDED_FILM))
            .fetchMap(FILM.FILM_ID, FILM.TITLE);
        var english = pages.get("English");
        var verifier = VoucherCodec.verifier(keys, Instant.now());
        var tokens = edgeVouchers(english).stream().map(voucher -> verify(verifier, voucher)).toList();
        assertThat(edgeFilmIds(english)).containsExactly("1", "2");
        assertThat(tokens).extracting(VoucherCodec.Token::vouchedFor)
            .containsExactly(Map.<String, Object>of("title", titles.get(1)), Map.<String, Object>of("title", titles.get(2)));
        assertThat((Integer) english.get("totalCount")).isGreaterThanOrEqualTo(LAST_SEEDED_FILM);
        assertThat(pageInfo(english).get("hasNextPage")).isEqualTo(true);
        for (var empty : List.of("Italian", "Japanese")) {
            assertThat(pages.get(empty).get("totalCount")).as(empty).isEqualTo(0);
            assertThat(edgeVouchers(pages.get(empty))).as(empty).isEmpty();
            assertThat(pageInfo(pages.get(empty)).get("hasNextPage")).as(empty).isEqualTo(false);
        }
    }

    /**
     * The page after the first, by its end cursor, carries the next films' vouchers: films 3 and 4,
     * each vouching for its own title.
     */
    @Test
    void theNextPageOfAConnectionOfAnIssuingTypeMintsTheNextFilmsVouchers() {
        var cursor = (String) pageInfo(seededPages(page("first: 2")).get("English")).get("endCursor");
        var english = seededPages(page("first: 2, after: \"" + cursor + "\"")).get("English");
        var titles = dsl.select(FILM.FILM_ID, FILM.TITLE).from(FILM).where(FILM.FILM_ID.le(LAST_SEEDED_FILM))
            .fetchMap(FILM.FILM_ID, FILM.TITLE);
        var verifier = VoucherCodec.verifier(keys, Instant.now());
        var tokens = edgeVouchers(english).stream().map(voucher -> verify(verifier, voucher)).toList();
        assertThat(edgeFilmIds(english)).containsExactly("3", "4");
        assertThat(tokens).extracting(VoucherCodec.Token::vouchedFor)
            .containsExactly(Map.<String, Object>of("title", titles.get(3)), Map.<String, Object>of("title", titles.get(4)));
    }

    /**
     * A film's vouchers from the list and from the connection in one operation share the operation's
     * one vouch id, and the connection's node for a seeded film vouches for what the list's element
     * does; a film another test writes can change between the two reads, so it is left unjudged.
     */
    @Test
    @SuppressWarnings("unchecked")
    void aConnectionAndAListOfAnIssuingTypeShareTheOperationsVouchId() {
        var result = graphql.execute(Graphitron.newOwnedExecutionInput(session()).query(
            "{ languages { films { filmId internalGraphitronVoucher } filmsPage(first: 3) { nodes { filmId internalGraphitronVoucher } } } }")
            .build());
        assertThat(result.getErrors()).isEmpty();
        var languages = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("languages");
        var verifier = VoucherCodec.verifier(keys, Instant.now());
        var listedFilms = languages.stream()
            .flatMap(language -> ((List<Map<String, Object>>) language.get("films")).stream())
            .toList();
        var pagedFilms = languages.stream()
            .flatMap(language -> ((List<Map<String, Object>>) ((Map<String, Object>) language.get("filmsPage"))
                .get("nodes")).stream())
            .toList();
        assertThat(pagedFilms).isNotEmpty();
        assertThat(java.util.stream.Stream.concat(listedFilms.stream(), pagedFilms.stream())
                .map(film -> verify(verifier, (String) film.get("internalGraphitronVoucher")).vouchId()).distinct())
            .hasSize(1);
        var listed = listedFilms.stream().collect(Collectors.toMap(film -> (String) film.get("filmId"),
            film -> verify(verifier, (String) film.get("internalGraphitronVoucher")).vouchedFor(), (a, b) -> a));
        for (var film : pagedFilms) {
            var filmId = (String) film.get("filmId");
            if (Integer.valueOf(filmId) <= LAST_SEEDED_FILM) {
                assertThat(verify(verifier, (String) film.get("internalGraphitronVoucher")).vouchedFor())
                    .isEqualTo(listed.get(filmId));
            }
        }
    }
    /** Each report's id beside the voucher its row answered, read off {@code reports}. */
    @SuppressWarnings("unchecked")
    private static Map<String, String> reportVouchers(ExecutionResult result, String field) {
        assertThat(result.getErrors()).isEmpty();
        var reports = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get(field);
        return reports.stream().collect(Collectors.toMap(r -> (String) r.get("id"),
            r -> (String) r.get("internalGraphitronVoucher")));
    }

    private static Object reportOwner(VoucherCodec.Verifier verifier, String voucher) {
        return verifier.verify("VgsRapport", voucher, "vgs-rapporter", Set.of("eierId")).vouchedFor().get("eierId");
    }

    /**
     * A keyed entity a root field returns answers a voucher for its own row, vouching for its owner, as a
     * client reading the issuing subgraph alone gets it.
     */
    @Test
    void aRootReturningAKeyedIssuingTypeAnswersEachRowWithAVoucherForItsOwner() {
        var vouchers = reportVouchers(graphql.execute(Graphitron.newOwnedExecutionInput(session())
            .query("{ vouchedReports { id internalGraphitronVoucher } }").build()), "vouchedReports");
        var verifier = VoucherCodec.verifier(keys, Instant.now());
        assertThat(vouchers).containsOnlyKeys("1", "2", "3");
        assertThat(reportOwner(verifier, vouchers.get("1"))).isEqualTo("olivia");
        assertThat(reportOwner(verifier, vouchers.get("2"))).isEqualTo("peter");
        assertThat(reportOwner(verifier, vouchers.get("3"))).isEqualTo("olivia");
    }

    /**
     * The hop @requires asks of the router: the issuing subgraph's _entities, given a report's key alone,
     * answers the voucher for that report, which the router hands to the accepting subgraph.
     */
    @Test
    void theEntityLookupAnswersTheVoucherTheRouterFetchesBesideTheKey() {
        var vouchers = reportVouchers(graphql.execute(Graphitron.newOwnedExecutionInput(session())
            .query("""
                query ($representations: [_Any!]!) {
                  _entities(representations: $representations) { ... on VgsRapport { id internalGraphitronVoucher } }
                }""")
            .variables(Map.of("representations", List.of(
                Map.of("__typename", "VgsRapport", "id", "2"), Map.of("__typename", "VgsRapport", "id", "1"))))
            .build()), "_entities");
        var verifier = VoucherCodec.verifier(keys, Instant.now());
        assertThat(reportOwner(verifier, vouchers.get("2"))).isEqualTo("peter");
        assertThat(reportOwner(verifier, vouchers.get("1"))).isEqualTo("olivia");
    }
}
