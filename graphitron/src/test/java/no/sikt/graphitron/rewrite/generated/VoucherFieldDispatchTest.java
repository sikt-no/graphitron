package no.sikt.graphitron.rewrite.generated;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.execution.DataFetcherResult;
import graphql.schema.DataFetcher;
import graphql.schema.FieldCoordinates;
import graphql.schema.GraphQLSchema;
import no.sikt.graphitron.emit.VoucherRuntime;
import no.sikt.graphitron.generated.facts.voucher_guard_field.Graphitron;
import no.sikt.graphitron.generated.facts.voucher_guard_field.schema.ConnectionKey;
import no.sikt.graphitron.generated.facts.voucher_guard_field.schema.ConnectionSource;
import no.sikt.graphitron.generated.facts.voucher_guard_field.schema.KeyNotPermitted;
import no.sikt.graphitron.generated.facts.voucher_guard_field.schema.VoucherCodec;
import no.sikt.graphitron.generated.facts.voucher_guard_field.schema.VoucherKeys;
import no.sikt.graphitron.generated.facts.voucher_guard_field.schema.VoucherRejectedException;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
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
 * The field marker of the fact scenario {@code voucher-guard-field} ({@code Sak.hendelser}, marked
 * {@code @requiresVoucher} on an accepting type), driven through its generated engine with no database:
 * the connection source records the key it is asked for and refuses it, so what the test reads is which
 * key each read was built for.
 *
 * <p>The dispatch, run whole: a representation is read on the caller's own key whatever voucher it
 * carries, and the voucher rides its slot unread, so a voucher that would fail a check rejects nothing
 * while the marked field is not reached.
 *
 * <p>The marked field's compiled fetcher, run under the engine with {@code _entities} answered by a stub
 * that hands each parent a slot as the dispatch does, the row and the representation's voucher: a parent
 * with a valid voucher loads on the vouched key, the parents of one batch on one key carrying each of
 * their values; a parent with a {@code null} voucher, or with none, answers {@code null} and loads
 * nothing; a voucher that fails a check rejects the request and acquires nothing; a value past the cap
 * fails that parent's field alone; a slot reached other than directly under {@code _entities} hands no
 * voucher down.
 */
@UnitTier
class VoucherFieldDispatchTest {

    private static final String SCOPE = "saker";
    private static final String TYPE = "Sak";
    /** The column the entity's type is resolved by, as the dispatch selects it. */
    private static final org.jooq.Field<String> TYPENAME = DSL.field(DSL.name("__typename"), String.class);
    private static final String ENTITIES = """
        query ($representations: [_Any!]!) {
          _entities(representations: $representations) { ... on Sak { name hendelser { title } } }
        }""";
    private static final String UNMARKED = """
        query ($representations: [_Any!]!) {
          _entities(representations: $representations) { ... on Sak { name } }
        }""";

    private static KeyPair pair;
    private static VoucherKeys keys;
    /** The generated engine, its dispatch included. */
    private static GraphQL engine;
    /** The generated engine with {@code _entities} and {@code saker} answered by {@link #slots()}. */
    private static GraphQL stubbed;
    /** As {@link #stubbed}, its runtime capping a request's vouched-for set at one value. */
    private static GraphQL capped;

    /** What the stubbed {@code saker} answers, as if each were a representation. */
    private static volatile List<Map<String, Object>> rootReps = List.of();

    private final List<ConnectionKey> asked = Collections.synchronizedList(new ArrayList<>());
    private ListAppender<ILoggingEvent> audit;

    @BeforeAll
    static void build() throws Exception {
        pair = KeyPairGenerator.getInstance(VoucherKeys.ALGORITHM).generateKeyPair();
        keys = VoucherKeys.ed25519("k1", pair.getPrivate(), Map.of("k1", pair.getPublic()));
        engine = Graphitron.runtime(SQLDialect.POSTGRES, keys).newGraphQL(Graphitron.buildSchema()).build();
        stubbed = Graphitron.runtime(SQLDialect.POSTGRES, keys).newGraphQL(withSlots(Graphitron.buildSchema())).build();
        capped = Graphitron.runtime(SQLDialect.POSTGRES, keys).withVouchedValueLimit(env -> 1)
            .newGraphQL(withSlots(Graphitron.buildSchema())).build();
    }

    @BeforeEach
    void forget() {
        asked.clear();
        audit = new ListAppender<>();
        audit.start();
        auditLogger().addAppender(audit);
        // What a class redeeming another scenario's vouchers logs beside this one, so every read here meets it.
        auditLogger().info("Voucher redeemed: vouch id {}, scope another-scenario", UUID.randomUUID());
    }

    @AfterEach
    void detach() {
        auditLogger().detachAppender(audit);
    }

    /** This scenario's audit lines: the logger is shared with the tests running beside this one. */
    private List<String> auditLines() {
        return events().stream().map(ILoggingEvent::getFormattedMessage)
            .filter(line -> line.contains("scope " + SCOPE)).toList();
    }

