package no.sikt.graphitron.rewrite.test.querydb;

import graphql.ExecutionResult;
import graphql.GraphQL;
import no.sikt.graphitron.generated.accepting.Graphitron;
import no.sikt.graphitron.generated.accepting.schema.ConnectionKey;
import no.sikt.graphitron.generated.accepting.schema.ConnectionSource;
import no.sikt.graphitron.generated.accepting.schema.ConnectionSources;
import no.sikt.graphitron.generated.accepting.schema.VoucherCodec;
import no.sikt.graphitron.generated.accepting.schema.VoucherKeys;
import no.sikt.graphitron.generated.accepting.schema.VoucherRejectedException;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.services.VouchedResultService;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

/**
 * The voucher handover end to end: the {@code issuing} package vouches for each result an application
 * references, and the {@code accepting} package verifies those vouchers and reads the vouched results
 * and everything below them, the details their SELECT nests and what a split query, a polymorphic
 * child and a service below them read, on the one connection its source leases for the key carrying
 * every owner the operation's vouchers vouch for, up to the cap. The accepting side reads as a role the
 * row-level security policies apply to, which admit a result and its details only to a connection whose
 * session set {@code app.vouched_owners} to a set naming the result's owner; the test's source sets it
 * from the key's vouched-for set, as the how-to writes it, and to the empty set for the key with no
 * parts, so a read outside a vouched subtree is admitted nothing.
 *
 * <p>{@code VgsRapport} is the field marker's case: a report is read on the caller's own connection, its
 * title with it, and only its entries, the field {@code @requiresVoucher} marks, are read on the vouched
 * key the report representations' vouchers are admitted into. Its entries page, a connection over entries
 * a discriminator tells apart, is loaded by the store on the same vouched key, one keyed page per
 * vouched-for set.
 */
@ExecutionTier
class VoucherAcceptExecutionTest {

    private static final String CLAIMS = "{\"sub\":\"test-user\"}";
    private static final String PROBE_USER = "voucher_accept_probe";
    private static final String PROBE_PASSWORD = "probe";
    private static final String SCOPE = "vgs-resultater";
    private static final String ENTITIES = """
        query ($representations: [_Any!]!) {
          _entities(representations: $representations) {
            ... on VgsResultat { id grade details { subject } }
          }
        }""";

    @AutoClose
    static DSLContext superDsl;
    static KeyPair pair;
    static VoucherKeys acceptingKeys;
    static GraphQL issuing;
    static GraphQL accepting;
    static DataSource issuingPool;
    static DataSource probePool;

    /** The keys the source leased for in one test, in lease order, and the keys it released. */
    static final List<ConnectionKey> LEASED = Collections.synchronizedList(new ArrayList<>());
    static final List<ConnectionKey> RELEASED = Collections.synchronizedList(new ArrayList<>());
    /** The SQL of every statement prepared in one test, on either side. */
    static final List<String> STATEMENTS = Collections.synchronizedList(new ArrayList<>());

    @BeforeAll
    static void start() throws Exception {
        String url = SakilaDatabase.url();
        String user = SakilaDatabase.user();
        String password = SakilaDatabase.password();
        superDsl = SakilaDatabase.dsl();
        SakilaDatabase.roleDdl(tx -> {
            dropProbeRole(tx);
            tx.execute("create role " + PROBE_USER + " login password '" + PROBE_PASSWORD + "'");
            tx.execute("grant select on vouched_result, vouched_result_detail, vouched_result_note,"
                + " vouched_report, vouched_report_entry, vouched_applicant to " + PROBE_USER);
        });

        pair = KeyPairGenerator.getInstance(VoucherKeys.ALGORITHM).generateKeyPair();
        var issuingKeys = no.sikt.graphitron.generated.issuing.schema.VoucherKeys.ed25519(
            "k1", pair.getPrivate(), Map.of("k1", pair.getPublic()));
        issuingPool = dataSource(url, user, password);
        issuing = no.sikt.graphitron.generated.issuing.Graphitron
            .runtime(SQLDialect.POSTGRES, issuingKeys)
            .newGraphQL(no.sikt.graphitron.generated.issuing.Graphitron.buildSchema(b -> {}))
            .build();
        acceptingKeys = VoucherKeys.ed25519("k1", pair.getPrivate(), Map.of("k1", pair.getPublic()));
        probePool = dataSource(url, PROBE_USER, PROBE_PASSWORD);
        accepting = Graphitron.runtime(SQLDialect.POSTGRES, acceptingKeys)
            .newGraphQL(Graphitron.buildSchema(b -> {}))
            .build();
    }

    @AfterAll
    static void stop() {
        if (superDsl != null) {
            SakilaDatabase.roleDdl(VoucherAcceptExecutionTest::dropProbeRole);
        }
    }

    @BeforeEach
    void forget() {
        LEASED.clear();
        RELEASED.clear();
        STATEMENTS.clear();
    }

    private static void dropProbeRole(org.jooq.DSLContext tx) {
        tx.execute("""
            do $$ begin
              if exists (select from pg_roles where rolname = '%s') then
                drop owned by %s;
              end if;
            end $$""".formatted(PROBE_USER, PROBE_USER));
        tx.execute("drop role if exists " + PROBE_USER);
    }

