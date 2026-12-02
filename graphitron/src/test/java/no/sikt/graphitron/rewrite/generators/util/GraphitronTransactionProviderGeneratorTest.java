package no.sikt.graphitron.rewrite.generators.util;

import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.TransactionContext;
import org.jooq.TransactionProvider;
import org.jooq.impl.DSL;
import org.jooq.exception.DataAccessException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Savepoint;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit-tier behavioural coverage of {@link GraphitronTransactionProviderGenerator}. The provider is
 * emitted (never a graphitron artifact), so the honest way to assert its begin/commit/rollback
 * semantics over the pinned connection is to compile the real {@link TypeSpec} and drive it:
 * {@link EmittedCodeHarness} compiles it once, and every assertion reads the call log recorded by a
 * fake {@code Connection}, never the emitted source text.
 *
 * <p>The instrumentation that <em>uses</em> this provider (pin → publish → release) is proven
 * end-to-end at the execution tier against real Postgres; this class
 * pins the transaction primitive in isolation: top-level autocommit demarcation, savepoint nesting,
 * and the {@code ROLLBACK_ONLY} commit policy that a subclass of jOOQ's {@code final} default provider
 * could not express.
 */
@UnitTier
class GraphitronTransactionProviderGeneratorTest {

    private static final String PACKAGE = "com.example";
    private static final String SCHEMA_PACKAGE = PACKAGE + ".schema";

    private static EmittedCodeHarness harness;
    private static Class<?> providerClass;
    private static Object commitPolicyCommit;
    private static Object commitPolicyRollbackOnly;

    private final List<String> events = new ArrayList<>();
    /** The calling methods the provider reported for scopes a consumer's code opened that joined. */
    private final List<String> joins = new ArrayList<>();
    /** The calling methods the provider reported for writes run while no scope was open. */
    private final List<String> autocommitWrites = new ArrayList<>();
    /** What the fake connection's write probe answers: whether the open transaction wrote. */
    private boolean wrote;
    /** When set, the fake connection throws this from {@code releaseSavepoint}, after recording it. */
    private SQLException releaseFailure;
    /** When set, the fake connection throws this from {@code commit}, after recording it. */
    private SQLException commitFailure;
    /** When set, the fake connection throws this from {@code setSavepoint}, after recording it. */
    private SQLException savepointFailure;
    /** When set, the fake connection throws this from {@code setAutoCommit(false)}, after recording it. */
    private SQLException autoCommitOffFailure;
    /**
     * The contexts of the scopes the direct-invocation helpers opened, innermost first: a
     * successful {@code begin} pushes a fresh context, a successful {@code commit} pops it, a failed
     * one leaves it for the {@code rollback} that follows, as jOOQ's {@code transactionResult} does.
     */
    private final java.util.Deque<TransactionContext> openContexts = new java.util.ArrayDeque<>();

    @BeforeAll
    static void compileEmittedProvider() throws Exception {
        Map<String, TypeSpec> units = new LinkedHashMap<>();
        for (TypeSpec spec : GraphitronTransactionProviderGenerator.generate(PACKAGE)) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compile(units);
        providerClass = harness.load(SCHEMA_PACKAGE + ".GraphitronTransactionProvider");
        Class<?> policyClass = harness.load(SCHEMA_PACKAGE + ".GraphitronTransactionProvider$CommitPolicy");
        commitPolicyCommit = policyClass.getField("COMMIT").get(null);
        commitPolicyRollbackOnly = policyClass.getField("ROLLBACK_ONLY").get(null);
    }

    @AfterAll
    static void close() {
        if (harness != null) {
            harness.close();
        }
    }

    @BeforeEach
    void resetEvents() {
        events.clear();
        joins.clear();
        autocommitWrites.clear();
        wrote = true;
        releaseFailure = null;
        commitFailure = null;
        savepointFailure = null;
        autoCommitOffFailure = null;
        openContexts.clear();
    }