    /**
     * The events logged so far, copied under the appender's own lock: logback appends while holding it,
     * and a thread logging while this test reads would otherwise break the read.
     */
    private List<ILoggingEvent> events() {
        synchronized (audit) {
            return List.copyOf(audit.list);
        }
    }

    private static Logger auditLogger() {
        return (Logger) LoggerFactory.getLogger("no.sikt.graphitron.voucher.audit");
    }

    /**
     * {@code schema} with {@code _entities} and {@code saker} answered by {@link #slots()}, so the marked
     * field's fetcher runs on parents whose slots are known.
     */
    private static GraphQLSchema withSlots(GraphQLSchema schema) {
        var registry = schema.getCodeRegistry().transform(c -> c
            .dataFetcher(FieldCoordinates.coordinates("Query", "_entities"), slots())
            .dataFetcher(FieldCoordinates.coordinates("Query", "saker"), slots()));
        return schema.transform(b -> b.codeRegistry(registry));
    }

    /**
     * Each representation (or, for {@code saker}, each of {@link #rootReps}) answered as the
     * dispatch answers it under a field marker: the row, read on the caller's own key, with the
     * representation's voucher carried on its slot as received.
     */
    private static DataFetcher<List<DataFetcherResult<Object>>> slots() {
        return env -> {
            List<Map<String, Object>> reps = env.containsArgument("representations")
                ? env.getArgument("representations")
                : rootReps;
            var answered = new ArrayList<DataFetcherResult<Object>>();
            for (var rep : reps) {
                var row = DSL.using(SQLDialect.POSTGRES)
                    .newRecord(Tables.LANGUAGE.LANGUAGE_ID, Tables.LANGUAGE.NAME, TYPENAME);
                row.set(Tables.LANGUAGE.LANGUAGE_ID, Integer.valueOf((String) rep.get("languageId")));
                row.set(Tables.LANGUAGE.NAME, "row " + rep.get("languageId"));
                row.set(TYPENAME, TYPE);
                answered.add(DataFetcherResult.newResult().data((Object) row)
                    .localContext(new ConnectionKey.Carried(ConnectionKey.defaultSource(),
                        rep.get("internalGraphitronVoucher")))
                    .build());
            }
            return answered;
        };
    }

    /** A source that records each key and refuses it, so its read answers null and runs no SQL. */
    private ConnectionSource refusingSource() {
        return key -> {
            asked.add(key);
            throw new KeyNotPermitted("not served in this test");
        };
    }

    private ExecutionResult present(GraphQL on, String query, List<Map<String, Object>> representations) {
        return on.execute(Graphitron.newOwnedExecutionInput(refusingSource())
            .query(query)
            .variables(Map.of("representations", representations))
            .build());
    }

    private static String voucher(String typeName, String scope, Instant expires, Map<String, ?> vouchedFor) {
        return VoucherCodec.issuer(keys, UUID.randomUUID(), scope, expires).sign(typeName, vouchedFor);
    }

    private static String valid(String name) {
        return voucher(TYPE, SCOPE, Instant.now().plus(Duration.ofMinutes(5)), Map.of("name", name));
    }

    private static String tampered(String name) {
        var good = valid(name);
        return good.substring(0, good.length() - 4) + "AAAA";
    }

    /** A representation as the router sends it for the marked field: the key, and the voucher. */
    private static Map<String, Object> rep(String id, Object voucher) {
        var rep = new LinkedHashMap<String, Object>();
        rep.put("__typename", TYPE);
        rep.put("languageId", id);
        rep.put("internalGraphitronVoucher", voucher);
        return rep;
    }

    /** A representation carrying the key alone, as the router sends it for the unmarked fields. */
    private static Map<String, Object> plain(String id) {
        return Map.of("__typename", TYPE, "languageId", id);
    }