    private static DataSource dataSource(String url, String user, String password) {
        return (DataSource) Proxy.newProxyInstance(VoucherAcceptExecutionTest.class.getClassLoader(),
            new Class<?>[] {DataSource.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getConnection" -> recording(SakilaDatabase.connect(url, user, password));
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "voucherAcceptDataSource(" + user + ")";
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    /** {@code connection}, recording the SQL of every statement it prepares in {@link #STATEMENTS}. */
    private static java.sql.Connection recording(java.sql.Connection connection) {
        return (java.sql.Connection) Proxy.newProxyInstance(VoucherAcceptExecutionTest.class.getClassLoader(),
            new Class<?>[] {java.sql.Connection.class},
            (proxy, method, args) -> {
                if (method.getName().equals("prepareStatement")) {
                    STATEMENTS.add((String) args[0]);
                }
                try {
                    return method.invoke(connection, args);
                } catch (java.lang.reflect.InvocationTargetException e) {
                    throw e.getCause();
                }
            });
    }

    /** The statements read off the entry table, which a report's entries page reads. */
    private static List<String> entryStatements() {
        return STATEMENTS.stream().filter(sql -> sql.contains("vouched_report_entry")).toList();
    }

    /**
     * The accepting side's source, as the how-to writes one: the session setting the policies read is
     * set to the set of owners the key carries, and to the empty set for the key with no parts, the
     * request's own.
     */
    private static ConnectionSource acceptingSource() {
        return ConnectionSources.mounting(
            key -> probePool,
            (connection, key) -> {
                LEASED.add(key);
                // Each accepting type's arm sets the setting its policies read; the own key sets both to the
                // empty set, so a read outside a vouched subtree is admitted nothing.
                String[] owners = new String[0];
                Integer[] applicants = new Integer[0];
                if (key instanceof ConnectionKey.VouchedVgsResultat results) {
                    owners = results.vouchedFor().stream()
                        .map(ConnectionKey.VouchedVgsResultat.Row::eierId).toArray(String[]::new);
                } else if (key instanceof ConnectionKey.VouchedVgsRapport reports) {
                    owners = reports.vouchedFor().stream()
                        .map(ConnectionKey.VouchedVgsRapport.Row::eierId).toArray(String[]::new);
                } else if (key instanceof ConnectionKey.VouchedSoker applicantKey) {
                    applicants = applicantKey.vouchedFor().stream()
                        .map(ConnectionKey.VouchedSoker.Row::sokerId).toArray(Integer[]::new);
                }
                var dsl = DSL.using(connection, SQLDialect.POSTGRES);
                dsl.execute("select set_config('app.vouched_owners', ?::text, false)", (Object) owners);
                dsl.execute("select set_config('app.vouched_applicants', ?::text, false)", (Object) applicants);
            },
            (connection, key) -> RELEASED.add(key));
    }

    /** The vouched key of the results for {@code owners}. */
    private static ConnectionKey owners(String... owners) {
        var values = new java.util.LinkedHashSet<ConnectionKey.VouchedVgsResultat.Row>();
        for (var owner : owners) {
            values.add(new ConnectionKey.VouchedVgsResultat.Row(owner));
        }
        return new ConnectionKey.VouchedVgsResultat(values);
    }

    /** The vouched key of the reports for {@code owners}: the same values as a result's, an arm of its own. */
    private static ConnectionKey reportOwners(String... owners) {
        var values = new java.util.LinkedHashSet<ConnectionKey.VouchedVgsRapport.Row>();
        for (var owner : owners) {
            values.add(new ConnectionKey.VouchedVgsRapport.Row(owner));
        }
        return new ConnectionKey.VouchedVgsRapport(values);
    }

    /** The vouched key of the applicants {@code ids}. */
    private static ConnectionKey applicants(Integer... ids) {
        var values = new java.util.LinkedHashSet<ConnectionKey.VouchedSoker.Row>();
        for (var id : ids) {
            values.add(new ConnectionKey.VouchedSoker.Row(id));
        }
        return new ConnectionKey.VouchedSoker(values);
    }

    /**
     * A voucher the issuing side signed, with the key it was fetched beside, as the router carries both.
     * The voucher alone names no row: two results of one owner in one operation carry the same one.
     */
    private record Issued(String id, String voucher) {}

    /** The vouchers the issuing side signs for one application's results, each with its result's id. */
    @SuppressWarnings("unchecked")
    private static List<Issued> vouchers(int applicationId) {
        var result = issuing.execute(no.sikt.graphitron.generated.issuing.Graphitron
            .newOwnedExecutionInput(Sources.issuing(CLAIMS, issuingPool))
            .query("{ applications { applicationId results { id internalGraphitronVoucher } } }").build());
        assertThat(result.getErrors()).isEmpty();
        var applications = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("applications");
        return applications.stream()
            .filter(a -> ((Integer) a.get("applicationId")) == applicationId)
            .flatMap(a -> ((List<Map<String, Object>>) a.get("results")).stream())
            .map(r -> new Issued((String) r.get("id"), (String) r.get("internalGraphitronVoucher")))
            .toList();
    }

    /** A voucher the accepting side's own codec signs with the shared key, for the checks a router cannot reach. */
    private static String forge(String typeName, String scope, Instant expires, Map<String, ?> vouchedFor) {
        return VoucherCodec.issuer(acceptingKeys, UUID.randomUUID(), scope, expires)
            .sign(typeName, vouchedFor);
    }

    /** The representation the router sends for an issued voucher: the key it was fetched beside, and it. */
    private static Map<String, Object> voucherRep(Issued issued) {
        return voucherRep(issued.id(), issued.voucher());
    }

    private static Map<String, Object> voucherRep(String id, String voucher) {
        return Map.of("__typename", "VgsResultat", "id", id, "internalGraphitronVoucher", voucher);
    }

    private static List<Map<String, Object>> representations(List<Issued> vouchers) {
        return vouchers.stream().map(VoucherAcceptExecutionTest::voucherRep).toList();
    }

    private static ExecutionResult present(String query, List<Map<String, Object>> representations) {
        return accepting.execute(Graphitron.newOwnedExecutionInput(acceptingSource())
            .query(query)
            .variables(Map.of("representations", representations))
            .build());
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> entities(ExecutionResult result) {
        assertThat(result.getErrors()).isEmpty();
        return (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("_entities");
    }

    @SuppressWarnings("unchecked")
    private static List<String> subjects(Map<String, Object> entity) {
        return ((List<Map<String, Object>>) entity.get("details")).stream()
            .map(d -> (String) d.get("subject")).sorted().toList();
    }

    @Test
    void aValidVoucherExposesTheEntityAndTheDetailsItsSelectNests() {
        var found = new ArrayList<>(entities(present(ENTITIES, representations(vouchers(1)))));
        found.sort(Comparator.comparing(e -> (String) e.get("id")));
        assertThat(found).extracting(e -> e.get("id"), e -> e.get("grade"))
            .containsExactly(tuple("1", 5), tuple("2", 4));
        assertThat(subjects(found.get(0))).containsExactly("math", "norwegian");
        assertThat(subjects(found.get(1))).containsExactly("english");
    }

    @Test
    void anOwnersVouchersShareOneLeaseForAKeyCarryingTheOwnerReleasedAtTheEnd() {
        entities(present(ENTITIES, representations(vouchers(1))));
        assertThat(LEASED).singleElement().isEqualTo(owners("olivia"));
        assertThat(RELEASED).containsExactlyElementsOf(LEASED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aChildServiceReadsOnTheConnectionTheVouchedEntityHandsDown() {
        var found = new ArrayList<>(entities(present(ENTITIES.replace("details {", "servicedDetails { subject } details {"),
            representations(vouchers(1)))));
        found.sort(Comparator.comparing(e -> (String) e.get("id")));
        assertThat(found).extracting(e -> ((List<Map<String, Object>>) e.get("servicedDetails")).stream()
                .map(d -> d.get("subject")).toList())
            .containsExactly(List.of("math", "norwegian"), List.of("english"));
        assertThat(LEASED).singleElement().isEqualTo(owners("olivia"));
        assertThat(RELEASED).containsExactlyElementsOf(LEASED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aChildServiceBelowTwoOwnersEntitiesReadsOnTheOneLease_inOneBatch() {
        var both = new ArrayList<>(vouchers(1));
        both.addAll(vouchers(2));
        VouchedResultService.BATCHES.clear();
        var found = new ArrayList<>(entities(present(ENTITIES.replace("details {", "servicedDetails { subject } details {"),
            representations(both))));
        found.sort(Comparator.comparing(e -> (String) e.get("id")));
        assertThat(found).extracting(e -> ((List<Map<String, Object>>) e.get("servicedDetails")).stream()
                .map(d -> d.get("subject")).toList())
            .containsExactly(List.of("math", "norwegian"), List.of("english"), List.of("math"));
        assertThat(VouchedResultService.BATCHES).as("every admitted owner's results in one call")
            .containsExactly(java.util.Set.of(1, 2, 3));
        assertThat(LEASED).singleElement().isEqualTo(owners("olivia", "peter"));
        assertThat(RELEASED).containsExactlyElementsOf(LEASED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aSplitQueryBelowTwoOwnersEntitiesReadsOnTheOneLease() {
        var both = new ArrayList<>(vouchers(1));
        both.addAll(vouchers(2));
        var found = new ArrayList<>(entities(present(ENTITIES.replace("details {", "splitDetails { subject } details {"),
            representations(both))));
        found.sort(Comparator.comparing(e -> (String) e.get("id")));
        assertThat(found).extracting(e -> ((List<Map<String, Object>>) e.get("splitDetails")).stream()
                .map(d -> d.get("subject")).sorted().toList())
            .containsExactly(List.of("math", "norwegian"), List.of("english"), List.of("math"));
        assertThat(LEASED).singleElement().isEqualTo(owners("olivia", "peter"));
        assertThat(RELEASED).containsExactlyElementsOf(LEASED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aSplitQueryAndAPolymorphicChildReadOnTheConnectionTheVouchedEntityHandsDown() {
        var found = new ArrayList<>(entities(present(
            ENTITIES.replace("details {", "splitDetails { subject } items { subject } details {"),
            representations(vouchers(1)))));
        found.sort(Comparator.comparing(e -> (String) e.get("id")));
        java.util.function.Function<Object, List<Object>> subjectsOf = list -> ((List<Map<String, Object>>) list)
            .stream().map(d -> d.get("subject")).sorted().map(Object.class::cast).toList();
        assertThat(found).extracting(e -> subjectsOf.apply(e.get("splitDetails")))
            .containsExactly(List.of("math", "norwegian"), List.of("english"));
        assertThat(found).extracting(e -> subjectsOf.apply(e.get("items")))
            .containsExactly(List.of("late", "math", "norwegian"), List.of("english"));
        assertThat(LEASED).singleElement().isEqualTo(owners("olivia"));
        assertThat(RELEASED).containsExactlyElementsOf(LEASED);
    }

    /** The {@code totalCount} of the connection {@code field} names on {@code entity}. */
    @SuppressWarnings("unchecked")
    private static Object totalCount(Map<String, Object> entity, String field) {
        return ((Map<String, Object>) entity.get(field)).get("totalCount");
    }

    /** The subjects of the page the connection {@code field} names on {@code entity}, sorted. */
    @SuppressWarnings("unchecked")
    private static List<Object> pageSubjects(Map<String, Object> entity, String field) {
        return ((List<Map<String, Object>>) ((Map<String, Object>) entity.get(field)).get("nodes")).stream()
            .map(d -> d.get("subject")).sorted().map(Object.class::cast).toList();
    }

    /**
     * A connection below the vouched entity pages and counts on the lease the entity was read on: each
     * count is every row the policies admit under the result, where the request's own connection, which
     * the policies admit nothing on, would count none. A table connection and a connection over the
     * interface both.
     */
    @Test
    void aConnectionBelowTheVouchedEntityPagesAndCountsOnTheConnectionTheEntityHandsDown() {
        var found = new ArrayList<>(entities(present(ENTITIES.replace("details {",
                "detailsPage { totalCount nodes { subject } } itemsPage { totalCount nodes { subject } } details {"),
            representations(vouchers(1)))));
        found.sort(Comparator.comparing(e -> (String) e.get("id")));
        assertThat(found).extracting(e -> totalCount(e, "detailsPage"), e -> pageSubjects(e, "detailsPage"))
            .containsExactly(tuple(2, List.of("math", "norwegian")), tuple(1, List.of("english")));
        assertThat(found).extracting(e -> totalCount(e, "itemsPage"), e -> pageSubjects(e, "itemsPage"))
            .containsExactly(tuple(3, List.of("late", "math", "norwegian")), tuple(1, List.of("english")));
        assertThat(LEASED).singleElement().isEqualTo(owners("olivia"));
        assertThat(RELEASED).containsExactlyElementsOf(LEASED);
    }

    /**
     * Connections below two owners' entities count on the one lease the operation takes for both, a
     * selection of the count alone included, which runs the count without the page.
     */
    @Test
    void connectionsBelowTwoOwnersEntitiesCountOnTheOneLease() {
        var both = new ArrayList<>(vouchers(1));
        both.addAll(vouchers(2));
        var found = new ArrayList<>(entities(present("""
                query ($representations: [_Any!]!) {
                  _entities(representations: $representations) {
                    ... on VgsResultat { id detailsPage { totalCount } itemsPage { totalCount } }
                  }
                }""", representations(both))));
        found.sort(Comparator.comparing(e -> (String) e.get("id")));
        assertThat(found).extracting(e -> e.get("id"), e -> totalCount(e, "detailsPage"), e -> totalCount(e, "itemsPage"))
            .containsExactly(tuple("1", 2, 3), tuple("2", 1, 1), tuple("3", 1, 2));
        assertThat(LEASED).singleElement().isEqualTo(owners("olivia", "peter"));
        assertThat(RELEASED).containsExactlyElementsOf(LEASED);
    }

    /**
     * A connection outside the vouched subtree, a root's, pages and counts on the request's own
     * connection, where the policies admit nothing, beside the vouched entities' connections in the
     * same request counting on their lease.
     */
    @Test
    @SuppressWarnings("unchecked")
    void aConnectionOutsideTheVouchedSubtreeCountsOnTheRequestsOwnConnection() {
        var result = present("""
                query ($representations: [_Any!]!) {
                  resultsPage { totalCount nodes { id } }
                  _entities(representations: $representations) {
                    ... on VgsResultat { id detailsPage { totalCount } }
                  }
                }""", representations(vouchers(1)));
        assertThat(result.getErrors()).isEmpty();
        var data = (Map<String, Object>) result.getData();
        var page = (Map<String, Object>) data.get("resultsPage");
        assertThat(page.get("totalCount")).isEqualTo(0);
        assertThat((List<?>) page.get("nodes")).isEmpty();
        var found = new ArrayList<>((List<Map<String, Object>>) data.get("_entities"));
        found.sort(Comparator.comparing(e -> (String) e.get("id")));
        assertThat(found).extracting(e -> totalCount(e, "detailsPage")).containsExactly(2, 1);
        assertThat(LEASED).containsExactlyInAnyOrder(owners("olivia"), ConnectionKey.defaultSource());
        assertThat(RELEASED).containsExactlyInAnyOrderElementsOf(LEASED);
    }

    /**
     * A root handed no key reads what it read before the walk read the handed-down key: the key with
     * no parts, the request's own, on one lease. The policies admit no row there, so nothing below it runs.
     */
    @Test
    @SuppressWarnings("unchecked")
    void aRootHandedNoKeyReadsOnTheKeyWithNoParts() {
        var result = accepting.execute(Graphitron.newOwnedExecutionInput(acceptingSource())
            .query("{ results { id splitDetails { subject } items { subject } } }").build());
        assertThat(result.getErrors()).isEmpty();
        assertThat((List<?>) ((Map<String, Object>) result.getData()).get("results")).isEmpty();
        assertThat(LEASED).containsExactly(ConnectionKey.defaultSource());
        assertThat(RELEASED).containsExactlyElementsOf(LEASED);
    }

    @Test
    void aReadOutsideTheVouchedSubtreeIsAdmittedNothing() {
        var result = present(ENTITIES.replace("_entities(", "results { id } _entities("),
            representations(vouchers(1)));
        assertThat(result.getErrors()).isEmpty();
        @SuppressWarnings("unchecked")
        var data = (Map<String, Object>) result.getData();
        assertThat((List<?>) data.get("results")).isEmpty();
        assertThat((List<?>) data.get("_entities")).hasSize(2);
        assertThat(LEASED).extracting(key -> key instanceof ConnectionKey.Own).containsExactlyInAnyOrder(false, true);
    }

    @Test
    void aRepresentationWithNoVoucherAnswersANullEntityAndTakesNoConnection() {
        var found = entities(present(ENTITIES, List.of(Map.of("__typename", "VgsResultat", "id", "1"))));
        assertThat(found).containsExactly((Map<String, Object>) null);
        assertThat(LEASED).isEmpty();
    }

    @Test
    void aRepresentationWithNoVoucherBesideVouchersAnswersNull_gainingNothingFromTheSet() {
        var representations = new ArrayList<>(representations(vouchers(1)));
        representations.add(Map.of("__typename", "VgsResultat", "id", "1"));
        var found = entities(present(ENTITIES, representations));
        assertThat(found).hasSize(3);
        assertThat(found.get(2)).as("olivia's result, by its key alone").isNull();
        assertThat(found.subList(0, 2)).extracting(e -> e.get("id")).containsExactlyInAnyOrder("1", "2");
        assertThat(LEASED).containsExactly(owners("olivia"));
    }

    @Test
    void representationsForTwoOwnersInOneLookupResolveEveryEntityOfBoth_onOneLeaseAcquiredOnce() {
        var mixed = new ArrayList<>(vouchers(1));
        mixed.addAll(vouchers(2));
        var found = entities(present(ENTITIES, representations(mixed)));
        assertThat(found).extracting(e -> e.get("id")).containsExactlyInAnyOrder("1", "2", "3");
        assertThat(LEASED).singleElement().isEqualTo(owners("olivia", "peter"));
        assertThat(RELEASED).containsExactlyElementsOf(LEASED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pastTheCap_aThirdOwnersRepresentationsEachFailAtTheirOwnIndex_namingNoValue_andTakeNoConnection() {
        var capped = Graphitron.runtime(SQLDialect.POSTGRES, acceptingKeys)
            .withVouchedValueLimit(env -> 2)
            .newGraphQL(Graphitron.buildSchema(b -> {}))
            .build();
        var later = Instant.now().plus(Duration.ofMinutes(5));
        var olivia = vouchers(1);
        var quinn = voucherRep("5", forge("VgsResultat", SCOPE, later, Map.of("eierId", "quinn")));
        // olivia, peter, quinn, olivia, quinn: the cap of two admits olivia and peter, the first two in order.
        var representations = new ArrayList<Map<String, Object>>();
        representations.add(voucherRep(olivia.get(0)));
        representations.addAll(representations(vouchers(2)));
        representations.add(quinn);
        representations.add(voucherRep(olivia.get(1)));
        representations.add(quinn);
        var result = capped.execute(Graphitron.newOwnedExecutionInput(acceptingSource())
            .query(ENTITIES)
            .variables(Map.of("representations", representations))
            .build());
        var found = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("_entities");
        assertThat(found).hasSize(5);
        assertThat(found.get(2)).isNull();
        assertThat(found.get(4)).isNull();
        assertThat(List.of(found.get(0), found.get(1), found.get(3))).extracting(e -> e.get("id"))
            .containsExactlyInAnyOrder("1", "2", "3");
        assertThat(result.getErrors()).hasSize(2).allSatisfy(error -> {
            assertThat(error.getMessage()).isEqualTo(no.sikt.graphitron.emit.VoucherRuntime.LIMIT_MESSAGE)
                .doesNotContain("olivia").doesNotContain("peter").doesNotContain("quinn");
            assertThat(error.getPath()).first().isEqualTo("_entities");
        });
        assertThat(result.getErrors()).extracting(error -> error.getPath().get(1)).containsExactly(2, 4);
        assertThat(LEASED).as("the admitted owners' one lease, no other").singleElement()
            .isEqualTo(owners("olivia", "peter"));
        assertThat(RELEASED).containsExactlyElementsOf(LEASED);
    }

    @Test
    void aTamperedVoucherAmongPlainAndValidOnesRejectsTheRequestBeforeAnyConnectionIsTaken() {
        var good = vouchers(1);
        var tampered = good.get(0).voucher().substring(0, good.get(0).voucher().length() - 4) + "AAAA";
        var representations = new ArrayList<Map<String, Object>>();
        representations.add(Map.of("__typename", "VgsResultat", "id", "4"));
        representations.add(voucherRep(good.get(1)));
        representations.add(voucherRep("1", tampered));
        assertThatThrownBy(() -> present(ENTITIES, representations))
            .isInstanceOfSatisfying(VoucherRejectedException.class,
                e -> assertThat(e.reason()).isEqualTo(VoucherRejectedException.Reason.SIGNATURE))
            .hasMessageNotContaining(tampered);
        assertThat(LEASED).isEmpty();
    }

    @Test
    void everyFailedCheckRejectsTheRequestAndTakesNoConnection() {
        var now = Instant.now();
        var owner = Map.of("eierId", "olivia");
        var cases = Map.of(
            VoucherRejectedException.Reason.EXPIRED,
            forge("VgsResultat", SCOPE, now.minus(Duration.ofMinutes(5)), owner),
            VoucherRejectedException.Reason.SCOPE,
            forge("VgsResultat", "another-scope", now.plus(Duration.ofMinutes(5)), owner),
            VoucherRejectedException.Reason.SIGNATURE,
            forge("Detail", SCOPE, now.plus(Duration.ofMinutes(5)), owner),
            VoucherRejectedException.Reason.VOUCHED_FOR,
            forge("VgsResultat", SCOPE, now.plus(Duration.ofMinutes(5)), Map.of("owner", "olivia")),
            VoucherRejectedException.Reason.MALFORMED, "not a voucher");
        cases.forEach((reason, voucher) -> {
            LEASED.clear();
            assertThatThrownBy(() -> present(ENTITIES, List.of(voucherRep("1", voucher),
                    Map.of("__typename", "VgsResultat", "id", "4"))))
                .as(reason.name())
                .isInstanceOfSatisfying(VoucherRejectedException.class, e -> assertThat(e.reason()).isEqualTo(reason));
            assertThat(LEASED).as(reason.name()).isEmpty();
        });
    }

    private static final String REPORT_SCOPE = "vgs-rapporter";
    private static final String REPORTS = """
        query ($representations: [_Any!]!) {
          _entities(representations: $representations) {
            ... on VgsRapport { id title entries { line } }
          }
        }""";

    /** A report voucher for {@code owner}, signed with the shared key. */
    private static String reportVoucher(String owner) {
        return forge("VgsRapport", REPORT_SCOPE, Instant.now().plus(Duration.ofMinutes(5)), Map.of("eierId", owner));
    }

    /** A report representation, the key and the voucher its entries require; a null voucher is left out. */
    private static Map<String, Object> reportRep(String id, Object voucher) {
        var rep = new java.util.LinkedHashMap<String, Object>();
        rep.put("__typename", "VgsRapport");
        rep.put("id", id);
        if (voucher != null) {
            rep.put("internalGraphitronVoucher", voucher);
        }
        return rep;
    }

    /** The lines of the entries {@code entity} answered, or {@code null} where it answered none. */
    @SuppressWarnings("unchecked")
    private static List<Object> lines(Map<String, Object> entity) {
        var entries = (List<Map<String, Object>>) entity.get("entries");
        return entries == null ? null : entries.stream().map(e -> e.get("line")).toList();
    }

    @Test
    void aFieldMarkerReadsTheRowAndItsUnmarkedFieldsOnTheCallersOwnConnection_andTheMarkedFieldOnTheVouchedKey() {
        var found = entities(present(REPORTS, List.of(reportRep("1", reportVoucher("olivia")),
            reportRep("2", reportVoucher("peter")), reportRep("3", reportVoucher("olivia")))));
        assertThat(found).extracting(e -> e.get("id"), e -> e.get("title"), VoucherAcceptExecutionTest::lines)
            .containsExactly(
                tuple("1", "spring", List.of("passed math", "passed english")),
                tuple("2", "autumn", List.of("passed art")),
                tuple("3", "summer", List.of("passed history")));
        assertThat(LEASED).as("the rows on the caller's own connection, every report's entries on one vouched key")
            .containsExactlyInAnyOrder(ConnectionKey.defaultSource(), reportOwners("olivia", "peter"));
        assertThat(RELEASED).containsExactlyInAnyOrderElementsOf(LEASED);
    }

    @Test
    void withoutAVoucherTheMarkedFieldAnswersNull_theRowStillRead_andNoVouchedConnectionIsTaken() {
        var withNull = new java.util.HashMap<String, Object>(reportRep("2", null));
        withNull.put("internalGraphitronVoucher", null);
        var found = entities(present(REPORTS, List.of(reportRep("1", null), withNull)));
        assertThat(found).extracting(e -> e.get("id"), e -> e.get("title"), VoucherAcceptExecutionTest::lines)
            .containsExactly(tuple("1", "spring", null), tuple("2", "autumn", null));
        assertThat(LEASED).containsExactly(ConnectionKey.defaultSource());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aReportReachedFromARootCarriesNoVoucher_itsMarkedFieldAnswersNull() {
        var result = accepting.execute(Graphitron.newOwnedExecutionInput(acceptingSource())
            .query("{ reports { id entries { line } } }").build());
        assertThat(result.getErrors()).isEmpty();
        var reports = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("reports");
        assertThat(reports).hasSize(3).allSatisfy(r -> assertThat(r.get("entries")).isNull());
        assertThat(LEASED).containsExactly(ConnectionKey.defaultSource());
    }

    @Test
    void aTamperedVoucherOnTheMarkedFieldRejectsTheRequest_andNoVouchedConnectionIsTaken() {
        var good = reportVoucher("olivia");
        var tampered = good.substring(0, good.length() - 4) + "AAAA";
        assertThatThrownBy(() -> present(REPORTS, List.of(reportRep("1", good), reportRep("3", tampered))))
            .isInstanceOfSatisfying(VoucherRejectedException.class,
                e -> assertThat(e.reason()).isEqualTo(VoucherRejectedException.Reason.SIGNATURE))
            .hasMessageNotContaining(tampered);
        assertThat(LEASED).as("the rows were read on the caller's own connection, and nothing vouched")
            .allMatch(key -> key instanceof ConnectionKey.Own);
    }

    @Test
    @SuppressWarnings("unchecked")
    void oneFetchHoldingATypeMarkedAndAFieldMarkedEntityAnswersBoth_theFieldStartingTheNextVouchedSet() {
        var representations = new ArrayList<Map<String, Object>>(representations(vouchers(1)));
        representations.add(reportRep("2", reportVoucher("peter")));
        var found = entities(present("""
                query ($representations: [_Any!]!) {
                  _entities(representations: $representations) {
                    ... on VgsResultat { id grade details { subject } }
                    ... on VgsRapport { id title entries { line } }
                  }
                }""", representations));
        assertThat(found).hasSize(3);
        assertThat(found.subList(0, 2)).extracting(e -> e.get("id"), e -> e.get("grade"))
            .containsExactlyInAnyOrder(tuple("1", 5), tuple("2", 4));
        assertThat(found.get(2)).extracting(e -> e.get("title"), VoucherAcceptExecutionTest::lines)
            .containsExactly("autumn", List.of("passed art"));
        assertThat(LEASED).as("the type marker's set, the report's row on the caller's own, the field's next set")
            .containsExactlyInAnyOrder(owners("olivia"), ConnectionKey.defaultSource(), reportOwners("peter"));
        assertThat(RELEASED).containsExactlyInAnyOrderElementsOf(LEASED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aReportVoucherPastTheCapFailsItsMarkedFieldAlone_namingNoValue() {
        var capped = Graphitron.runtime(SQLDialect.POSTGRES, acceptingKeys)
            .withVouchedValueLimit(env -> 1)
            .newGraphQL(Graphitron.buildSchema(b -> {}))
            .build();
        var result = capped.execute(Graphitron.newOwnedExecutionInput(acceptingSource())
            .query(REPORTS)
            .variables(Map.of("representations", List.of(reportRep("1", reportVoucher("olivia")),
                reportRep("2", reportVoucher("peter")))))
            .build());
        var found = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("_entities");
        assertThat(found).extracting(e -> e.get("title"), VoucherAcceptExecutionTest::lines)
            .containsExactly(tuple("spring", List.of("passed math", "passed english")), tuple("autumn", null));
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getMessage()).isEqualTo(no.sikt.graphitron.emit.VoucherRuntime.LIMIT_MESSAGE)
                .doesNotContain("peter");
            assertThat(error.getPath()).isEqualTo(List.of("_entities", 1, "entries"));
        });
        assertThat(LEASED).containsExactlyInAnyOrder(ConnectionKey.defaultSource(), reportOwners("olivia"));
    }
    private static final String REPORT_PAGES = """
        query ($representations: [_Any!]!) {
          _entities(representations: $representations) {
            ... on VgsRapport { id entriesPage(first: 10) { totalCount nodes { __typename line } } }
          }
        }""";

    /** The type and line of each entry on {@code entity}'s entries page, or {@code null} where it answered none. */
    @SuppressWarnings("unchecked")
    private static List<String> pageEntries(Map<String, Object> entity) {
        var page = (Map<String, Object>) entity.get("entriesPage");
        return page == null ? null : ((List<Map<String, Object>>) page.get("nodes")).stream()
            .map(n -> n.get("__typename") + " " + n.get("line")).toList();
    }

    @Test
    void aRoutedPageOverDiscriminatedEntriesReadsEachReportsEntriesOnTheVouchedKey_inOneKeyedPage() {
        var found = entities(present(REPORT_PAGES, List.of(reportRep("1", reportVoucher("olivia")),
            reportRep("2", reportVoucher("peter")), reportRep("3", reportVoucher("olivia")))));
        assertThat(found).extracting(e -> e.get("id"), VoucherAcceptExecutionTest::pageEntries)
            .containsExactly(
                tuple("1", List.of("OliviasOppforing passed math", "OliviasOppforing passed english")),
                tuple("2", List.of("PetersOppforing passed art")),
                tuple("3", List.of("OliviasOppforing passed history")));
        assertThat(found).extracting(e -> totalCount(e, "entriesPage")).containsExactly(2, 1, 1);
        assertThat(LEASED).as("the rows on the caller's own connection, every report's page on one vouched key")
            .containsExactlyInAnyOrder(ConnectionKey.defaultSource(), reportOwners("olivia", "peter"));
        assertThat(RELEASED).containsExactlyInAnyOrderElementsOf(LEASED);
        assertThat(entryStatements()).as("every report's page in one keyed statement, and their counts in one more")
            .hasSize(2)
            .satisfiesExactly(page -> assertThat(page).contains("cross join lateral"),
                count -> assertThat(count).contains("count(*)"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void twoVouchedSetsPageTheirReportsEntriesEachOnItsOwnKey_oneStatementEach() {
        var result = accepting.execute(Graphitron.newOwnedExecutionInput(acceptingSource())
            .query("""
                query ($first: [_Any!]!, $second: [_Any!]!) {
                  first: _entities(representations: $first) { ... on VgsRapport { id entriesPage { nodes { __typename line } } } }
                  second: _entities(representations: $second) { ... on VgsRapport { id entriesPage { nodes { __typename line } } } }
                }""")
            .variables(Map.of("first", List.of(reportRep("1", reportVoucher("olivia")), reportRep("3", reportVoucher("olivia"))),
                "second", List.of(reportRep("2", reportVoucher("peter")))))
            .build());
        assertThat(result.getErrors()).isEmpty();
        var data = (Map<String, List<Map<String, Object>>>) result.getData();
        assertThat(data.get("first")).extracting(VoucherAcceptExecutionTest::pageEntries).containsExactly(
            List.of("OliviasOppforing passed math", "OliviasOppforing passed english"),
            List.of("OliviasOppforing passed history"));
        assertThat(data.get("second")).extracting(VoucherAcceptExecutionTest::pageEntries)
            .containsExactly(List.of("PetersOppforing passed art"));
        assertThat(LEASED).as("the rows on the caller's own, and each set's page on its own key")
            .containsExactlyInAnyOrder(ConnectionKey.defaultSource(), reportOwners("olivia"), reportOwners("peter"));
        assertThat(RELEASED).containsExactlyInAnyOrderElementsOf(LEASED);
        assertThat(entryStatements()).as("one keyed statement for each set's batch").hasSize(2);
    }

    @Test
    void withoutAVoucherTheRoutedPageAnswersNull_andNeitherAVouchedConnectionNorAnEntryStatementIsTaken() {
        var found = entities(present(REPORT_PAGES, List.of(reportRep("1", null), reportRep("2", null))));
        assertThat(found).extracting(e -> e.get("id"), VoucherAcceptExecutionTest::pageEntries)
            .containsExactly(tuple("1", null), tuple("2", null));
        assertThat(LEASED).containsExactly(ConnectionKey.defaultSource());
        assertThat(entryStatements()).isEmpty();
    }

    /** A runtime whose every vouched-for set admits {@code cap} values. */
    private static graphql.GraphQL cappedAt(int cap) {
        return Graphitron.runtime(SQLDialect.POSTGRES, acceptingKeys)
            .withVouchedValueLimit(env -> cap)
            .newGraphQL(Graphitron.buildSchema(b -> {}))
            .build();
    }

    @Test
    @SuppressWarnings("unchecked")
    void twoAliasedLookupsAreTwoVouchedSets_eachCappedOnItsOwn() {
        var result = cappedAt(1).execute(Graphitron.newOwnedExecutionInput(acceptingSource())
            .query("""
                query ($first: [_Any!]!, $second: [_Any!]!) {
                  first: _entities(representations: $first) { ... on VgsResultat { id grade } }
                  second: _entities(representations: $second) { ... on VgsResultat { id grade } }
                }""")
            .variables(Map.of("first", representations(vouchers(1)), "second", representations(vouchers(2))))
            .build());
        assertThat(result.getErrors()).as("each set holds one owner, within its cap of one").isEmpty();
        var data = (Map<String, List<Map<String, Object>>>) result.getData();
        assertThat(data.get("first")).extracting(e -> e.get("id")).containsExactlyInAnyOrder("1", "2");
        assertThat(data.get("second")).extracting(e -> e.get("id")).containsExactly("3");
        assertThat(LEASED).as("two connection keys side by side, neither seeing the other")
            .containsExactlyInAnyOrder(owners("olivia"), owners("peter"));
        assertThat(RELEASED).containsExactlyInAnyOrderElementsOf(LEASED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void twoAliasedLookupsOfFieldMarkedEntitiesAreTwoVouchedSets_eachCappedOnItsOwn() {
        var result = cappedAt(1).execute(Graphitron.newOwnedExecutionInput(acceptingSource())
            .query("""
                query ($first: [_Any!]!, $second: [_Any!]!) {
                  first: _entities(representations: $first) { ... on VgsRapport { id entries { line } } }
                  second: _entities(representations: $second) { ... on VgsRapport { id entries { line } } }
                }""")
            .variables(Map.of("first", List.of(reportRep("1", reportVoucher("olivia"))),
                "second", List.of(reportRep("2", reportVoucher("peter")))))
            .build());
        assertThat(result.getErrors()).as("the marked fields of each alias admit into a set of their own").isEmpty();
        var data = (Map<String, List<Map<String, Object>>>) result.getData();
        assertThat(data.get("first")).extracting(VoucherAcceptExecutionTest::lines)
            .containsExactly(List.of("passed math", "passed english"));
        assertThat(data.get("second")).extracting(VoucherAcceptExecutionTest::lines)
            .containsExactly(List.of("passed art"));
        assertThat(LEASED).as("the rows on the caller's own, and two vouched keys side by side")
            .containsExactlyInAnyOrder(ConnectionKey.defaultSource(), reportOwners("olivia"), reportOwners("peter"));
        assertThat(RELEASED).containsExactlyInAnyOrderElementsOf(LEASED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aTypeMarkedAndAFieldMarkedEntityInOneFetchAreTwoVouchedSets_eachCappedOnItsOwn() {
        var representations = new ArrayList<Map<String, Object>>(representations(vouchers(1)));
        representations.add(reportRep("2", reportVoucher("peter")));
        var result = cappedAt(1).execute(Graphitron.newOwnedExecutionInput(acceptingSource())
            .query("""
                query ($representations: [_Any!]!) {
                  _entities(representations: $representations) {
                    ... on VgsResultat { id grade }
                    ... on VgsRapport { id title entries { line } }
                  }
                }""")
            .variables(Map.of("representations", representations))
            .build());
        assertThat(result.getErrors()).as("each set holds one owner, within its cap of one").isEmpty();
        var found = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("_entities");
        assertThat(found).hasSize(3);
        assertThat(found.get(2)).extracting(e -> e.get("title"), VoucherAcceptExecutionTest::lines)
            .containsExactly("autumn", List.of("passed art"));
        assertThat(LEASED).containsExactlyInAnyOrder(owners("olivia"), ConnectionKey.defaultSource(), reportOwners("peter"));
    }
    @Test
    @SuppressWarnings("unchecked")
    void belowAMarkedField_aSplitChildAndACountedPageReadOnTheKeyTheFieldsBatchReadOn() {
        var found = entities(present("""
                query ($representations: [_Any!]!) {
                  _entities(representations: $representations) {
                    ... on VgsRapport {
                      id
                      entries { line sameReport { line } sameReportPage { totalCount nodes { line } } }
                    }
                  }
                }""", List.of(reportRep("1", reportVoucher("olivia")))));
        var entries = (List<Map<String, Object>>) found.get(0).get("entries");
        assertThat(entries).hasSize(2).allSatisfy(entry -> {
            assertThat(((List<Map<String, Object>>) entry.get("sameReport"))).extracting(l -> l.get("line"))
                .containsExactlyInAnyOrder("passed math", "passed english");
            var page = (Map<String, Object>) entry.get("sameReportPage");
            assertThat(page.get("totalCount")).isEqualTo(2);
            assertThat(((List<Map<String, Object>>) page.get("nodes"))).extracting(l -> l.get("line"))
                .containsExactlyInAnyOrder("passed math", "passed english");
        });
        assertThat(LEASED).as("the report's row on the caller's own, every producer below it on the field's key")
            .containsExactlyInAnyOrder(ConnectionKey.defaultSource(), reportOwners("olivia"));
        assertThat(RELEASED).containsExactlyInAnyOrderElementsOf(LEASED);
    }
    /** The voucher the issuing side's _entities answers for a report, as the router fetches it beside the key. */
    @SuppressWarnings("unchecked")
    private static String issuedReportVoucher(String id) {
        var result = issuing.execute(no.sikt.graphitron.generated.issuing.Graphitron
            .newOwnedExecutionInput(Sources.issuing(CLAIMS, issuingPool))
            .query("""
                query ($representations: [_Any!]!) {
                  _entities(representations: $representations) { ... on VgsRapport { internalGraphitronVoucher } }
                }""")
            .variables(Map.of("representations", List.of(Map.of("__typename", "VgsRapport", "id", id))))
            .build());
        assertThat(result.getErrors()).isEmpty();
        var found = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("_entities");
        return (String) found.get(0).get("internalGraphitronVoucher");
    }

    @Test
    void aReportVoucherTheIssuingSideAnswered_opensThatOwnersEntries() {
        var found = entities(present(REPORTS, List.of(reportRep("1", issuedReportVoucher("1")),
            reportRep("2", issuedReportVoucher("2")))));
        assertThat(found).extracting(e -> e.get("title"), VoucherAcceptExecutionTest::lines)
            .containsExactly(tuple("spring", List.of("passed math", "passed english")),
                tuple("autumn", List.of("passed art")));
        assertThat(LEASED).containsExactlyInAnyOrder(ConnectionKey.defaultSource(), reportOwners("olivia", "peter"));
    }

    // --- a second accepting type, of another shape -----------------------------------------------------

    private static final String APPLICANT_SCOPE = "sokere";
    private static final String RESULTS_AND_APPLICANTS = """
        query ($representations: [_Any!]!) {
          _entities(representations: $representations) {
            ... on VgsResultat { id grade }
            ... on Soker { sokerId name }
          }
        }""";

    /** An applicant representation: its key, and a voucher for its own id signed with the shared key. */
    private static Map<String, Object> applicantRep(int sokerId) {
        return applicantRep(sokerId, forge("Soker", APPLICANT_SCOPE, Instant.now().plus(Duration.ofMinutes(5)),
            Map.of("sokerId", sokerId)));
    }

    private static Map<String, Object> applicantRep(int sokerId, String voucher) {
        return Map.of("__typename", "Soker", "sokerId", sokerId, "internalGraphitronVoucher", voucher);
    }

    @Test
    void oneFetchPresentingVouchersForTwoAcceptingTypesReadsTwoLeases_eachKeyItsTypesArmWithOnlyItsValues() {
        var representations = new ArrayList<Map<String, Object>>(representations(vouchers(1)));
        representations.add(applicantRep(2));
        representations.add(applicantRep(1));
        var found = entities(present(RESULTS_AND_APPLICANTS, representations));
        assertThat(found).hasSize(4);
        assertThat(found.subList(0, 2)).extracting(e -> e.get("id")).containsExactly("1", "2");
        assertThat(found.subList(2, 4)).extracting(e -> e.get("name")).containsExactly("peter", "olivia");
        assertThat(LEASED).as("one lease per accepting type, each key carrying its own type's values alone")
            .containsExactlyInAnyOrder(owners("olivia"), applicants(2, 1));
        assertThat(RELEASED).containsExactlyInAnyOrderElementsOf(LEASED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void eachAcceptingTypesSetIsCappedOnItsOwn() {
        var capped = Graphitron.runtime(SQLDialect.POSTGRES, acceptingKeys)
            .withVouchedValueLimit(env -> 1)
            .newGraphQL(Graphitron.buildSchema(b -> {}))
            .build();
        var representations = new ArrayList<Map<String, Object>>();
        representations.add(voucherRep(vouchers(1).get(0)));
        representations.add(applicantRep(1));
        representations.add(applicantRep(2));
        representations.add(voucherRep(vouchers(2).get(0)));
        var result = capped.execute(Graphitron.newOwnedExecutionInput(acceptingSource())
            .query(RESULTS_AND_APPLICANTS)
            .variables(Map.of("representations", representations))
            .build());
        var found = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("_entities");
        assertThat(found.get(0)).as("a result under a cap of one").isNotNull();
        assertThat(found.get(1)).as("an applicant beside it, in a set of its own").isNotNull();
        assertThat(found.get(2)).isNull();
        assertThat(found.get(3)).isNull();
        assertThat(result.getErrors()).extracting(error -> error.getPath().get(1)).containsExactly(2, 3);
        assertThat(LEASED).containsExactlyInAnyOrder(owners("olivia"), applicants(1));
    }

    @Test
    void aConnectionMountedForOneAcceptingTypesValuesAdmitsNothingOfTheOthers() throws Exception {
        var applicantLease = acceptingSource().acquire(applicants(1));
        try {
            var dsl = DSL.using(applicantLease.connection(), SQLDialect.POSTGRES);
            assertThat(dsl.fetch("select applicant_id from vouched_applicant").getValues(0, Integer.class))
                .containsExactly(1);
            assertThat(dsl.fetchCount(DSL.table("vouched_result"))).as("no owner was vouched for").isZero();
        } finally {
            applicantLease.release();
        }
        var resultLease = acceptingSource().acquire(owners("olivia"));
        try {
            var dsl = DSL.using(resultLease.connection(), SQLDialect.POSTGRES);
            assertThat(dsl.fetchCount(DSL.table("vouched_result"))).isPositive();
            assertThat(dsl.fetchCount(DSL.table("vouched_applicant"))).as("no applicant was vouched for").isZero();
        } finally {
            resultLease.release();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void anApplicantVoucherTheIssuingSideAnswered_opensThatApplicant() {
        var result = issuing.execute(no.sikt.graphitron.generated.issuing.Graphitron
            .newOwnedExecutionInput(Sources.issuing(CLAIMS, issuingPool))
            .query("{ applicants { sokerId internalGraphitronVoucher } }").build());
        assertThat(result.getErrors()).isEmpty();
        var issued = ((List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("applicants")).stream()
            .filter(a -> ((Integer) a.get("sokerId")) == 3).findFirst().orElseThrow();
        var found = entities(present(RESULTS_AND_APPLICANTS,
            List.of(applicantRep(3, (String) issued.get("internalGraphitronVoucher")))));
        assertThat(found).singleElement().satisfies(e -> assertThat(e.get("name")).isEqualTo("quinn"));
        assertThat(LEASED).containsExactly(applicants(3));
    }
}