    @Test
    void topLevel_commitPolicy_commitsAndAssertsAutoCommit() throws Throwable {
        // No prior mode is captured: autocommit-on is the resting state graphitron asserts on a
        // connection it owns, so settle re-asserts it unconditionally after the commit.
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        begin(provider);
        commit(provider);

        assertThat(events).containsExactly("setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    @Test
    void rollbackOnly_defersTheTransactionAndSavepointsTheField() throws Throwable {
        // ROLLBACK_ONLY is the rollback-everything dev mode: the operation transaction opens
        // once and stays open across the field's settle (no commit, no rollback, no autocommit
        // restore here), so the generated DML two-step's post-settle read-back observes the write.
        // PinnedConnection.release discards the whole transaction at operation completion.
        Object provider = newProvider(fakeConnection(), commitPolicyRollbackOnly);
        begin(provider);
        commit(provider);

        assertThat(events).containsExactly(
            "getAutoCommit", "setAutoCommit:false", "setSavepoint:sp1", "releaseSavepoint:sp1");
    }

    @Test
    void rollbackOnly_secondField_reusesTheOpenTransaction() throws Throwable {
        // A second top-level field must not re-open the deferred transaction: its writes join the
        // same open transaction (visible to later read-backs), scoped by its own savepoint.
        Object provider = newProvider(fakeConnection(), commitPolicyRollbackOnly);
        begin(provider);
        commit(provider);
        begin(provider);
        commit(provider);

        assertThat(events).containsExactly(
            "getAutoCommit", "setAutoCommit:false", "setSavepoint:sp1", "releaseSavepoint:sp1",
            "getAutoCommit", "setSavepoint:sp2", "releaseSavepoint:sp2");
    }

    @Test
    void rollbackOnly_failedField_rollsBackToItsSavepointOnly() throws Throwable {
        // Field independence survives in dev mode: a failed field discards exactly its own writes
        // and the operation transaction stays open for the fields after it.
        Object provider = newProvider(fakeConnection(), commitPolicyRollbackOnly);
        begin(provider);
        rollback(provider);

        assertThat(events).containsExactly(
            "getAutoCommit", "setAutoCommit:false", "setSavepoint:sp1", "rollbackToSavepoint:sp1");
    }

    @Test
    void provider_hasExactlyOneConstructor_andNoSettleCallbackSeam() {
        // The settle-completion Runnable died with the re-fire: the convenience constructor
        // existed only to pass an empty callback, so the provider collapses to one canonical
        // constructor, and no priorAutoCommit field survives (nothing reads the connection's
        // mode as a value to preserve).
        assertThat(providerClass.getConstructors()).hasSize(1);
        assertThat(providerClass.getConstructors()[0].getParameterTypes())
            .containsExactly(harnessConnectionParam(), commitPolicyCommit.getClass(),
                java.util.function.Consumer.class, java.util.function.Consumer.class);
        assertThat(java.util.Arrays.stream(providerClass.getDeclaredFields())
            .map(java.lang.reflect.Field::getName))
            .doesNotContain("priorAutoCommit", "depth", "savepoints");
    }

    private static Class<?> harnessConnectionParam() {
        return Connection.class;
    }

    @Test
    void topLevel_rollback_rollsBackAndAssertsAutoCommit() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        begin(provider);
        rollback(provider);

        assertThat(events).containsExactly("setAutoCommit:false", "rollback", "setAutoCommit:true");
    }

    @Test
    void nested_joinsTheOpenTransaction_withNoJdbcCall() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        begin(provider);   // top-level: autocommit off
        begin(provider);   // nested: joins, no JDBC
        commit(provider);  // nested: nothing to do
        commit(provider);  // top-level: commit + restore

        assertThat(events).containsExactly("setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    @Test
    void nestedRollback_marksTheOutermostScopeRollbackOnly_soItRefusesToCommit() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        begin(provider);    // top-level
        begin(provider);    // nested: joins
        rollback(provider); // nested: touches no connection, marks the outermost scope
        assertThat(events).containsExactly("setAutoCommit:false");

        // The outermost commit throws without touching the connection; jOOQ's follow-up rollback
        // is what rolls the transaction back.
        assertThatThrownBy(() -> commit(provider))
            .isInstanceOf(DataAccessException.class)
            .hasMessageContaining("nested transaction failed");
        assertThat(events).containsExactly("setAutoCommit:false");
        rollback(provider);

        assertThat(events).containsExactly("setAutoCommit:false", "rollback", "setAutoCommit:true");
    }

    @Test
    void aScopeAConsumerOpensThatJoins_isReportedWithItsCallingMethod_andAnOwnScopeIsNot() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        var owned = (DSLContext) providerClass.getMethod("owned", DSLContext.class).invoke(null, dsl);

        dsl.transactionResult(outer -> outer.dsl().transactionResult(inner -> 1));
        owned.transactionResult(outer -> outer.dsl().transactionResult(inner -> 1));

        assertThat(joins).as("only the consumer's nested scope joined and reported, once")
            .hasSize(1)
            .allSatisfy(caller -> assertThat(caller)
                .startsWith(GraphitronTransactionProviderGeneratorTest.class.getName() + "#"));
    }