    /** The vouched key for {@code names}, in admission order. */
    private static ConnectionKey vouched(String... names) {
        var values = new LinkedHashSet<ConnectionKey.VouchedSak.Row>();
        for (var name : names) {
            values.add(new ConnectionKey.VouchedSak.Row(name));
        }
        return new ConnectionKey.VouchedSak(values);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> entities(ExecutionResult result) {
        return (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("_entities");
    }

    @Test
    void theDispatchReadsEveryRepresentationOnTheCallersOwnKey_aVoucherOrNone() {
        var result = present(engine, ENTITIES, List.of(plain("1"), rep("2", null), rep("3", valid("English"))));
        assertThat(entities(result)).as("the source refuses, so each entity answers null").containsExactly(null, null, null);
        assertThat(asked).as("the row is the caller's own").containsOnly(ConnectionKey.defaultSource());
        assertThat(auditLines()).as("a voucher on the slot is not read by the dispatch").isEmpty();
    }

    @Test
    void theDispatchCarriesTheVoucherUnread_oneThatWouldFailACheckRejectsNothingWhileTheMarkedFieldIsNotReached() {
        var result = present(engine, UNMARKED, List.of(rep("1", tampered("English")), rep("2", 42)));
        assertThat(result.getErrors()).noneSatisfy(error ->
            assertThat(error.getMessage()).containsIgnoringCase("voucher"));
        assertThat(asked).containsOnly(ConnectionKey.defaultSource());
        assertThat(auditLines()).isEmpty();
    }

    @Test
    void aParentWithAValidVoucherLoadsTheMarkedFieldOnTheVouchedKey() {
        var result = present(stubbed, ENTITIES, List.of(rep("1", valid("English"))));
        assertThat(entities(result)).singleElement().satisfies(sak -> assertThat(sak).containsEntry("name", "row 1"));
        assertThat(asked).containsExactly(vouched("English"));
        assertThat(auditLines()).singleElement().satisfies(line -> assertThat(line).startsWith("Voucher redeemed:"));
    }

    @Test
    void theParentsOfOneBatchLoadOnOneVouchedKey_carryingEachOfTheirValuesOnce() {
        var result = present(stubbed, ENTITIES,
            List.of(rep("1", valid("English")), rep("2", valid("French")), rep("3", valid("English"))));
        assertThat(entities(result)).hasSize(3);
        assertThat(asked).as("asked for once, in admission order").containsExactly(vouched("English", "French"));
    }

    @Test
    void aParentWithANullVoucherOrNoneAnswersNullAtTheMarkedField_andLoadsNothing() {
        var result = present(stubbed, ENTITIES, List.of(plain("1"), rep("2", null)));
        assertThat(result.getErrors()).isEmpty();
        assertThat(entities(result)).extracting(sak -> sak.get("hendelser")).containsExactly(null, null);
        assertThat(entities(result)).extracting(sak -> sak.get("name")).containsExactly("row 1", "row 2");
        assertThat(asked).isEmpty();
        assertThat(auditLines()).isEmpty();
    }

    @Test
    void aVoucherThatFailsACheckRejectsTheRequest_andAcquiresNothing() {
        var later = Instant.now().plus(Duration.ofMinutes(5));
        var cases = new LinkedHashMap<Object, VoucherRejectedException.Reason>();
        cases.put(tampered("English"), VoucherRejectedException.Reason.SIGNATURE);
        cases.put(voucher(TYPE, SCOPE, Instant.now().minus(Duration.ofMinutes(5)), Map.of("name", "English")),
            VoucherRejectedException.Reason.EXPIRED);
        cases.put(voucher(TYPE, "another-scope", later, Map.of("name", "English")),
            VoucherRejectedException.Reason.SCOPE);
        cases.put(voucher(TYPE, SCOPE, later, Map.of("owner", "English")), VoucherRejectedException.Reason.VOUCHED_FOR);
        cases.put(42, VoucherRejectedException.Reason.MALFORMED);
        cases.forEach((bad, reason) -> {
            asked.clear();
            assertThatThrownBy(() -> present(stubbed, ENTITIES, List.of(rep("1", valid("English")), rep("2", bad))))
                .as(reason.name())
                .isInstanceOfSatisfying(VoucherRejectedException.class, e -> {
                    assertThat(e.reason()).isEqualTo(reason);
                    assertThat(e.getMessage()).doesNotContain(String.valueOf(bad)).doesNotContain("English");
                });
            assertThat(asked).as(reason.name() + ": nothing is acquired after a failed check").isEmpty();
        });
    }

    @Test
    void aValuePastTheCapFailsThatParentsMarkedFieldAlone_namingNoValue() {
        var result = present(capped, ENTITIES, List.of(rep("1", valid("English")), rep("2", valid("French"))));
        assertThat(result.getErrors()).filteredOn(error -> VoucherRuntime.LIMIT_MESSAGE.equals(error.getMessage()))
            .as("the admitted parent's read is the source's to refuse; the other's value is past the cap")
            .singleElement().satisfies(error -> assertThat(error.getPath()).containsExactly("_entities", 1, "hendelser"));
        assertThat(VoucherRuntime.LIMIT_MESSAGE).doesNotContain("French");
        assertThat(entities(result)).extracting(sak -> sak.get("name")).containsExactly("row 1", "row 2");
        assertThat(asked).containsExactly(vouched("English"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aSlotReachedOtherThanDirectlyUnderEntitiesHandsNoVoucherDown() {
        rootReps = List.of(rep("1", valid("English")));
        var result = stubbed.execute(Graphitron.newOwnedExecutionInput(refusingSource())
            .query("{ saker { name hendelser { title } } }")
            .build());
        assertThat(result.getErrors()).isEmpty();
        var saker = (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("saker");
        assertThat(saker).singleElement().satisfies(sak -> assertThat(sak.get("hendelser")).isNull());
        assertThat(asked).isEmpty();
    }
}
