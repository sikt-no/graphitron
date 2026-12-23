package no.sikt.graphitron.rewrite.generated;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import graphql.ExecutionResult;
import graphql.GraphQL;
import no.sikt.graphitron.generated.facts.voucher_accept_subgraph.Graphitron;
import no.sikt.graphitron.generated.facts.voucher_accept_subgraph.schema.ConnectionKey;
import no.sikt.graphitron.generated.facts.voucher_accept_subgraph.schema.ConnectionSource;
import no.sikt.graphitron.generated.facts.voucher_accept_subgraph.schema.KeyNotPermitted;
import no.sikt.graphitron.generated.facts.voucher_accept_subgraph.schema.VoucherCodec;
import no.sikt.graphitron.generated.facts.voucher_accept_subgraph.schema.VoucherKeys;
import no.sikt.graphitron.generated.facts.voucher_accept_subgraph.schema.VoucherRejectedException;
import no.sikt.graphitron.emit.VoucherRuntime;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The accepting dispatch of the fact scenario {@code voucher-accept-subgraph}, whose accepting type the
 * type marker guards, driven through its generated engine on representations with real keys and no
 * database: the connection source records the key it is asked for and refuses it, so a batch answers
 * {@code null} without SQL and what the test reads is which key the dispatch built. A representation
 * matches its key alternative by its key fields, and only then is its voucher read: one the codec
 * decodes and checks, and whose values the dispatcher coerces to their columns, is read on the
 * its accepting type's vouched key, carrying every value of that type the field admitted; one that fails
 * any check rejects the request before any key is asked for; a representation whose vouched-for value
 * is past the cap fails alone, at its own index, naming the limit and no value; a value admitted after
 * an earlier lookup field closed its set starts the next set, read on a key of its own. A representation with no voucher, or a null one, answers a null entity and
 * asks for nothing: the guarded row is read only with the voucher's access.
 */
@UnitTier
class VoucherDispatchTest {

    private static final String SCOPE = "vgs-resultater";
    private static final String TYPE = "VgsResultat";
    private static final String ENTITIES = """
        query ($representations: [_Any!]!) {
          _entities(representations: $representations) { ... on VgsResultat { grade } }
        }""";

    /** Two aliased lookup fields in one operation, each with its own representations. */
    private static final String TWO_LOOKUPS = """
        query ($first: [_Any!]!, $second: [_Any!]!) {
          first: _entities(representations: $first) { ... on VgsResultat { grade } }
          second: _entities(representations: $second) { ... on VgsResultat { grade } }
        }""";

    private static KeyPair pair;
    private static VoucherKeys keys;
    private static GraphQL engine;
    /** An engine whose runtime caps an operation's vouched-for set at two values. */
    private static GraphQL capped;
    /** An engine whose runtime takes at most two representations to an operation. */
    private static GraphQL fewRepresentations;

    private final List<ConnectionKey> asked = Collections.synchronizedList(new ArrayList<>());
    private ListAppender<ILoggingEvent> audit;

    @BeforeAll
    static void build() throws Exception {
        pair = KeyPairGenerator.getInstance(VoucherKeys.ALGORITHM).generateKeyPair();
        keys = VoucherKeys.ed25519("k1", pair.getPrivate(), Map.of("k1", pair.getPublic()));
        engine = Graphitron.runtime(SQLDialect.POSTGRES, keys).newGraphQL(Graphitron.buildSchema(b -> {})).build();
        capped = Graphitron.runtime(SQLDialect.POSTGRES, keys).withVouchedValueLimit(env -> 2)
            .newGraphQL(Graphitron.buildSchema(b -> {})).build();
        fewRepresentations = Graphitron.runtime(SQLDialect.POSTGRES, keys).withRepresentationLimit(env -> 2)
            .newGraphQL(Graphitron.buildSchema(b -> {})).build();
    }

    @BeforeEach
    void forget() {
        asked.clear();
        audit = new ListAppender<>();
        audit.start();
        auditLogger().addAppender(audit);
        logAsAnotherScenario();
    }

    @AfterEach
    void detach() {
        auditLogger().detachAppender(audit);
    }

    private static Logger auditLogger() {
        return (Logger) LoggerFactory.getLogger("no.sikt.graphitron.voucher.audit");
    }