    @Test
    void aConsumersNestedFailure_recordsItsCause_andAnOwnScopesDoesNot() throws Throwable {
        var boom = new IllegalStateException("boom");
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);

        var outer = fakeContext(null, false);
        invokeTx(provider, "begin", outer);
        var consumer = fakeContext(boom, false);
        invokeTx(provider, "begin", consumer);
        invokeTx(provider, "rollback", consumer);
        assertThatThrownBy(() -> invokeTx(provider, "commit", outer))
            .isInstanceOf(DataAccessException.class)
            .hasCause(boom);
        invokeTx(provider, "rollback", outer);

        events.clear();
        var outer2 = fakeContext(null, false);
        invokeTx(provider, "begin", outer2);
        var own = fakeContext(boom, true);
        invokeTx(provider, "begin", own);
        invokeTx(provider, "rollback", own);
        assertThatThrownBy(() -> invokeTx(provider, "commit", outer2))
            .as("the outermost scope is rollback-only either way")
            .isInstanceOf(DataAccessException.class)
            .hasNoCause();
        invokeTx(provider, "rollback", outer2);
    }

    @Test
    void secondTopLevelTransaction_onTheSameProvider_assertsTheModeAgain() throws Throwable {
        // One provider per pinned connection serves the whole operation: consecutive top-level
        // transactions each turn autocommit off and settle back to the asserted resting state.
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        begin(provider);
        commit(provider);
        begin(provider);
        rollback(provider);

        assertThat(events).containsExactly(
            "setAutoCommit:false", "commit", "setAutoCommit:true",
            "setAutoCommit:false", "rollback", "setAutoCommit:true");
    }

    @Test
    void rollbackOnly_fieldSettle_toleratesUnsupportedReleaseSavepoint() throws Throwable {
        // The dev-mode field settle is the second release site; it tolerates the same failure, and
        // the second field still joins the open transaction under its own savepoint.
        releaseFailure = new SQLFeatureNotSupportedException("Unsupported feature");
        Object provider = newProvider(fakeConnection(), commitPolicyRollbackOnly);
        begin(provider);
        commit(provider);
        begin(provider);
        commit(provider);

        assertThat(events).containsExactly(
            "getAutoCommit", "setAutoCommit:false", "setSavepoint:sp1", "releaseSavepoint:sp1",
            "getAutoCommit", "setSavepoint:sp2", "releaseSavepoint:sp2");
    }

    @Test
    void rollbackOnly_releaseFailure_propagates_andTheFollowingRollbackClosesTheSameScope() throws Throwable {
        // Postgres refuses the release over an aborted transaction (25P02). That failure must
        // surface: swallowed, the field would silently report success. jOOQ follows the failed
        // commit with a rollback of the same scope, which must land on the field's savepoint.
        var aborted = new SQLException("current transaction is aborted", "25P02");
        releaseFailure = aborted;
        Object provider = newProvider(fakeConnection(), commitPolicyRollbackOnly);
        begin(provider);
        assertThatThrownBy(() -> commit(provider))
            .isInstanceOf(DataAccessException.class)
            .hasCause(aborted);
        rollback(provider);

        assertThat(events).containsExactly(
            "getAutoCommit", "setAutoCommit:false", "setSavepoint:sp1", "releaseSavepoint:sp1",
            "rollbackToSavepoint:sp1");

        // The scope stack came back consistent: the next field takes its own savepoint.
        releaseFailure = null;
        events.clear();
        begin(provider);
        commit(provider);

        assertThat(events).containsExactly("getAutoCommit", "setSavepoint:sp2", "releaseSavepoint:sp2");
    }

    @Test
    void topLevel_commitFailure_isFollowedByASingleTopLevelRollback() throws Throwable {
        // A failing connection.commit() (a deferred constraint, say) leaves the scope open, so
        // jOOQ's follow-up rollback settles it as failed exactly once.
        var deferred = new SQLException("deferred constraint violated", "23503");
        commitFailure = deferred;
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        begin(provider);
        assertThatThrownBy(() -> commit(provider))
            .isInstanceOf(DataAccessException.class)
            .hasCause(deferred);
        rollback(provider);

        assertThat(events).containsExactly("setAutoCommit:false", "commit", "rollback", "setAutoCommit:true");

        commitFailure = null;
        events.clear();
        begin(provider);
        commit(provider);

        assertThat(events).containsExactly("setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    // --- a failed open, through jOOQ's own transactionResult ----------------------------------------
    //
    // The bug is in how the provider meets jOOQ's call sequence (a begin that throws is followed by
    // a rollback on the same context), so these go through transactionResult rather than driving
    // begin/rollback by hand, which would assume the sequence the tests exist to check.

    @Test
    void nestedScope_overAnAbortedPostgresTransaction_joinsAndCannotFailToOpen() throws Throwable {
        // The nested open used to take a savepoint, which Postgres refuses inside an aborted
        // transaction (25P02). A joined scope takes none, so it has nothing to refuse.
        var aborted = new SQLException("current transaction is aborted", "25P02");
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        savepointFailure = aborted;

        int result = dsl.transactionResult(outer -> outer.dsl().transactionResult(inner -> 1));

        assertThat(result).isEqualTo(1);
        assertThat(events).containsExactly("setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    @Test
    void nestedFailure_caughtByTheOuterBody_stillFailsTheOuterTransaction() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        var boom = new IllegalStateException("boom");

        assertThatThrownBy(() -> dsl.transactionResult(outer -> {
            try {
                outer.dsl().transactionResult(inner -> { throw boom; });
            } catch (IllegalStateException expected) {
                // the service decides the nested failure is not fatal
            }
            return 2;
        }))
            .isInstanceOf(DataAccessException.class)
            .hasMessageContaining("nested transaction failed")
            .hasCause(boom);
        assertThat(events).containsExactly("setAutoCommit:false", "rollback", "setAutoCommit:true");
    }

    @Test
    void topLevelOpenFailure_reachesNoRollback_andTheNextTransactionRunsInFull() throws Throwable {
        var refused = new SQLException("connection refused autocommit off", "08003");
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        autoCommitOffFailure = refused;

        assertThatThrownBy(() -> dsl.transactionResult(tx -> 1))
            .isInstanceOf(DataAccessException.class)
            .hasCause(refused)
            .satisfies(t -> assertThat(t.getSuppressed()).isEmpty());
        assertThat(events).containsExactly("setAutoCommit:false");

        autoCommitOffFailure = null;
        events.clear();
        dsl.transactionResult(tx -> 1);
        assertThat(events).containsExactly("setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    @Test
    void nestedFailure_underRollbackOnly_failsTheFieldSavepoint_andTakesNoSavepointOfItsOwn() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyRollbackOnly);
        var dsl = jooqOver(fakeConnection(), provider);
        var boom = new IllegalStateException("boom");

        assertThatThrownBy(() -> dsl.transactionResult(field -> {
            try {
                field.dsl().transactionResult(inner -> { throw boom; });
            } catch (IllegalStateException expected) {
                // caught by the field body
            }
            return 1;
        })).isInstanceOf(DataAccessException.class).hasCause(boom);

        assertThat(events).containsExactly(
            "getAutoCommit", "setAutoCommit:false", "setSavepoint:sp1", "rollbackToSavepoint:sp1");
    }

    @Test
    void rollbackOnly_firstOpenLosingItsSavepoint_isReusedByTheNextField() throws Throwable {
        // Autocommit goes off, then the savepoint fails: no scope is recorded, and the next field
        // finds the transaction already open and takes only a savepoint.
        Object provider = newProvider(fakeConnection(), commitPolicyRollbackOnly);
        var dsl = jooqOver(fakeConnection(), provider);
        savepointFailure = new SQLException("savepoint refused", "XX000");

        assertThatThrownBy(() -> dsl.transactionResult(field -> 1))
            .isInstanceOf(DataAccessException.class);

        savepointFailure = null;
        dsl.transactionResult(field -> 1);

        assertThat(events).containsExactly(
            "getAutoCommit", "setAutoCommit:false", "setSavepoint:sp1",
            "getAutoCommit", "setSavepoint:sp2", "releaseSavepoint:sp2");
    }

    @Test
    void closingAScopeThatIsNotInnermost_isRefused_andTheInnerScopeStillClosesNormally() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var outer = fakeContext();
        var inner = fakeContext();
        invokeTx(provider, "begin", outer);
        invokeTx(provider, "begin", inner);

        assertThatThrownBy(() -> invokeTx(provider, "commit", outer))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("not the innermost");

        invokeTx(provider, "commit", inner);
        invokeTx(provider, "commit", outer);
        assertThat(events).containsExactly("setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    @Test
    void committingAContextThatNeverOpened_isRefused() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);

        assertThatThrownBy(() -> invokeTx(provider, "commit", fakeContext()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("never opened");
        assertThat(events).isEmpty();
    }

    // --- a mutation field's scope, held by the carrier without a TransactionContext ---------------
    //
    // The connection carrier opens a field's scope through the package-private open() and ends it
    // through end(scope, failed), holding the Scope itself; jOOQ transactions inside the field nest
    // on top through begin/commit/rollback as usual.

    @Test
    void fieldScope_withANestedJooqTransaction_closesCleanly() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        Object field = open(provider);

        dsl.transactionResult(nested -> 1);
        end(provider, field, false);

        assertThat(field.getClass().getSimpleName()).isEqualTo("TopLevel");
        assertThat(events).containsExactly("setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    @Test
    void fieldScope_endedWhileANestedScopeIsOpen_isRefused_andTheStackIsUnchanged() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        Object field = open(provider);
        begin(provider);

        assertThatThrownBy(() -> end(provider, field, false))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("not the innermost");

        commit(provider);
        end(provider, field, false);
        assertThat(events).containsExactly("setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    @Test
    void fieldScope_withAFailedNestedScope_refusesACommittedEnd_andRollsBackWhenEndedAsFailed() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        Object field = open(provider);
        begin(provider);
        rollback(provider);

        assertThatThrownBy(() -> end(provider, field, false))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("nested transaction failed");
        assertThat(events).containsExactly("setAutoCommit:false");

        end(provider, field, true);

        assertThat(events).containsExactly("setAutoCommit:false", "rollback", "setAutoCommit:true");
    }

    @Test
    void fieldScope_failedCommit_thenFailedEnd_leavesTheStackEmptyAndAutoCommitRestored() throws Throwable {
        var deferred = new SQLException("deferred constraint violated", "23503");
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        Object field = open(provider);
        commitFailure = deferred;

        assertThatThrownBy(() -> end(provider, field, false)).isSameAs(deferred);
        commitFailure = null;
        end(provider, field, true);

        assertThat(events).containsExactly("setAutoCommit:false", "commit", "rollback", "setAutoCommit:true");
        events.clear();
        Object next = open(provider);
        end(provider, next, false);
        assertThat(events)
            .as("the stack was empty again: the next field's scope is top-level")
            .containsExactly("setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    @Test
    void fieldScope_underRollbackOnly_isASavepointInTheOperationTransaction() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyRollbackOnly);
        Object first = open(provider);
        end(provider, first, false);
        Object second = open(provider);
        end(provider, second, true);

        assertThat(first.getClass().getSimpleName()).isEqualTo("Savepointed");
        assertThat(events).containsExactly(
            "getAutoCommit", "setAutoCommit:false", "setSavepoint:sp1", "releaseSavepoint:sp1",
            "getAutoCommit", "setSavepoint:sp2", "rollbackToSavepoint:sp2");
    }

    // --- the pre-commit step ---------------------------------------------------------------------
    //
    // A field whose service owns its transactions installs its success messages as the step; the
    // provider runs it as the last thing before each outermost commit that wrote something.

    @Test
    void preCommitStep_runsOnTheOutermostCommitOnly_andNotOnAJoinedOne() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        install(provider, preCommit(tx -> events.add("step")));

        dsl.transactionResult(outer -> outer.dsl().transactionResult(inner -> 1));

        assertThat(events).containsExactly("setAutoCommit:false", "probe", "step", "commit", "setAutoCommit:true");
    }

    @Test
    void preCommitStep_isSkipped_whenTheTransactionWroteNothing() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        install(provider, preCommit(tx -> events.add("step")));
        wrote = false;

        dsl.transactionResult(tx -> 1);

        assertThat(events).containsExactly("setAutoCommit:false", "probe", "commit", "setAutoCommit:true");
    }

    @Test
    void preCommitStep_neverRunsOnTheCarriersOwnFieldScope() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        install(provider, preCommit(tx -> events.add("step")));
        Object field = open(provider);
        end(provider, field, false);

        assertThat(events).containsExactly("setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    @Test
    void aThrowingPreCommitStep_leavesTheScopeOpen_andTheRollbackClosesItOnce() throws Throwable {
        var refused = new IllegalStateException("the outbox table refused the message");
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        install(provider, preCommit(tx -> { throw refused; }));

        assertThatThrownBy(() -> dsl.transactionResult(tx -> 1)).isSameAs(refused);
        assertThat(events).containsExactly("setAutoCommit:false", "probe", "rollback", "setAutoCommit:true");

        events.clear();
        install(provider, null);
        dsl.transactionResult(tx -> 1);
        assertThat(events).as("the stack was empty again: the next transaction is top-level")
            .containsExactly("setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    @Test
    void beforeOutermostCommit_returnsTheStepItReplaces() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var first = preCommit(tx -> events.add("first"));
        assertThat(install(provider, first)).isNull();
        assertThat(install(provider, preCommit(tx -> events.add("second")))).isSameAs(first);
    }

    @Test
    void requireOutboxDialect_refusesAFamilyItCannotAskWhetherATransactionWrote() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var require = providerClass.getMethod("requireOutboxDialect", DSLContext.class);

        require.invoke(provider, DSL.using(SQLDialect.POSTGRES));
        assertThatThrownBy(() -> {
            try {
                require.invoke(provider, DSL.using(SQLDialect.H2));
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }).isInstanceOf(IllegalStateException.class).hasMessageContaining("PostgreSQL or Oracle");
    }

    @Test
    void of_answersTheProviderADslContextRunsThrough_andNullForAnyOther() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var of = providerClass.getMethod("of", DSLContext.class);

        assertThat(of.invoke(null, jooqOver(fakeConnection(), provider))).isSameAs(provider);
        assertThat(of.invoke(null, DSL.using(fakeConnection(), SQLDialect.POSTGRES))).isNull();
    }

    // --- the autocommit warning ------------------------------------------------------------------

    @Test
    void aWriteOutsideAnyScope_isReportedWithItsCallingMethod_andRuns() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var executed = new ArrayList<String>();
        var warning = warningOver(provider, executed);

        warning.insertInto(DSL.table("film")).set(DSL.field("title"), "x").execute();
        warning.transactionResult(tx -> tx.dsl().insertInto(DSL.table("film")).set(DSL.field("title"), "y").execute());
        warning.selectOne().fetch();

        assertThat(autocommitWrites).as("only the write outside any scope is named")
            .hasSize(1)
            .allSatisfy(caller -> assertThat(caller)
                .startsWith(GraphitronTransactionProviderGeneratorTest.class.getName() + "#"));
        assertThat(executed).as("every statement ran").hasSize(3);
    }

    /** A context over a mock connection, its transactions through {@code provider}, that warns of autocommit writes. */
    private static DSLContext warningOver(Object provider, List<String> executed) throws Throwable {
        var create = DSL.using(SQLDialect.POSTGRES);
        var mock = new org.jooq.tools.jdbc.MockConnection(ctx -> {
            executed.add(ctx.sql());
            return ctx.sql().startsWith("select")
                ? new org.jooq.tools.jdbc.MockResult[]{new org.jooq.tools.jdbc.MockResult(0,
                    create.newResult(DSL.field("one", Integer.class)))}
                : new org.jooq.tools.jdbc.MockResult[]{new org.jooq.tools.jdbc.MockResult(1, null)};
        });
        var dsl = DSL.using(mock, SQLDialect.POSTGRES).configuration().derive((TransactionProvider) provider).dsl();
        try {
            return (DSLContext) providerClass.getMethod("warningAutocommitWrites", DSLContext.class).invoke(provider, dsl);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /** {@code consumer} as the provider's {@code PreCommit}. */
    private static Object preCommit(java.util.function.Consumer<DSLContext> consumer) {
        var type = harness.load(SCHEMA_PACKAGE + ".GraphitronTransactionProvider$PreCommit");
        return Proxy.newProxyInstance(harness.classLoader(), new Class<?>[]{type}, (p, m, a) -> {
            if (m.getName().equals("run")) {
                consumer.accept((DSLContext) a[0]);
                return null;
            }
            return objectMethodOrDefault(p, m, a, "step");
        });
    }

    /** Sets {@code step}, a {@code PreCommit} or {@code null}, and answers the one it replaced. */
    private static Object install(Object provider, Object step) throws Throwable {
        var type = harness.load(SCHEMA_PACKAGE + ".GraphitronTransactionProvider$PreCommit");
        try {
            return providerClass.getMethod("beforeOutermostCommit", type).invoke(provider, step);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    // --- driving helpers -------------------------------------------------------------------------

    private Object open(Object provider) throws Throwable {
        try {
            var method = providerClass.getDeclaredMethod("open");
            method.setAccessible(true);
            return method.invoke(provider);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private void end(Object provider, Object scope, boolean failed) throws Throwable {
        try {
            var scopeType = harness.load(SCHEMA_PACKAGE + ".GraphitronTransactionProvider$Scope");
            var method = providerClass.getDeclaredMethod("end", scopeType, boolean.class);
            method.setAccessible(true);
            method.invoke(provider, scope, failed);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    @Test
    void owned_marksTheScopesItOpens_andLeavesTheCallersContextUnmarked() throws Throwable {
        // The seam's mark rides the Configuration jOOQ derives into every TransactionContext, so
        // begin can tell a scope graphitron's own fetcher opened from one a consumer's code did.
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var seen = new ArrayList<TransactionContext>();
        var spy = (TransactionProvider) Proxy.newProxyInstance(
            harness.classLoader(), new Class<?>[]{TransactionProvider.class}, (proxy, method, args) -> {
                if (method.getName().equals("begin")) seen.add((TransactionContext) args[0]);
                try {
                    return method.invoke(provider, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
        DSLContext dsl = DSL.using(fakeConnection(), SQLDialect.POSTGRES).configuration().derive(spy).dsl();
        var owned = providerClass.getMethod("owned", DSLContext.class);
        var isOwn = providerClass.getDeclaredMethod("isOwn", TransactionContext.class);
        isOwn.setAccessible(true);

        ((DSLContext) owned.invoke(null, dsl)).transactionResult(tx -> 1);
        dsl.transactionResult(tx -> 2);

        assertThat(seen).hasSize(2);
        assertThat(isOwn.invoke(null, seen.get(0))).as("opened through the seam").isEqualTo(true);
        assertThat(isOwn.invoke(null, seen.get(1))).as("opened on the caller's own context").isEqualTo(false);
    }

    private Object newProvider(Connection connection, Object policy) throws Throwable {
        Class<?> policyClass = policy.getClass();
        return providerClass.getConstructor(Connection.class, policyClass, java.util.function.Consumer.class,
                java.util.function.Consumer.class)
            .newInstance(connection, policy, (java.util.function.Consumer<String>) joins::add,
                (java.util.function.Consumer<String>) autocommitWrites::add);
    }

    private void begin(Object provider) throws Throwable {
        var ctx = fakeContext();
        invokeTx(provider, "begin", ctx);
        openContexts.push(ctx);
    }

    private void commit(Object provider) throws Throwable {
        invokeTx(provider, "commit", openContexts.peek());
        openContexts.pop();
    }

    private void rollback(Object provider) throws Throwable {
        invokeTx(provider, "rollback", openContexts.pop());
    }

    private void invokeTx(Object provider, String name, TransactionContext ctx) throws Throwable {
        try {
            providerClass.getMethod(name, TransactionContext.class).invoke(provider, ctx);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /** A jOOQ {@link DSLContext} whose transactions run through {@code provider} over {@code connection}. */
    private static DSLContext jooqOver(Connection connection, Object provider) {
        return DSL.using(connection, SQLDialect.POSTGRES).configuration()
            .derive((TransactionProvider) provider)
            .dsl();
    }

    /** A {@link TransactionContext} whose {@code data} methods are backed by its own map, as jOOQ's are. */
    private static TransactionContext fakeContext() {
        return fakeContext(null, false);
    }

    /**
     * The same, carrying {@code cause} (what jOOQ sets before it rolls back a failed body) and a
     * configuration that is marked as graphitron's own when {@code own}, as the seam's is.
     */
    private static TransactionContext fakeContext(Throwable cause, boolean own) {
        var data = new java.util.HashMap<Object, Object>();
        DSLContext base = DSL.using(SQLDialect.POSTGRES);
        var configuration = own ? ownedConfiguration(base) : base.configuration();
        return (TransactionContext) Proxy.newProxyInstance(
            harness.classLoader(), new Class<?>[]{TransactionContext.class}, (proxy, method, args) -> {
                if (method.getName().equals("data")) {
                    if (args == null || args.length == 0) return data;
                    if (args.length == 1) return data.get(args[0]);
                    return data.put(args[0], args[1]);
                }
                if (method.getName().equals("configuration")) return configuration;
                if (method.getName().equals("cause")) return cause;
                return objectMethodOrDefault(proxy, method, args, "ctx");
            });
    }

    private static org.jooq.Configuration ownedConfiguration(DSLContext dsl) {
        try {
            return ((DSLContext) providerClass.getMethod("owned", DSLContext.class).invoke(null, dsl)).configuration();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    // --- recording fakes -------------------------------------------------------------------------

    private Connection fakeConnection() {
        // Each setSavepoint mints a distinct labelled savepoint, and release / rollback-to record
        // their target, so the log shows which scope each call closed.
        var savepointCount = new java.util.concurrent.atomic.AtomicInteger();
        // Stateful autocommit so the deferred-rollback arm's reuse of an already-open transaction
        // is observable (a second field's begin must not re-open it).
        var autoCommit = new java.util.concurrent.atomic.AtomicBoolean(true);
        return (Connection) Proxy.newProxyInstance(
            harness.classLoader(), new Class<?>[]{Connection.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getAutoCommit" -> { events.add("getAutoCommit"); yield autoCommit.get(); }
                case "setAutoCommit" -> {
                    events.add("setAutoCommit:" + args[0]);
                    if (!(Boolean) args[0] && autoCommitOffFailure != null) throw autoCommitOffFailure;
                    autoCommit.set((Boolean) args[0]);
                    yield null;
                }
                case "commit" -> {
                    events.add("commit");
                    if (commitFailure != null) throw commitFailure;
                    yield null;
                }
                case "rollback" -> {
                    events.add(args != null && args.length == 1 ? "rollbackToSavepoint:" + args[0] : "rollback");
                    yield null;
                }
                case "setSavepoint" -> {
                    var label = "sp" + savepointCount.incrementAndGet();
                    events.add("setSavepoint:" + label);
                    if (savepointFailure != null) throw savepointFailure;
                    yield savepoint(label);
                }
                case "createStatement" -> { events.add("probe"); yield probeStatement(); }
                case "releaseSavepoint" -> {
                    events.add("releaseSavepoint:" + args[0]);
                    if (releaseFailure != null) throw releaseFailure;
                    yield null;
                }
                default -> objectMethodOrDefault(proxy, method, args, "connection");
            });
    }

    /** The statement the write probe runs: one row, holding a transaction id where {@link #wrote}. */
    private java.sql.Statement probeStatement() {
        var answered = new java.util.concurrent.atomic.AtomicBoolean();
        var rows = (java.sql.ResultSet) Proxy.newProxyInstance(
            harness.classLoader(), new Class<?>[]{java.sql.ResultSet.class}, (p, m, a) -> switch (m.getName()) {
                case "next" -> !answered.getAndSet(true);
                case "getObject" -> wrote ? "742" : null;
                default -> objectMethodOrDefault(p, m, a, "rows");
            });
        return (java.sql.Statement) Proxy.newProxyInstance(
            harness.classLoader(), new Class<?>[]{java.sql.Statement.class}, (p, m, a) -> switch (m.getName()) {
                case "executeQuery" -> rows;
                default -> objectMethodOrDefault(p, m, a, "statement");
            });
    }

    private static Savepoint savepoint(String label) {
        return (Savepoint) Proxy.newProxyInstance(
            harness.classLoader(), new Class<?>[]{Savepoint.class},
            (p, m, a) -> objectMethodOrDefault(p, m, a, label));
    }

    private static Object objectMethodOrDefault(Object proxy, Method method, Object[] args, String label) {
        return switch (method.getName()) {
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == (args == null ? null : args[0]);
            case "toString" -> label;
            default -> defaultValue(method.getReturnType());
        };
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == void.class) return null;
        if (type == char.class) return '\0';
        return 0;
    }
}
