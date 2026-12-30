package no.sikt.graphitron.rewrite.generators.util;

import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.jooq.DSLContext;
import org.jooq.Isolation;
import org.jooq.Readonly;
import org.jooq.SQLDialect;
import org.jooq.TransactionContext;
import org.jooq.TransactionProperty;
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
 * the {@code inTransaction} seam that runs graphitron's own writes inside an open scope, and the
 * {@code ROLLBACK_ONLY} commit policy that a subclass of jOOQ's {@code final} default provider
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
    /** The calling methods the provider reported for writes run while no scope was open. */
    private final List<String> autocommitWrites = new ArrayList<>();
    /** When set, the fake connection throws this from {@code releaseSavepoint}, after recording it. */
    private SQLException releaseFailure;
    /** When set, the fake connection throws this from {@code commit}, after recording it. */
    private SQLException commitFailure;
    /** When set, the fake connection throws this from {@code setSavepoint}, after recording it. */
    private SQLException savepointFailure;
    /** When set, the fake connection throws this from {@code setAutoCommit(false)}, after recording it. */
    private SQLException autoCommitOffFailure;
    /** When set, the fake connection throws this once from {@code setAutoCommit(true)}, after recording it. */
    private SQLException autoCommitOnFailure;
    /** When set, the fake connection throws this from a statement, after recording it. */
    private SQLException statementFailure;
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
        autocommitWrites.clear();
        releaseFailure = null;
        commitFailure = null;
        savepointFailure = null;
        autoCommitOffFailure = null;
        autoCommitOnFailure = null;
        statementFailure = null;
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
        // mode as a value to preserve). Its one callback names writes run outside any scope.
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
    void nested_takesASavepoint_andItsCommitReleasesIt() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        begin(provider);   // top-level: autocommit off
        begin(provider);   // nested: a savepoint
        commit(provider);  // nested: released
        commit(provider);  // top-level: commit + restore

        assertThat(events).containsExactly(
            "setAutoCommit:false", "setSavepoint:sp1", "releaseSavepoint:sp1", "commit", "setAutoCommit:true");
    }

    @Test
    void nestedRollback_rollsBackToItsSavepoint_andTheOuterScopeCommits() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        begin(provider);    // top-level
        begin(provider);    // nested: a savepoint
        rollback(provider); // nested: back to its savepoint, the outer transaction untouched
        commit(provider);   // top-level: commits what the outer scope wrote

        assertThat(events).containsExactly(
            "setAutoCommit:false", "setSavepoint:sp1", "rollbackToSavepoint:sp1", "commit", "setAutoCommit:true");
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
    void nestedBegin_whoseSavepointIsRefused_recordsNoScope_andTheEnclosingScopeStaysOpen() throws Throwable {
        // Postgres refuses a savepoint inside an aborted transaction (25P02). The nested open fails,
        // records no scope, and jOOQ's follow-up rollback for it closes nothing: the enclosing scope
        // is still the one its own commit closes.
        var aborted = new SQLException("current transaction is aborted", "25P02");
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        savepointFailure = aborted;

        int result = dsl.transactionResult(outer -> {
            assertThatThrownBy(() -> outer.dsl().transactionResult(inner -> 1))
                .isInstanceOf(DataAccessException.class)
                .hasRootCause(aborted);
            return 1;
        });

        assertThat(result).isEqualTo(1);
        assertThat(events).containsExactly("setAutoCommit:false", "setSavepoint:sp1", "commit", "setAutoCommit:true");
    }

    @Test
    void nestedFailure_caughtByTheOuterBody_theOuterTransactionCommits() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        var boom = new IllegalStateException("boom");

        int result = dsl.transactionResult(outer -> {
            try {
                outer.dsl().transactionResult(inner -> { throw boom; });
            } catch (IllegalStateException expected) {
                // the service decides the nested failure is not fatal
            }
            return 2;
        });

        assertThat(result).isEqualTo(2);
        assertThat(events).containsExactly(
            "setAutoCommit:false", "setSavepoint:sp1", "rollbackToSavepoint:sp1", "commit", "setAutoCommit:true");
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
    void nestedScope_underRollbackOnly_isASavepointInsideTheFieldsSavepoint() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyRollbackOnly);
        var dsl = jooqOver(fakeConnection(), provider);
        var boom = new IllegalStateException("boom");

        int result = dsl.transactionResult(field -> {
            try {
                field.dsl().transactionResult(inner -> { throw boom; });
            } catch (IllegalStateException expected) {
                // caught by the field body
            }
            return 1;
        });

        assertThat(result).isEqualTo(1);
        assertThat(events).containsExactly(
            "getAutoCommit", "setAutoCommit:false", "setSavepoint:sp1",
            "setSavepoint:sp2", "rollbackToSavepoint:sp2", "releaseSavepoint:sp1");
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
        assertThat(events).containsExactly(
            "setAutoCommit:false", "setSavepoint:sp1", "releaseSavepoint:sp1", "commit", "setAutoCommit:true");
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
        assertThat(events).containsExactly(
            "setAutoCommit:false", "setSavepoint:sp1", "releaseSavepoint:sp1", "commit", "setAutoCommit:true");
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
        assertThat(events).containsExactly(
            "setAutoCommit:false", "setSavepoint:sp1", "releaseSavepoint:sp1", "commit", "setAutoCommit:true");
    }

    @Test
    void fieldScope_withAFailedNestedScope_rollsBackToTheNestedSavepoint_andEndsCommitted() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        Object field = open(provider);
        begin(provider);
        rollback(provider);
        end(provider, field, false);

        assertThat(events).containsExactly(
            "setAutoCommit:false", "setSavepoint:sp1", "rollbackToSavepoint:sp1", "commit", "setAutoCommit:true");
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

    // --- the outermost step ----------------------------------------------------------------------
    //
    // A field whose service owns its transactions installs its begin message as the step; the
    // provider runs it first in each outermost transaction, once the scope is recorded, and reports
    // the scope closed.

    @Test
    void outermostBegun_runsOnceTheOutermostScopeIsRecorded_andNotForANestedScope() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        install(provider, step());

        dsl.transactionResult(outer -> outer.dsl().transactionResult(inner -> 1));

        assertThat(events).containsExactly(
            "setAutoCommit:false", "begun", "setSavepoint:sp1", "releaseSavepoint:sp1",
            "commit", "setAutoCommit:true", "closed:true");
    }

    @Test
    void underRollbackOnly_outermostBegun_runsAfterTheOutermostSavepoint() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyRollbackOnly);
        var dsl = jooqOver(fakeConnection(), provider);
        install(provider, step());

        dsl.transactionResult(tx -> 1);

        assertThat(events).containsExactly(
            "getAutoCommit", "setAutoCommit:false", "setSavepoint:sp1", "begun", "releaseSavepoint:sp1",
            "closed:true");
    }

    @Test
    void aThrowingOutermostBegun_failsTheBegin_andTheRollbackReportsTheScopeClosedUncommitted() throws Throwable {
        var refused = new IllegalStateException("the outbox table refused the message");
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        install(provider, step(() -> { throw refused; }));

        assertThatThrownBy(() -> dsl.transactionResult(tx -> {
            events.add("body");
            return 1;
        })).isSameAs(refused);
        assertThat(events).as("nothing ran in it, and the recorded scope rolled back")
            .containsExactly("setAutoCommit:false", "rollback", "setAutoCommit:true", "closed:false");

        events.clear();
        install(provider, null);
        dsl.transactionResult(tx -> 1);
        assertThat(events).as("the stack was empty again: the next transaction is top-level")
            .containsExactly("setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    @Test
    void outermostClosed_reportsARollback() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        install(provider, step());

        assertThatThrownBy(() -> dsl.transactionResult(tx -> {
            throw new IllegalStateException("the service failed");
        })).hasMessage("the service failed");

        assertThat(events).containsExactly("setAutoCommit:false", "begun", "rollback", "setAutoCommit:true",
            "closed:false");
    }

    @Test
    void theStep_neverRunsOnTheCarriersOwnFieldScope() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        install(provider, step());
        Object field = open(provider);
        end(provider, field, false);

        assertThat(events).containsExactly("setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    @Test
    void onOutermost_returnsTheStepItReplaces() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var first = step();
        assertThat(install(provider, first)).isNull();
        assertThat(install(provider, step())).isSameAs(first);
    }

    @Test
    void of_answersTheProviderADslContextRunsThrough_andNullForAnyOther() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var of = providerClass.getMethod("of", DSLContext.class);

        assertThat(of.invoke(null, jooqOver(fakeConnection(), provider))).isSameAs(provider);
        assertThat(of.invoke(null, DSL.using(fakeConnection(), SQLDialect.POSTGRES))).isNull();
    }

    // --- inTransaction, the seam graphitron's own writes go through --------------------------------

    @Test
    void inTransaction_insideAnOpenScope_runsTheBodyInline_withNoJdbcCall() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        Object field = open(provider);
        events.clear();

        Object result = inTransaction(dsl, configuration -> {
            events.add("body");
            return 7;
        });

        assertThat(result).isEqualTo(7);
        assertThat(events).as("no savepoint and no other JDBC call").containsExactly("body");
        end(provider, field, false);
    }

    @Test
    void inTransaction_insideAnOpenScope_rethrowsARuntimeExceptionUnchanged_andWrapsACheckedOneAsJooqDoes() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        Object field = open(provider);
        var unchecked = new IllegalStateException("unchecked");
        var checked = new Exception("checked");

        assertThatThrownBy(() -> inTransaction(dsl, configuration -> { throw unchecked; })).isSameAs(unchecked);
        assertThatThrownBy(() -> inTransaction(dsl, configuration -> { throw checked; }))
            .isInstanceOf(DataAccessException.class)
            .hasMessageContaining("Rollback caused")
            .hasCause(checked);
        var jooqWrapped = org.assertj.core.api.Assertions.catchThrowable(
            () -> DSL.using(SQLDialect.POSTGRES).configuration().derive(noOpProvider()).dsl()
                .transactionResult(configuration -> { throw checked; }));
        assertThat(jooqWrapped).as("the same shape jOOQ's own transactionResult throws")
            .isInstanceOf(DataAccessException.class).hasCause(checked);
        end(provider, field, true);
    }

    @Test
    void inTransaction_withNoOpenScope_opensATopLevelTransaction() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);

        Object result = inTransaction(dsl, configuration -> 3);

        assertThat(result).isEqualTo(3);
        assertThat(events).containsExactly("setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    @Test
    void inTransaction_onAForeignProvider_delegatesToTheContextsTransaction() throws Throwable {
        var foreign = (TransactionProvider) Proxy.newProxyInstance(
            harness.classLoader(), new Class<?>[]{TransactionProvider.class}, (proxy, method, args) -> {
                if (method.isDefault()) {
                    return java.lang.reflect.InvocationHandler.invokeDefault(proxy, method, args);
                }
                events.add("foreign:" + method.getName());
                return objectMethodOrDefault(proxy, method, args, "foreign");
            });
        var dsl = DSL.using(fakeConnection(), SQLDialect.POSTGRES).configuration().derive(foreign).dsl();

        Object result = inTransaction(dsl, configuration -> {
            events.add("body");
            return 4;
        });

        assertThat(result).isEqualTo(4);
        assertThat(events).containsExactly("foreign:begin", "body", "foreign:commit");
    }

    /** Calls the emitted {@code inTransaction(dsl, body)}, unwrapping the reflective call. */
    private static Object inTransaction(DSLContext dsl, org.jooq.TransactionalCallable<Object> body) throws Throwable {
        try {
            return providerClass.getMethod("inTransaction", DSLContext.class, org.jooq.TransactionalCallable.class)
                .invoke(null, dsl, body);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /** A provider whose boundaries do nothing, for jOOQ's own transactionResult over no connection. */
    private static TransactionProvider noOpProvider() {
        return (TransactionProvider) Proxy.newProxyInstance(
            harness.classLoader(), new Class<?>[]{TransactionProvider.class},
            (proxy, method, args) -> method.isDefault()
                ? java.lang.reflect.InvocationHandler.invokeDefault(proxy, method, args)
                : objectMethodOrDefault(proxy, method, args, "noop"));
    }

    // --- after-commit actions --------------------------------------------------------------------
    //
    // An action registered on a scope runs once the transaction has really committed: handed down
    // through savepoint releases, dropped on a rollback, never under ROLLBACK_ONLY, and each through
    // the runner the carrier hands in (here runContained, which stands in for the router's one
    // containment).

    @Test
    void anActionInATopLevelScope_runsAfterTheCommit_onceTheScopeIsGone() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);

        dsl.transactionResult(tx -> {
            afterCommit(provider, () -> {
                events.add("action");
                // Popped already: a transaction the action opens is top-level, not a savepoint.
                dsl.transactionResult(again -> 1);
            });
            return 1;
        });

        assertThat(events).containsExactly(
            "setAutoCommit:false", "commit", "setAutoCommit:true",
            "run", "action", "setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    @Test
    void anActionInAFieldScope_runsAfterTheFieldsEnd() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        Object field = open(provider);
        afterCommit(provider, () -> events.add("action"));
        end(provider, field, false);

        assertThat(events).containsExactly("setAutoCommit:false", "commit", "setAutoCommit:true", "run", "action");
    }

    @Test
    void anActionInATopLevelScope_isDroppedOnRollback() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);

        assertThatThrownBy(() -> dsl.transactionResult(tx -> {
            afterCommit(provider, () -> events.add("action"));
            throw new IllegalStateException("the service failed");
        })).hasMessage("the service failed");
        Object field = open(provider);
        afterCommit(provider, () -> events.add("field action"));
        end(provider, field, true);

        assertThat(events).containsExactly(
            "setAutoCommit:false", "rollback", "setAutoCommit:true",
            "setAutoCommit:false", "rollback", "setAutoCommit:true");
    }

    @Test
    void anActionInASavepoint_waitsForTheOutermostCommit() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);

        dsl.transactionResult(outer -> outer.dsl().transactionResult(inner -> {
            afterCommit(provider, () -> events.add("action"));
            return 1;
        }));
        Object field = open(provider);
        dsl.transactionResult(inner -> {
            afterCommit(provider, () -> events.add("field action"));
            return 1;
        });
        end(provider, field, false);

        assertThat(events).containsExactly(
            "setAutoCommit:false", "setSavepoint:sp1", "releaseSavepoint:sp1", "commit", "setAutoCommit:true",
            "run", "action",
            "setAutoCommit:false", "setSavepoint:sp2", "releaseSavepoint:sp2", "commit", "setAutoCommit:true",
            "run", "field action");
    }

    @Test
    void anActionInASavepointThatRollsBack_isDropped_andTheOuterScopesOwnStillRuns() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);

        dsl.transactionResult(outer -> {
            afterCommit(provider, () -> events.add("outer action"));
            try {
                outer.dsl().transactionResult(inner -> {
                    afterCommit(provider, () -> events.add("nested action"));
                    throw new IllegalStateException("the nested write failed");
                });
            } catch (IllegalStateException caughtByServiceCode) {
                // The service catches the nested failure and carries on.
            }
            return 1;
        });

        assertThat(events).containsExactly(
            "setAutoCommit:false", "setSavepoint:sp1", "rollbackToSavepoint:sp1", "commit", "setAutoCommit:true",
            "run", "outer action");
    }

    @Test
    void underCommit_anActionWithNoScopeOpen_runsAtOnce() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        afterCommit(provider, () -> events.add("action"));

        assertThat(events).containsExactly("run", "action");
    }

    @Test
    void underRollbackOnly_noActionEverRuns() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyRollbackOnly);
        var dsl = jooqOver(fakeConnection(), provider);

        Object field = open(provider);
        afterCommit(provider, () -> events.add("in the field's scope"));
        dsl.transactionResult(nested -> {
            afterCommit(provider, () -> events.add("in a nested transaction"));
            return 1;
        });
        end(provider, field, false);
        // The stack is empty again, but the operation transaction is still open with autocommit off.
        afterCommit(provider, () -> events.add("after the field's end"));
        dsl.transactionResult(tx -> {
            afterCommit(provider, () -> events.add("in a later outermost savepoint"));
            return 1;
        });

        assertThat(events).containsExactly(
            "getAutoCommit", "setAutoCommit:false", "setSavepoint:sp1",
            "setSavepoint:sp2", "releaseSavepoint:sp2", "releaseSavepoint:sp1",
            "getAutoCommit", "setSavepoint:sp3", "releaseSavepoint:sp3");
    }

    @Test
    void aThrowingAction_isContained_andTheNextOneRuns() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        Runnable throwing = () -> {
            throw new IllegalStateException("the job runner is down");
        };
        Object field = open(provider);
        afterCommit(provider, throwing);
        afterCommit(provider, () -> events.add("next"));
        end(provider, field, false);

        assertThat(events).containsExactly(
            "setAutoCommit:false", "commit", "setAutoCommit:true",
            "run", "contained:" + throwing.getClass().getName() + " threw IllegalStateException",
            "run", "next");
    }

    @Test
    void aCommitWhoseAutocommitReassertionThrows_dropsTheScopesActions() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);

        autoCommitOnFailure = new SQLException("connection lost after the commit");
        assertThatThrownBy(() -> dsl.transactionResult(tx -> {
            afterCommit(provider, () -> events.add("action"));
            return 1;
        })).isInstanceOf(DataAccessException.class);
        autoCommitOnFailure = new SQLException("connection lost after the commit");
        Object field = open(provider);
        afterCommit(provider, () -> events.add("field action"));
        assertThatThrownBy(() -> end(provider, field, false)).isInstanceOf(SQLException.class);
        end(provider, field, true);

        assertThat(events).as("committed, but the close failed after it: at most once, so never")
            .containsExactly(
                "setAutoCommit:false", "commit", "setAutoCommit:true", "rollback", "setAutoCommit:true",
                "setAutoCommit:false", "commit", "setAutoCommit:true", "rollback", "setAutoCommit:true");
    }

    @Test
    void withAStepInstalled_theScopeClosesItsStepBeforeItsActionsRun() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        install(provider, step());

        dsl.transactionResult(tx -> {
            afterCommit(provider, () -> events.add("action"));
            return 1;
        });

        assertThat(events).containsExactly(
            "setAutoCommit:false", "begun", "commit", "setAutoCommit:true", "closed:true", "run", "action");
    }

    @Test
    void underRollbackOnly_theOutermostSavepointClosesItsStep_andRunsNoAction() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyRollbackOnly);
        var dsl = jooqOver(fakeConnection(), provider);
        install(provider, step());

        dsl.transactionResult(tx -> {
            afterCommit(provider, () -> events.add("action"));
            return 1;
        });

        assertThat(events).containsExactly(
            "getAutoCommit", "setAutoCommit:false", "setSavepoint:sp1", "begun", "releaseSavepoint:sp1",
            "closed:true");
    }

    @Test
    void anActionsOwnTransaction_getsTheStepsContinuation_notASecondBegin() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);
        // As the @outbox begin step does: a begin message until a transaction committed, then continuations.
        var committed = new java.util.concurrent.atomic.AtomicBoolean();
        install(provider, step(() -> events.add(committed.get() ? "continuation" : "begin"),
            closedCommitted -> committed.compareAndSet(false, closedCommitted)));

        dsl.transactionResult(tx -> {
            afterCommit(provider, () -> dsl.transactionResult(own -> 1));
            return 1;
        });

        assertThat(events).containsExactly(
            "setAutoCommit:false", "begin", "commit", "setAutoCommit:true", "closed:true",
            "run", "setAutoCommit:false", "continuation", "commit", "setAutoCommit:true", "closed:true");
    }

    @Test
    void theStepAScopeBegan_isTheOneItsCloseReportsTo() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);

        install(provider, step(() -> events.add("begun:first"), c -> events.add("closed:first")));
        dsl.transactionResult(tx -> {
            install(provider, step(() -> events.add("begun:second"), c -> events.add("closed:second")));
            return 1;
        });
        install(provider, null);
        dsl.transactionResult(tx -> {
            install(provider, step(() -> events.add("begun:third"), c -> events.add("closed:third")));
            return 1;
        });

        assertThat(events).as("replaced while open, or installed after the open: not the one closed")
            .containsExactly(
                "setAutoCommit:false", "begun:first", "commit", "setAutoCommit:true", "closed:true", "closed:first",
                "setAutoCommit:false", "commit", "setAutoCommit:true");
    }

    /** Registers {@code action} through the provider's {@code afterCommit}. */
    private static void afterCommit(Object provider, Runnable action) throws Throwable {
        try {
            providerClass.getMethod("afterCommit", Runnable.class).invoke(provider, action);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /**
     * The runner the carrier hands the provider, standing in for the router's containment: records
     * that it was handed an action, and a throw as one line naming the action's class.
     */
    private void runContained(Runnable action) {
        events.add("run");
        try {
            action.run();
        } catch (RuntimeException e) {
            events.add("contained:" + action.getClass().getName() + " threw " + e.getClass().getSimpleName());
        }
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

    /** A step that records it ran: {@code begun}, and {@code closed:<committed>}. */
    private Object step() {
        return step(() -> events.add("begun"));
    }

    /** A step whose {@code outermostBegun} runs {@code begun}, and that records each close. */
    private Object step(Runnable begun) {
        return step(begun, committed -> { });
    }

    /** A step whose {@code outermostBegun} runs {@code begun}, that records each close and hands it to {@code closed}. */
    private Object step(Runnable begun, java.util.function.Consumer<Boolean> closed) {
        var type = harness.load(SCHEMA_PACKAGE + ".GraphitronTransactionProvider$OutermostStep");
        return Proxy.newProxyInstance(harness.classLoader(), new Class<?>[]{type}, (p, m, a) -> switch (m.getName()) {
            case "outermostBegun" -> {
                begun.run();
                yield null;
            }
            case "outermostClosed" -> {
                events.add("closed:" + a[0]);
                closed.accept((Boolean) a[0]);
                yield null;
            }
            default -> objectMethodOrDefault(p, m, a, "step");
        });
    }

    /** Sets {@code step}, an {@code OutermostStep} or {@code null}, and answers the one it replaced. */
    private static Object install(Object provider, Object step) throws Throwable {
        var type = harness.load(SCHEMA_PACKAGE + ".GraphitronTransactionProvider$OutermostStep");
        try {
            return providerClass.getMethod("onOutermost", type).invoke(provider, step);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    // --- the properties a caller asks for ----------------------------------------------------------
    //
    // jOOQ hands them to the provider and does nothing with them itself, so they go through
    // transactionResult: what is pinned is that a caller's request reaches the database or throws.

    /** A property no jOOQ version has, as the open interface allows. */
    private enum Unheard implements TransactionProperty { OF }

    @Test
    void readOnly_isSetInTheOpenedTransaction_andLeavesNothingToPutBack() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);

        jooqOver(fakeConnection(), provider).transactionResult(tx -> events.add("body"), Readonly.READONLY);

        assertThat(events).containsExactly(
            "setAutoCommit:false", "SET TRANSACTION READ ONLY", "body", "commit", "setAutoCommit:true");
    }

    @Test
    void eachIsolationLevel_isSpelledAsTheDatabaseSpellsIt() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);

        for (Isolation level : Isolation.values()) {
            dsl.transactionResult(tx -> 1, level);
        }

        assertThat(events).filteredOn(e -> e.startsWith("SET")).containsExactlyInAnyOrder(
            "SET TRANSACTION ISOLATION LEVEL READ UNCOMMITTED", "SET TRANSACTION ISOLATION LEVEL READ COMMITTED",
            "SET TRANSACTION ISOLATION LEVEL REPEATABLE READ", "SET TRANSACTION ISOLATION LEVEL SERIALIZABLE");
    }

    @Test
    void theLevelGoesAheadOfTheStep_andReadOnlyAfterIt() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        install(provider, step());

        jooqOver(fakeConnection(), provider)
            .transactionResult(tx -> events.add("body"), Readonly.READONLY, Isolation.SERIALIZABLE);

        assertThat(events).as("a level is refused after a statement, and the step writes").containsExactly(
            "setAutoCommit:false", "SET TRANSACTION ISOLATION LEVEL SERIALIZABLE", "begun",
            "SET TRANSACTION READ ONLY", "body", "commit", "setAutoCommit:true", "closed:true");
    }

    @Test
    void aNestedScope_asksWithinItsSavepoint() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);

        jooqOver(fakeConnection(), provider).transactionResult(outer ->
            outer.dsl().transactionResult(inner -> events.add("body"), Readonly.READONLY));

        assertThat(events).containsExactly(
            "setAutoCommit:false", "setSavepoint:sp1", "SET TRANSACTION READ ONLY", "body", "releaseSavepoint:sp1",
            "commit", "setAutoCommit:true");
    }

    @Test
    void anotherDatabase_refusesBeforeAnyCallOnTheConnection() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider, SQLDialect.H2);

        for (TransactionProperty property : List.of(Readonly.READONLY, Isolation.SERIALIZABLE, Unheard.OF)) {
            assertThatThrownBy(() -> dsl.transactionResult(tx -> events.add("body"), property))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining(property.toString()).hasMessageContaining("PostgreSQL only")
                .hasMessageContaining("H2");
        }

        assertThat(events).isEmpty();
        dsl.transactionResult(tx -> events.add("body"));
        assertThat(events).as("a transaction asking for nothing runs as ever")
            .containsExactly("setAutoCommit:false", "body", "commit", "setAutoCommit:true");
    }

    @Test
    void aPropertyItDoesNotKnow_isRefusedBeforeAnyCallOnTheConnection() throws Throwable {
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);

        assertThatThrownBy(() -> jooqOver(fakeConnection(), provider)
                .transactionResult(tx -> events.add("body"), Unheard.OF))
            .isInstanceOf(DataAccessException.class)
            .hasMessageContaining(Unheard.class.getName() + ".OF");

        assertThat(events).isEmpty();
    }

    @Test
    void aLevelTheEnclosingTransactionDoesNotHave_isRefusedInTheCallersTerms_andTheEnclosingOneGoesOn() throws Throwable {
        var refused = new SQLException("SET TRANSACTION ISOLATION LEVEL must not be called in a subtransaction", "25001");
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        statementFailure = refused;

        jooqOver(fakeConnection(), provider).transactionResult(outer -> {
            assertThatThrownBy(() -> outer.dsl().transactionResult(inner -> events.add("body"), Isolation.SERIALIZABLE))
                .isInstanceOf(DataAccessException.class).hasCause(refused)
                .hasMessageContaining("Isolation.SERIALIZABLE").hasMessageContaining("transactionControl: SERVICE");
            return 1;
        });

        assertThat(events).as("the nested scope went back to its savepoint, and nothing ran in it").containsExactly(
            "setAutoCommit:false", "setSavepoint:sp1", "SET TRANSACTION ISOLATION LEVEL SERIALIZABLE",
            "rollbackToSavepoint:sp1", "commit", "setAutoCommit:true");
    }

    @Test
    void underRollbackOnly_theRefusalOfALevelNamesTheDevMode() throws Throwable {
        statementFailure = new SQLException("SET TRANSACTION ISOLATION LEVEL must not be called in a subtransaction", "25001");
        Object provider = newProvider(fakeConnection(), commitPolicyRollbackOnly);

        assertThatThrownBy(() -> jooqOver(fakeConnection(), provider).transactionResult(tx -> 1, Isolation.SERIALIZABLE))
            .isInstanceOf(DataAccessException.class).hasMessageContaining("dev mode");

        assertThat(events).containsExactly("getAutoCommit", "setAutoCommit:false", "setSavepoint:sp1",
            "SET TRANSACTION ISOLATION LEVEL SERIALIZABLE", "rollbackToSavepoint:sp1");
    }

    @Test
    void aFailureThatIsNoRefusalOfTheLevel_isNotExplainedAsOne() throws Throwable {
        var lost = new SQLException("connection lost", "08006");
        statementFailure = lost;
        Object provider = newProvider(fakeConnection(), commitPolicyCommit);
        var dsl = jooqOver(fakeConnection(), provider);

        for (TransactionProperty property : List.of(Readonly.READONLY, Isolation.SERIALIZABLE)) {
            events.clear();
            assertThatThrownBy(() -> dsl.transactionResult(tx -> events.add("body"), property))
                .isInstanceOf(DataAccessException.class).hasCause(lost)
                .hasMessageContaining(property.toString()).hasMessageNotContaining("transactionControl");
            assertThat(events).as("the opened transaction rolled back").endsWith("rollback", "setAutoCommit:true")
                .doesNotContain("body");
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

    private Object newProvider(Connection connection, Object policy) throws Throwable {
        Class<?> policyClass = policy.getClass();
        return providerClass.getConstructor(Connection.class, policyClass, java.util.function.Consumer.class,
                java.util.function.Consumer.class)
            .newInstance(connection, policy, (java.util.function.Consumer<String>) autocommitWrites::add,
                (java.util.function.Consumer<Runnable>) this::runContained);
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
        return jooqOver(connection, provider, SQLDialect.POSTGRES);
    }

    private static DSLContext jooqOver(Connection connection, Object provider, SQLDialect dialect) {
        return DSL.using(connection, dialect).configuration()
            .derive((TransactionProvider) provider)
            .dsl();
    }

    /** A {@link TransactionContext} whose {@code data} methods are backed by its own map, as jOOQ's are. */
    private static TransactionContext fakeContext() {
        var data = new java.util.HashMap<Object, Object>();
        var configuration = DSL.using(SQLDialect.POSTGRES).configuration();
        return (TransactionContext) Proxy.newProxyInstance(
            harness.classLoader(), new Class<?>[]{TransactionContext.class}, (proxy, method, args) -> {
                if (method.getName().equals("data")) {
                    if (args == null || args.length == 0) return data;
                    if (args.length == 1) return data.get(args[0]);
                    return data.put(args[0], args[1]);
                }
                if (method.getName().equals("configuration")) return configuration;
                if (method.getName().equals("properties")) return java.util.Set.of();
                return objectMethodOrDefault(proxy, method, args, "ctx");
            });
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
                    if ((Boolean) args[0] && autoCommitOnFailure != null) {
                        var failure = autoCommitOnFailure;
                        autoCommitOnFailure = null;
                        throw failure;
                    }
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
                case "releaseSavepoint" -> {
                    events.add("releaseSavepoint:" + args[0]);
                    if (releaseFailure != null) throw releaseFailure;
                    yield null;
                }
                case "createStatement" -> statement();
                default -> objectMethodOrDefault(proxy, method, args, "connection");
            });
    }

    /** A statement that records what it executes; {@code close} is not recorded. */
    private java.sql.Statement statement() {
        return (java.sql.Statement) Proxy.newProxyInstance(
            harness.classLoader(), new Class<?>[]{java.sql.Statement.class}, (proxy, method, args) -> {
                if (method.getName().equals("execute")) {
                    events.add(String.valueOf(args[0]));
                    if (statementFailure != null) throw statementFailure;
                    return false;
                }
                return objectMethodOrDefault(proxy, method, args, "statement");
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