    private List<String> auditLines() {
        return events().stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /**
     * This scenario's events so far: the logger is shared with the tests running beside this one. They
     * are copied under the appender's own lock: logback appends while holding it, and a thread logging
     * while this test reads would otherwise break the read.
     */
    private List<ILoggingEvent> events() {
        synchronized (audit) {
            return audit.list.stream()
                .filter(event -> event.getFormattedMessage().contains("scope " + SCOPE)).toList();
        }
    }

    private void clearEvents() {
        synchronized (audit) {
            audit.list.clear();
        }
        logAsAnotherScenario();
    }

    /** What a class redeeming another scenario's vouchers logs beside this one, so every read here meets it. */
    private static void logAsAnotherScenario() {
        auditLogger().info("Voucher redeemed: vouch id {}, scope another-scenario", UUID.randomUUID());
    }

    /** A source that records each key and refuses it, so its batch answers null and runs no SQL. */
    private ConnectionSource refusingSource() {
        return key -> {
            asked.add(key);
            throw new KeyNotPermitted("not served in this test");
        };
    }

    private ExecutionResult present(List<Map<String, Object>> representations) {
        return present(engine, ENTITIES, Map.of("representations", representations));
    }

    private ExecutionResult present(GraphQL on, String query, Map<String, Object> variables) {
        return on.execute(Graphitron.newOwnedExecutionInput(refusingSource())
            .query(query)
            .variables(variables)
            .build());
    }

    private static String voucher(String typeName, String scope, Instant expires, Map<String, ?> vouchedFor) {
        return VoucherCodec.issuer(keys, UUID.randomUUID(), scope, expires).sign(typeName, vouchedFor);
    }

    private static String valid(String owner) {
        return voucher(TYPE, SCOPE, Instant.now().plus(Duration.ofMinutes(5)), Map.of("eierId", owner));
    }

    /** A representation as the router sends it: the key, and the voucher the guarded fields require. */
    private static Map<String, Object> rep(String id, Object voucher) {
        var rep = new LinkedHashMap<String, Object>();
        rep.put("__typename", TYPE);
        rep.put("id", id);
        rep.put("internalGraphitronVoucher", voucher);
        return rep;
    }

    /** A representation carrying the key alone, as a caller reaching B directly might send it. */
    private static Map<String, Object> plain(String id) {
        return Map.of("__typename", TYPE, "id", id);
    }

    /** The vouched key for {@code owners}, in admission order. */
    private static ConnectionKey owners(String... owners) {
        var values = new LinkedHashSet<ConnectionKey.VouchedVgsResultat.Row>();
        for (var owner : owners) {
            values.add(new ConnectionKey.VouchedVgsResultat.Row(owner));
        }
        return new ConnectionKey.VouchedVgsResultat(values);
    }

    @Test
    void aValidVoucherIsReadOnAKeyCarryingItsVouchedForValue() {
        var result = present(List.of(rep("1", valid("olivia")), rep("2", valid("olivia"))));
        assertThat(result.getErrors()).isEmpty();
        assertThat(asked).singleElement().isInstanceOfSatisfying(ConnectionKey.VouchedVgsResultat.class,
            key -> assertThat(key.vouchedFor()).containsExactly(new ConnectionKey.VouchedVgsResultat.Row("olivia")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRepresentationWithNoVoucherOrANullOneAnswersANullEntity_andAsksForNothing() {
        var result = present(List.of(plain("1"), rep("4", null), rep("2", valid("olivia"))));
        assertThat(result.getErrors()).isEmpty();
        var entities = (List<Object>) ((Map<String, Object>) result.getData()).get("_entities");
        assertThat(entities).hasSize(3);
        assertThat(entities.get(0)).isNull();
        assertThat(entities.get(1)).isNull();
        assertThat(asked).as("the guarded row is read only on the vouched key").containsExactly(owners("olivia"));
        assertThat(auditLines()).as("a missing voucher is neither redeemed nor rejected").hasSize(1);
    }

    @Test
    void aFieldPastTheRepresentationLimitVerifiesNoVoucher_writesNoAuditLine_andRejectsNothing() {
        var good = valid("olivia");
        var tampered = good.substring(0, good.length() - 4) + "AAAA";
        var result = present(fewRepresentations, ENTITIES,
            Map.of("representations", List.of(rep("1", good), rep("2", tampered), rep("3", valid("peter")))));
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getPath()).isEqualTo(List.of("_entities"));
            assertThat(error.getMessage()).isEqualTo("_entities takes at most 2 representations in one request,"
                + " and this request gives more. Ask for fewer entities in one request.");
        });
        Object data = result.getData();
        assertThat(data).as("_entities is [_Entity]!, so the refusal reaches data").isNull();
        assertThat(asked).as("no key is asked for").isEmpty();
        assertThat(auditLines()).as("no voucher is read, so none is redeemed or rejected").isEmpty();
    }

    @Test
    void aVoucherJustPastItsExpiryIsAcceptedWithinTheSkew() {
        var result = present(List.of(rep("1", voucher(TYPE, SCOPE, Instant.now().minusSeconds(10),
            Map.of("eierId", "olivia")))));
        assertThat(result.getErrors()).isEmpty();
        assertThat(asked).singleElement().isEqualTo(owners("olivia"));
    }

    @Test
    void vouchersForSeveralOwnersInOneLookupAreReadOnOneKeyCarryingEveryOwner_askedForOnce() {
        var result = present(List.of(rep("1", valid("olivia")), rep("3", valid("peter")), plain("4"),
            rep("2", valid("olivia")), rep("5", valid("anna"))));
        assertThat(result.getErrors()).isEmpty();
        assertThat(asked).singleElement().isInstanceOfSatisfying(ConnectionKey.VouchedVgsResultat.class,
            key -> assertThat(key.vouchedFor()).as("in representation order").containsExactly(
                new ConnectionKey.VouchedVgsResultat.Row("olivia"), new ConnectionKey.VouchedVgsResultat.Row("peter"),
                new ConnectionKey.VouchedVgsResultat.Row("anna")));
    }

    @Test
    void everyFailedCheckRejectsTheRequestBeforeAnyKeyIsAskedFor() {
        var later = Instant.now().plus(Duration.ofMinutes(5));
        var owner = Map.of("eierId", "olivia");
        var good = valid("olivia");
        var tampered = good.substring(0, good.length() - 4) + "AAAA";
        var cases = new LinkedHashMap<Object, VoucherRejectedException.Reason>();
        cases.put(voucher(TYPE, SCOPE, Instant.now().minus(Duration.ofMinutes(5)), owner),
            VoucherRejectedException.Reason.EXPIRED);
        cases.put(voucher(TYPE, "another-scope", later, owner), VoucherRejectedException.Reason.SCOPE);
        cases.put(voucher("Detail", SCOPE, later, owner), VoucherRejectedException.Reason.SIGNATURE);
        cases.put(tampered, VoucherRejectedException.Reason.SIGNATURE);
        cases.put(voucher(TYPE, SCOPE, later, Map.of("owner", "olivia")),
            VoucherRejectedException.Reason.VOUCHED_FOR);
        cases.put(voucher(TYPE, SCOPE, later, Map.of()), VoucherRejectedException.Reason.VOUCHED_FOR);
        cases.put("not a voucher", VoucherRejectedException.Reason.MALFORMED);
        cases.put(42, VoucherRejectedException.Reason.MALFORMED);
        cases.forEach((bad, reason) -> {
            asked.clear();
            assertThatThrownBy(() -> present(List.of(plain("4"), rep("2", good), rep("3", bad))))
                .as(reason.name())
                .isInstanceOfSatisfying(VoucherRejectedException.class, e -> {
                    assertThat(e.reason()).isEqualTo(reason);
                    assertThat(e.getMessage()).doesNotContain(String.valueOf(bad)).doesNotContain("olivia");
                });
            assertThat(asked).as(reason.name() + ": nothing is acquired after a failed check").isEmpty();
        });
    }

    @Test
    void aVoucherIsReadOnlyAfterItsKeyMatched_aRepresentationWhoseKeyNoColumnTakesAnswersNull() {
        var result = present(List.of(rep("not a number", valid("olivia"))));
        assertThat(result.getErrors()).isEmpty();
        assertThat(asked).isEmpty();
        assertThat(auditLines()).as("the voucher was never read").isEmpty();
    }

    @Test
    void theFirstValuesInRepresentationOrderFillTheSetUpToTheCap_eachValuePastItFailsAloneAtItsIndex() {
        for (var owners : List.of(List.of("olivia", "peter", "anna"), List.of("peter", "olivia", "anna"))) {
            asked.clear();
            var result = present(capped, ENTITIES, Map.of("representations", List.of(
                rep("1", valid(owners.get(0))), rep("3", valid(owners.get(1))), rep("5", valid(owners.get(2))),
                rep("2", valid(owners.get(0))), plain("4"), rep("6", valid(owners.get(2))))));
            assertThat(result.getErrors()).as(owners.toString()).hasSize(2).allSatisfy(error -> {
                assertThat(error.getMessage()).isEqualTo(VoucherRuntime.LIMIT_MESSAGE);
                assertThat(error.getMessage()).doesNotContain("olivia").doesNotContain("peter").doesNotContain("anna");
            });
            assertThat(result.getErrors()).extracting(error -> error.getPath())
                .containsExactly(List.of("_entities", 2), List.of("_entities", 5));
            @SuppressWarnings("unchecked")
            var entities = (List<Object>) ((Map<String, Object>) result.getData()).get("_entities");
            assertThat(entities).hasSize(6);
            assertThat(asked).as("the admitted values' one key is asked for, once")
                .containsExactly(owners(owners.get(0), owners.get(1)));
        }
    }

    @Test
    void aFailedCheckBehindAnAdmittedAndANotAdmittedValueStillRejectsTheRequest() {
        var good = valid("olivia");
        var tampered = good.substring(0, good.length() - 4) + "AAAA";
        assertThatThrownBy(() -> present(capped, ENTITIES, Map.of("representations",
                List.of(rep("1", good), rep("3", valid("peter")), rep("5", valid("anna")), rep("7", tampered)))))
            .isInstanceOfSatisfying(VoucherRejectedException.class,
                e -> assertThat(e.reason()).isEqualTo(VoucherRejectedException.Reason.SIGNATURE));
        assertThat(asked).isEmpty();
    }

    @Test
    void aSecondLookupFieldAfterTheSetClosedStartsTheNextSet_readOnAKeyOfItsOwn() {
        var result = present(engine, TWO_LOOKUPS, Map.of(
            "first", List.of(rep("1", valid("olivia"))),
            "second", List.of(rep("3", valid("peter")), rep("2", valid("olivia")))));
        assertThat(result.getErrors()).isEmpty();
        assertThat(asked).as("the first field's set, then the next set the second field admitted into")
            .containsExactlyInAnyOrder(owners("olivia"), owners("peter", "olivia"));
    }

    @Test
    void aLookupFieldThatAdmittedNoVoucherLeavesTheSetOpenForALaterOne() {
        var result = present(engine, TWO_LOOKUPS, Map.of(
            "first", List.of(plain("1"), rep("2", null)),
            "second", List.of(rep("3", valid("peter")), rep("2", valid("olivia")))));
        assertThat(result.getErrors()).isEmpty();
        assertThat(asked).containsExactly(owners("peter", "olivia"));
    }

    @Test
    void everyRedemptionAndRejectionIsAuditedAtInfoByVouchIdScopeAndOutcome_neverTheTokenOrItsValues() {
        var good = valid("olivia");
        present(List.of(rep("1", good)));
        assertThat(events()).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.INFO);
            assertThat(event.getFormattedMessage()).matches("Voucher redeemed: vouch id [0-9a-f-]{36}, scope " + SCOPE);
        });
        clearEvents();
        var tampered = good.substring(0, good.length() - 4) + "AAAA";
        assertThatThrownBy(() -> present(List.of(rep("1", tampered)))).isInstanceOf(VoucherRejectedException.class);
        assertThat(auditLines()).containsExactly("Voucher rejected: vouch id unknown, scope " + SCOPE + ", reason SIGNATURE");
        clearEvents();
        present(capped, ENTITIES, Map.of("representations",
            List.of(rep("1", valid("olivia")), rep("3", valid("peter")), rep("5", valid("anna")))));
        assertThat(auditLines()).hasSize(3).last().asString()
            .matches("Voucher not admitted: vouch id [0-9a-f-]{36}, scope " + SCOPE + ", reason LIMIT");
        assertThat(String.join("\n", auditLines())).doesNotContain(good).doesNotContain("olivia").doesNotContain("peter");
    }
}
