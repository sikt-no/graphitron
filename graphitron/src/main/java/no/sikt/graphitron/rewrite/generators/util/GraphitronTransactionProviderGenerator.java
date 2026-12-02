package no.sikt.graphitron.rewrite.generators.util;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeSpec;

import javax.lang.model.element.Modifier;
import java.util.List;

/**
 * Emits {@code GraphitronTransactionProvider}, the custom jOOQ
 * {@link org.jooq.TransactionProvider} wrapped around one pinned connection, into the
 * consumer's {@code <outputPackage>.schema} package. This is the one seam every transaction boundary
 * routes through.
 *
 * <p>Emitted (not shipped as a graphitron artifact), so bodies depend only on the JDK and jOOQ;
 * valid Java 17.
 *
 * <h2>Why custom rather than jOOQ's {@code DefaultTransactionProvider}</h2>
 * {@code DefaultTransactionProvider.begin/commit/rollback} are {@code public final}, so a subclass
 * cannot suppress a commit. The commit-policy axis needs exactly that: under
 * {@code CommitPolicy.ROLLBACK_ONLY} (the rollback-everything dev mode) the top-level
 * {@code commit()} must roll back instead. A {@code TransactionListener} cannot fill the role
 * either: listeners observe boundaries but cannot change the outcome. So the provider is
 * reimplemented from scratch over the pinned connection.
 *
 * <h2>Commit policy is the one axis</h2>
 * The provider governs only mutation transactions: each mutation field's shipped
 * {@code dsl.transactionResult(...)} opens a writable transaction through this provider. Query
 * operations run in autocommit and never reach it. {@code CommitPolicy} is global provider
 * configuration, never site-declared: {@code COMMIT} persists a successful top-level transaction; {@code ROLLBACK_ONLY}
 * (the dev-execution mode) defers one operation transaction across field settles, savepoint-scoping each
 * field, so the generated DML two-step's post-settle payload read-back observes the uncommitted
 * write, and the whole transaction is discarded by {@code PinnedConnection#release} at operation
 * completion. A site opens a transaction to write; it does not get to choose
 * commit-versus-rollback. Session identity stays orthogonal: the provider knows nothing about
 * hooks, handles, or payloads, and identity survives settles because the mount ran in autocommit
 * as its own committed transaction, not because anything here defends it.
 *
 * <h2>Graphitron asserts the transaction mode it settles into</h2>
 * The provider runs over a connection graphitron owns for the operation, so autocommit-on is the
 * resting state it asserts after closing a top-level transaction, whatever preceded it; there is
 * no prior mode to capture and restore, because the pool's configuration is not an input to a
 * connection graphitron holds. The two surviving {@code getAutoCommit()} reads interrogate state
 * graphitron itself asserted ({@code begin}'s deferred-rollback reopen guard, and
 * {@code PinnedConnection.release}'s open-transaction detection), never a mode to preserve.
 *
 * <h2>Every close names the scope its open recorded</h2>
 * The provider keeps a stack of open scopes: the outermost one, a {@code TopLevel} transaction or (under
 * {@code ROLLBACK_ONLY}) a {@code Savepointed} one, and above it {@code Joined} scopes that took no
 * JDBC state of their own. It ties every close to its open through jOOQ's per-call
 * {@code TransactionContext}: {@code transactionResult} builds a fresh context for each call and
 * passes that same object to {@code begin}, {@code commit} and {@code rollback}. The contract:
 * <ul>
 *   <li>An open records its scope (pushes it and puts it on the context) only once every JDBC call
 *       succeeded. jOOQ follows a {@code begin} that throws with a {@code rollback} on the same
 *       context, and a rollback for a context with no scope recorded changes nothing, so a failed
 *       open (a savepoint refused inside an aborted Postgres transaction, say) never closes the
 *       scope around it.</li>
 *   <li>A close dispatches on the variant of the scope it names, not on how deeply it is nested, and refuses one
 *       that is not innermost.</li>
 *   <li>A failed commit leaves its scope open, so jOOQ's follow-up rollback closes that same scope
 *       exactly once.</li>
 * </ul>
 * A mutation field's own scope has no {@code TransactionContext}: the connection carrier opens it
 * through the package-private {@code open()} on the field's first acquisition of the connection,
 * holds the returned {@code Scope}, and ends it through {@code end(scope, failed)} when the field
 * settles. A jOOQ transaction opened while a scope is open joins it: it takes no savepoint and
 * cannot fail to open, its commit does nothing, and its rollback marks the outermost scope
 * rollback-only, so that scope can no longer commit even when the code that opened the nested one
 * caught its exception. A joined scope graphitron's own fetcher opened (marked through
 * {@code owned}) fails the field through the fetcher's exception already; one a consumer's code
 * opened also records its cause for the report, and is named to the carrier's callback once per
 * calling method.
 * Savepoint release is skipped where the driver does not implement it (Oracle), since an
 * unreleased marker dies with the enclosing transaction; no other release failure is hidden,
 * because a swallowed release over an aborted transaction turns into a silent rollback at the
 * enclosing commit.
 *
 * <h2>A step before the outermost commit</h2>
 * A mutation field whose {@code @service} owns its transactions has its {@code @outbox} success
 * messages written inside every outermost transaction its service commits on the {@code DSLContext}
 * graphitron handed it. Its fetcher installs the messages as the provider's pre-commit step for the
 * length of the service call ({@code beforeOutermostCommit}, restoring the previous step in a
 * {@code finally}); {@code commit} runs the step on the transaction just before it commits, when the
 * scope closing is the outermost one and the transaction has written something. A step that throws
 * leaves the scope open, so jOOQ's follow-up rollback closes it exactly once, and the service's
 * {@code transactionResult} throws. Whether the transaction wrote is one query on the open
 * transaction, run on the connection directly so no {@code ExecuteListener} sees it, for the
 * PostgreSQL and Oracle families only; {@code requireOutboxDialect} refuses any other before the
 * service runs. The carrier's own field scopes never run the step: it is set only around a call
 * whose field opens no scope of graphitron's.
 *
 * <p>The same fetcher hands its service a {@code DSLContext} that names, through the carrier's
 * second callback, the calling method of every jOOQ write run while no scope is open: a write that
 * commits on its own and so carries no message ({@code warningAutocommitWrites}).
 *
 * <h2>Single-connection safety</h2>
 * The provider instance is built once per pinned connection, inside the carrier entry that owns
 * the connection's one cached {@code DSLContext}, and holds that connection's only scope stack.
 * That is sound because SQL on one pinned connection runs on one thread at a
 * time ({@code RowsMethodCall} emits synchronous batch loaders; a scatter worker owns its key's
 * connection exclusively); no two transactions on the pinned connection are ever open
 * concurrently.
 */
public final class GraphitronTransactionProviderGenerator {

    public static final String CLASS_NAME = "GraphitronTransactionProvider";
    public static final String COMMIT_POLICY_ENUM_NAME = "CommitPolicy";

    private static final ClassName CONNECTION = ClassName.get("java.sql", "Connection");
    private static final ClassName SQL_EXCEPTION = ClassName.get("java.sql", "SQLException");
    private static final ClassName SAVEPOINT = ClassName.get("java.sql", "Savepoint");
    private static final ClassName SQL_FEATURE_NOT_SUPPORTED_EXCEPTION =
        ClassName.get("java.sql", "SQLFeatureNotSupportedException");
    private static final ClassName DEQUE = ClassName.get("java.util", "Deque");
    private static final ClassName ARRAY_DEQUE = ClassName.get("java.util", "ArrayDeque");
    private static final ClassName TRANSACTION_PROVIDER = ClassName.get("org.jooq", "TransactionProvider");
    private static final ClassName TRANSACTION_CONTEXT = ClassName.get("org.jooq", "TransactionContext");
    private static final ClassName DATA_ACCESS_EXCEPTION = ClassName.get("org.jooq.exception", "DataAccessException");
    private static final String SCOPE_KEY = "SCOPE_KEY";
    private static final String OWN_SCOPE_KEY = "OWN_SCOPE_KEY";
    private static final ClassName CONFIGURATION = ClassName.get("org.jooq", "Configuration");
    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName CONSUMER = ClassName.get("java.util.function", "Consumer");
    private static final ClassName STACK_WALKER = ClassName.get("java.lang", "StackWalker");
    private static final ClassName STACK_FRAME = ClassName.get("java.lang", "StackWalker", "StackFrame");
    private static final ClassName STATEMENT = ClassName.get("java.sql", "Statement");
    private static final ClassName RESULT_SET = ClassName.get("java.sql", "ResultSet");
    private static final ClassName EXECUTE_LISTENER = ClassName.get("org.jooq", "ExecuteListener");
    private static final ClassName EXECUTE_CONTEXT = ClassName.get("org.jooq", "ExecuteContext");
    private static final ClassName EXECUTE_TYPE = ClassName.get("org.jooq", "ExecuteType");
    private static final ClassName SQL_DIALECT = ClassName.get("org.jooq", "SQLDialect");

    /** The nested functional interface a pre-commit step is: {@code void run(DSLContext tx)}. */
    private static final String PRE_COMMIT_INTERFACE_NAME = no.sikt.graphitron.emit.OwnedScope.PRE_COMMIT_INTERFACE_NAME;

    private GraphitronTransactionProviderGenerator() {}

    /**
     * @param outputPackage the consumer's root output package; the provider is emitted into
     *                      {@code outputPackage + ".schema"} (beside {@code GraphitronRuntime})
     */
    public static List<TypeSpec> generate(String outputPackage) {
        String schemaPackage = outputPackage + ".schema";
        var self = ClassName.get(schemaPackage, CLASS_NAME);
        var commitPolicy = self.nestedClass(COMMIT_POLICY_ENUM_NAME);
        return List.of(provider(self, commitPolicy));
    }

    private static TypeSpec provider(ClassName self, ClassName commitPolicy) {
        var scope = self.nestedClass("Scope");
        var topLevel = self.nestedClass("TopLevel");
        var savepointed = self.nestedClass("Savepointed");
        var joined = self.nestedClass("Joined");
        var scopeDeque = ParameterizedTypeName.get(DEQUE, scope);
        var preCommitType = self.nestedClass(PRE_COMMIT_INTERFACE_NAME);
        var autocommitWrites = self.nestedClass("AutocommitWrites");

        var connectionField = FieldSpec.builder(CONNECTION, "connection", Modifier.PRIVATE, Modifier.FINAL).build();
        var policyField = FieldSpec.builder(commitPolicy, "commitPolicy", Modifier.PRIVATE, Modifier.FINAL).build();
        var scopesField = FieldSpec.builder(scopeDeque, "scopes", Modifier.PRIVATE, Modifier.FINAL)
            .initializer("new $T<>()", ARRAY_DEQUE)
            .addJavadoc("The open scopes, innermost first. A scope is pushed only once its open fully\n"
                + "succeeded and removed when it closes.\n")
            .build();
        var scopeKeyField = FieldSpec.builder(Object.class, SCOPE_KEY, Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .initializer("new $T()", Object.class)
            .addJavadoc("The {@code TransactionContext} data key a successful {@code begin} records its scope\n"
                + "under. jOOQ builds a fresh context, with its own data map, for every\n"
                + "{@code transactionResult} call, so the entry names exactly the scope that call opened.\n")
            .build();

        var ownScopeKeyField = FieldSpec.builder(Object.class, OWN_SCOPE_KEY, Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .initializer("new $T()", Object.class)
            .addJavadoc("The {@code Configuration} data key {@link #owned} marks a scope graphitron's own\n"
                + "fetcher opens with. jOOQ derives the configuration a {@code TransactionContext} carries\n"
                + "from the one the call was made on, so {@code begin} reads the mark off the context.\n")
            .build();

        var owned = MethodSpec.methodBuilder("owned")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(DSL_CONTEXT)
            .addParameter(DSL_CONTEXT, "dsl")
            .addStatement("$T configuration = dsl.configuration().derive()", CONFIGURATION)
            .addStatement("configuration.data($L, $T.TRUE)", OWN_SCOPE_KEY, Boolean.class)
            .addStatement("return $T.using(configuration)", DSL)
            .addJavadoc("The seam every generated fetcher opens its own transaction through: a {@code DSLContext}\n"
                + "on a copy of {@code dsl}'s configuration that marks the scopes opened on it as\n"
                + "graphitron's own. A generated fetcher's failure already reaches the router as the\n"
                + "fetcher's exception, so the provider tells it from a scope a consumer's code opened\n"
                + "by this mark. On a connection graphitron does not own the mark is ignored.\n"
                + "@param dsl the context the fetcher would otherwise open the transaction on\n"
                + "@return a context whose transactions are marked as graphitron's own\n")
            .build();

        var isOwn = MethodSpec.methodBuilder("isOwn")
            .addModifiers(Modifier.STATIC)
            .returns(boolean.class)
            .addParameter(TRANSACTION_CONTEXT, "ctx")
            .addStatement("return ctx.configuration().data($L) != null", OWN_SCOPE_KEY)
            .addJavadoc("Whether the scope {@code ctx} opens was marked by {@link #owned}.\n")
            .build();

        var consumerJoinField = FieldSpec.builder(ParameterizedTypeName.get(CONSUMER, ClassName.get(String.class)),
                "consumerJoin", Modifier.PRIVATE, Modifier.FINAL)
            .addJavadoc("Told the calling method of every scope a consumer's code opened that joined the open\n"
                + "transaction, so the carrier can warn once per method that no savepoint was taken.\n")
            .build();

        var autocommitWriteField = FieldSpec.builder(ParameterizedTypeName.get(CONSUMER, ClassName.get(String.class)),
                "autocommitWrite", Modifier.PRIVATE, Modifier.FINAL)
            .addJavadoc("Told the calling method of every jOOQ write run on a {@link #warningAutocommitWrites}\n"
                + "context while no scope is open, so the carrier can warn once per method that the write\n"
                + "committed on its own and carries no {@code @outbox} message.\n")
            .build();

        var preCommitField = FieldSpec.builder(preCommitType, "preCommit", Modifier.PRIVATE)
            .addJavadoc("What runs on the outermost transaction just before it commits, or {@code null}; set\n"
                + "only around a call whose service owns its transactions.\n")
            .build();

        var canonicalConstructor = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(CONNECTION, "connection")
            .addParameter(commitPolicy, "commitPolicy")
            .addParameter(ParameterizedTypeName.get(CONSUMER, ClassName.get(String.class)), "consumerJoin")
            .addParameter(ParameterizedTypeName.get(CONSUMER, ClassName.get(String.class)), "autocommitWrite")
            .addStatement("this.connection = connection")
            .addStatement("this.commitPolicy = commitPolicy")
            .addStatement("this.consumerJoin = consumerJoin")
            .addStatement("this.autocommitWrite = autocommitWrite")
            .addJavadoc("Builds a provider over the pinned {@code connection} applying {@code commitPolicy}\n"
                + "to every top-level transaction it demarcates. One instance per pinned connection,\n"
                + "constructed inside the carrier entry that owns the connection's one cached\n"
                + "{@code DSLContext}, so this instance's scope stack is the only record of open\n"
                + "transactions on that connection. {@code consumerJoin} receives the calling method\n"
                + "of each scope a consumer's code opened that joined the open transaction, and\n"
                + "{@code autocommitWrite} the calling method of each write run outside any scope on a\n"
                + "context {@link #warningAutocommitWrites} handed out.\n")
            .build();

        var of = MethodSpec.methodBuilder("of")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(self)
            .addParameter(DSL_CONTEXT, "dsl")
            .addStatement("return dsl.configuration().transactionProvider() instanceof $T provider ? provider : null", self)
            .addJavadoc("The provider {@code dsl}'s transactions run through, or {@code null} where they run\n"
                + "through one graphitron does not own: off the owned path, on a caller's\n"
                + "{@code DSLContext}.\n")
            .build();

        var beforeOutermostCommit = MethodSpec.methodBuilder("beforeOutermostCommit")
            .addModifiers(Modifier.PUBLIC)
            .returns(preCommitType)
            .addParameter(preCommitType, "step")
            .addStatement("$T previous = preCommit", preCommitType)
            .addStatement("preCommit = step")
            .addStatement("return previous")
            .addJavadoc("Sets what runs on every outermost transaction, just before it commits, when it has\n"
                + "written something: a service-controlled field's {@code @outbox} success messages. The\n"
                + "fetcher sets it before the service call and restores the previous step in a\n"
                + "{@code finally}.\n"
                + "@param step the step, or {@code null} for none\n"
                + "@return the step it replaces\n")
            .build();

        var requireOutboxDialect = MethodSpec.methodBuilder("requireOutboxDialect")
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class)
            .addParameter(DSL_CONTEXT, "dsl")
            .addStatement("$T dialect = dsl.configuration().dialect()", SQL_DIALECT)
            .addStatement("$T family = dialect == null ? $S : dialect.family().name()", String.class, "null")
            .beginControlFlow("if (!$S.equals(family) && !$S.equals(family))", "POSTGRES", "ORACLE")
            .addStatement("throw new $T($S + dialect + $S)", IllegalStateException.class,
                "@outbox messages written in each transaction a service commits need a PostgreSQL or Oracle"
                    + " connection, to tell whether the transaction wrote anything; this connection's dialect is ",
                ". Nothing was written.")
            .endControlFlow()
            .addJavadoc("Refuses a connection whose dialect the pre-commit step cannot ask whether a\n"
                + "transaction wrote anything, before the service runs, so the request fails having\n"
                + "written nothing rather than rolling the service's work back inside every commit.\n"
                + "@param dsl the context the service is handed\n"
                + "@throws IllegalStateException when the dialect is neither PostgreSQL's nor Oracle's family\n")
            .build();

        var transactionWrote = MethodSpec.methodBuilder("transactionWrote")
            .addModifiers(Modifier.PRIVATE)
            .returns(boolean.class)
            .addParameter(CONFIGURATION, "configuration")
            .addException(SQL_EXCEPTION)
            .addStatement("$T family = configuration.dialect().family().name()", String.class)
            .addStatement("$T probe = $S.equals(family)\n? $S\n: $S", String.class, "ORACLE",
                "select dbms_transaction.local_transaction_id from dual",
                "select pg_current_xact_id_if_assigned()")
            .beginControlFlow("try ($T statement = connection.createStatement(); $T rows = statement.executeQuery(probe))",
                STATEMENT, RESULT_SET)
            .addStatement("return rows.next() && rows.getObject(1) != null")
            .endControlFlow()
            .addJavadoc("Whether the open transaction has written something: it holds a transaction id\n"
                + "(PostgreSQL) or a local transaction (Oracle). A row lock counts, so a transaction that\n"
                + "only locked rows writes its messages too. Asked on the connection directly, so no\n"
                + "{@code ExecuteListener} sees the probe.\n")
            .build();

        var warningAutocommitWrites = MethodSpec.methodBuilder("warningAutocommitWrites")
            .addModifiers(Modifier.PUBLIC)
            .returns(DSL_CONTEXT)
            .addParameter(DSL_CONTEXT, "dsl")
            .addStatement("return dsl.configuration().deriveAppending(new $T()).dsl()", autocommitWrites)
            .addJavadoc("{@code dsl} over a configuration with one more {@code ExecuteListener}: a jOOQ write run\n"
                + "on it while no scope is open, which commits on its own and so carries no\n"
                + "{@code @outbox} message, is named to the carrier with its calling method. It never\n"
                + "refuses: the statement runs. Everything else on the configuration, the session\n"
                + "handle in its data and this provider among it, carries over.\n"
                + "@param dsl the context a service that owns its transactions is handed\n")
            .build();

        var autocommitWritesType = TypeSpec.classBuilder("AutocommitWrites")
            .addModifiers(Modifier.PRIVATE, Modifier.FINAL)
            .addSuperinterface(EXECUTE_LISTENER)
            .addField(FieldSpec.builder(long.class, "serialVersionUID", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("1L")
                .build())
            .addJavadoc("Names the calling method of a jOOQ write run while no scope of this provider is open.\n"
                + "A write is what jOOQ reports as {@code WRITE} or {@code BATCH}; a {@code select} of a\n"
                + "function that writes is a {@code READ} and is not seen, nor is raw JDBC on the\n"
                + "connection.\n")
            .addMethod(MethodSpec.methodBuilder("executeStart")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(void.class)
                .addParameter(EXECUTE_CONTEXT, "ctx")
                .beginControlFlow("if (!scopes.isEmpty())")
                .addStatement("return")
                .endControlFlow()
                .beginControlFlow("if (ctx.type() != $T.WRITE && ctx.type() != $T.BATCH)", EXECUTE_TYPE, EXECUTE_TYPE)
                .addStatement("return")
                .endControlFlow()
                .addStatement("$T caller = caller()", String.class)
                .beginControlFlow("if (caller != null)")
                .addStatement("autocommitWrite.accept(caller)")
                .endControlFlow()
                .build())
            .build();

        var open = MethodSpec.methodBuilder("open")
            .returns(scope)
            .addException(SQL_EXCEPTION)
            .addStatement("$T opened", scope)
            .beginControlFlow("if (scopes.isEmpty() && commitPolicy == $T.ROLLBACK_ONLY)", commitPolicy)
            .addComment("Deferred-rollback dev mode: open the operation transaction once and keep")
            .addComment("it open across field settles, so post-settle read-backs observe the writes; each")
            .addComment("field boundary is a savepoint. PinnedConnection.release discards the whole")
            .addComment("transaction and restores autocommit at operation completion. When the savepoint")
            .addComment("fails after autocommit went off, no scope is recorded and the next open reuses")
            .addComment("the transaction, as a second field does.")
            .beginControlFlow("if (connection.getAutoCommit())")
            .addStatement("connection.setAutoCommit(false)")
            .endControlFlow()
            .addStatement("opened = new $T(connection.setSavepoint())", savepointed)
            .nextControlFlow("else if (scopes.isEmpty())")
            .addComment("Top-level: a mutation field opens a writable transaction by turning autocommit off.")
            .addComment("No mode is captured: autocommit-on is the asserted resting state on an owned")
            .addComment("connection, and settle re-asserts it unconditionally.")
            .addStatement("connection.setAutoCommit(false)")
            .addStatement("opened = new $T()", topLevel)
            .nextControlFlow("else")
            .addStatement("throw new $T($S)", IllegalStateException.class,
                "A scope is already open: only the outermost scope is opened, nested ones join it")
            .endControlFlow()
            .addComment("Every JDBC call succeeded: only now does the provider's state change.")
            .addStatement("scopes.push(opened)")
            .addStatement("return opened")
            .addJavadoc("Opens the outermost scope, all or nothing: the JDBC calls run first and the scope is\n"
                + "pushed only once they all succeeded, so a failed open leaves the stack as it was. A\n"
                + "scope opened while another is open is not opened at all: it joins ({@link #join}).\n"
                + "Package-private: {@code begin} records the scope on jOOQ's context, and the connection\n"
                + "carrier holds a mutation field's scope itself and hands it back to {@link #end}.\n")
            .build();

        var join = MethodSpec.methodBuilder("join")
            .returns(scope)
            .addParameter(boolean.class, "own")
            .addStatement("$T opened = new $T(own)", scope, joined)
            .addStatement("scopes.push(opened)")
            .addStatement("return opened")
            .addJavadoc("Joins the open transaction: a nested scope gets no JDBC state, so it takes no savepoint\n"
                + "and cannot fail to open. Its commit does nothing; its rollback marks the outermost scope\n"
                + "rollback-only. {@code own} is whether graphitron's own fetcher opened it (see\n"
                + "{@link #owned}).\n")
            .build();

        var begin = MethodSpec.methodBuilder("begin")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class)
            .addParameter(TRANSACTION_CONTEXT, "ctx")
            .beginControlFlow("if (!scopes.isEmpty())")
            .addComment("Nested: join the open transaction. No JDBC call, so it cannot fail.")
            .addStatement("boolean own = isOwn(ctx)")
            .addStatement("ctx.data($L, join(own))", SCOPE_KEY)
            .beginControlFlow("if (!own)")
            .addStatement("reportConsumerJoin()")
            .endControlFlow()
            .addStatement("return")
            .endControlFlow()
            .beginControlFlow("try")
            .addStatement("ctx.data($L, open())", SCOPE_KEY)
            .nextControlFlow("catch ($T e)", SQL_EXCEPTION)
            .addStatement("throw new $T($S, e)", DATA_ACCESS_EXCEPTION, "Could not begin transaction")
            .endControlFlow()
            .build();

        var close = MethodSpec.methodBuilder("close")
            .addModifiers(Modifier.PRIVATE)
            .returns(void.class)
            .addParameter(scope, "closing")
            .addParameter(boolean.class, "failed")
            .addException(SQL_EXCEPTION)
            .beginControlFlow("if (closing instanceof $T)", joined)
            .addComment("Joined: the enclosing scope owns the transaction, so there is nothing to close.")
            .addStatement("return")
            .endControlFlow()
            .beginControlFlow("if (closing instanceof $T sp && failed)", savepointed)
            .addComment("A deferred-rollback field: discard exactly this scope's writes and")
            .addComment("keep the enclosing (or operation) transaction open.")
            .addStatement("connection.rollback(sp.savepoint())")
            .nextControlFlow("else if (closing instanceof $T sp)", savepointed)
            .addComment("A deferred-rollback field settling: release the marker; the operation")
            .addComment("transaction stays open.")
            .addStatement("releaseSavepoint(sp.savepoint())")
            .nextControlFlow("else")
            .addComment("Top-level: the commit policy decides persist-vs-discard; failed forces a rollback.")
            .addStatement("settle(failed)")
            .endControlFlow()
            .addJavadoc("Closes {@code closing}, dispatching on its variant: a joined scope has nothing to\n"
                + "close; a savepointed scope rolls back to its savepoint when {@code failed} and releases\n"
                + "it otherwise; the top-level scope settles. Leaves the stack to the caller.\n")
            .build();

        var innermost = MethodSpec.methodBuilder("requireInnermost")
            .addModifiers(Modifier.PRIVATE)
            .returns(void.class)
            .addParameter(scope, "closing")
            .addParameter(String.class, "operation")
            .beginControlFlow("if (scopes.peek() != closing)")
            .addStatement("throw new $T($S + operation + $S + scopes.size() + $S)", IllegalStateException.class,
                "Cannot ", " a transaction scope that is not the innermost open one (",
                " open); scopes close in the reverse order they opened")
            .endControlFlow()
            .addJavadoc("Refuses to close a scope that is not the innermost open one, leaving the stack as\n"
                + "it is: jOOQ's {@code transactionResult} cannot produce that order, so it is an\n"
                + "ordering bug to stop at its site rather than a scope closed wrongly fields later.\n")
            .build();

        var commit = MethodSpec.methodBuilder("commit")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class)
            .addParameter(TRANSACTION_CONTEXT, "ctx")
            .addStatement("$T closing = ($T) ctx.data($L)", scope, scope, SCOPE_KEY)
            .beginControlFlow("if (closing == null)")
            .addStatement("throw new $T($S)", IllegalStateException.class,
                "Cannot commit a transaction scope that never opened")
            .endControlFlow()
            .addStatement("requireInnermost(closing, $S)", "commit")
            .beginControlFlow("if (closing.rollbackOnly)")
            .addComment("A nested scope failed: the outermost scope cannot commit, and the caller sees the")
            .addComment("failure it may have swallowed. The scope stays open, so the rollback jOOQ issues")
            .addComment("next for this context closes it, and the connection is not touched here.")
            .addStatement("throw new $T($S, closing.cause)", DATA_ACCESS_EXCEPTION,
                "A nested transaction failed, so this transaction cannot commit and is rolled back")
            .endControlFlow()
            .addComment("The scope closes (pop, and the context entry cleared) only once its commit succeeded:")
            .addComment("when anything here throws, the scope stays open, so the rollback jOOQ issues next")
            .addComment("for the same context closes it exactly once.")
            .beginControlFlow("try")
            .beginControlFlow("if (preCommit != null && !(closing instanceof $T) && scopes.size() == 1"
                + " && transactionWrote(ctx.configuration()))", joined)
            .addComment("The outermost transaction a service that owns its transactions commits: its")
            .addComment("messages are its last statements. A throw leaves the scope open for the rollback.")
            .addStatement("preCommit.run($T.using(ctx.configuration()))", DSL)
            .endControlFlow()
            .addStatement("close(closing, false)")
            .nextControlFlow("catch ($T e)", SQL_EXCEPTION)
            .addStatement("throw new $T($S, e)", DATA_ACCESS_EXCEPTION, "Could not commit transaction")
            .endControlFlow()
            .addStatement("scopes.pop()")
            .addStatement("ctx.data().remove($L)", SCOPE_KEY)
            .build();

        var caller = MethodSpec.methodBuilder("caller")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(String.class)
            .addStatement("$T prefix = $T.class.getName()", String.class, self)
            .addStatement("return $T.getInstance().walk(frames -> frames"
                + ".dropWhile(f -> f.getClassName().startsWith(prefix))"
                + ".dropWhile(f -> f.getClassName().startsWith($S) || f.getClassName().startsWith($S)"
                + " || f.getClassName().startsWith($S))"
                + ".findFirst().map(f -> f.getClassName() + $S + f.getMethodName()).orElse(null))",
                STACK_WALKER, "org.jooq.", "java.", "jdk.", "#")
            .addJavadoc("The code that called into jOOQ: walking outward, past this provider's frames (its\n"
                + "nested classes' among them), jOOQ's and the JDK's (jOOQ runs a transaction through\n"
                + "{@code ForkJoinPool.managedBlock}), the next frame is the code that called\n"
                + "{@code transaction}, {@code transactionResult} or the statement. No package rule is\n"
                + "needed, so a consumer's service placed under the output package is still named.\n")
            .build();

        var reportConsumerJoin = MethodSpec.methodBuilder("reportConsumerJoin")
            .addModifiers(Modifier.PRIVATE)
            .returns(void.class)
            .addStatement("$T caller = caller()", String.class)
            .beginControlFlow("if (caller != null)")
            .addStatement("consumerJoin.accept(caller)")
            .endControlFlow()
            .addJavadoc("Names the code that opened a scope that joined, from {@code begin}.\n")
            .build();

        var preCommitInterface = TypeSpec.interfaceBuilder(PRE_COMMIT_INTERFACE_NAME)
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(FunctionalInterface.class)
            .addJavadoc("What runs on the outermost transaction just before it commits.\n")
            .addMethod(MethodSpec.methodBuilder("run")
                .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                .returns(void.class)
                .addParameter(DSL_CONTEXT, "tx")
                .addJavadoc("@param tx the transaction about to commit\n")
                .build())
            .build();

        var markRollbackOnly = MethodSpec.methodBuilder("markRollbackOnly")
            .addModifiers(Modifier.PRIVATE)
            .returns(void.class)
            .addParameter(joined, "nested")
            .addParameter(Throwable.class, "cause")
            .addStatement("$T outermost = scopes.peekLast()", scope)
            .beginControlFlow("if (outermost == null)")
            .addStatement("return")
            .endControlFlow()
            .addStatement("outermost.rollbackOnly = true")
            .beginControlFlow("if (!nested.own && !outermost.consumerFailure)")
            .addComment("Only a scope a consumer's code opened records its cause: a failed scope of")
            .addComment("graphitron's own fetcher already surfaces as the fetcher's exception.")
            .addStatement("outermost.consumerFailure = true")
            .addStatement("outermost.cause = cause")
            .endControlFlow()
            .addJavadoc("A joined scope rolled back: the outermost scope can no longer commit, and the mark\n"
                + "is sticky for that scope's life. The first cause a consumer's scope fails with is\n"
                + "kept on the outermost scope for the report.\n")
            .build();

        var releaseSavepoint = MethodSpec.methodBuilder("releaseSavepoint")
            .addModifiers(Modifier.PRIVATE)
            .returns(void.class)
            .addParameter(SAVEPOINT, "savepoint")
            .addException(SQL_EXCEPTION)
            .beginControlFlow("try")
            .addStatement("connection.releaseSavepoint(savepoint)")
            .nextControlFlow("catch ($T e)", SQL_EXCEPTION)
            .beginControlFlow("if (e instanceof $T || (e.getSQLState() != null && e.getSQLState().startsWith($S)))",
                SQL_FEATURE_NOT_SUPPORTED_EXCEPTION, "0A")
            .addComment("The driver does not implement release (Oracle: ORA-17023). Releasing only frees the")
            .addComment("marker; an unreleased savepoint dies with the enclosing transaction anyway.")
            .addStatement("return")
            .endControlFlow()
            .addStatement("throw e")
            .endControlFlow()
            .addJavadoc("Releases {@code savepoint}, skipping the release where the driver does not implement\n"
                + "it ({@link $T}, or SQLState class {@code 0A}). Every other failure is rethrown: over\n"
                + "an aborted transaction a swallowed release would let the enclosing commit report\n"
                + "success while the database silently rolls back.\n", SQL_FEATURE_NOT_SUPPORTED_EXCEPTION)
            .build();

        var rollback = MethodSpec.methodBuilder("rollback")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class)
            .addParameter(TRANSACTION_CONTEXT, "ctx")
            .addStatement("$T closing = ($T) ctx.data($L)", scope, scope, SCOPE_KEY)
            .beginControlFlow("if (closing == null)")
            .addComment("The open failed and recorded nothing: jOOQ's follow-up rollback for it has no")
            .addComment("scope to close, so the enclosing scope and the connection stay untouched.")
            .addStatement("return")
            .endControlFlow()
            .addStatement("requireInnermost(closing, $S)", "roll back")
            .beginControlFlow("if (closing instanceof $T nested)", joined)
            .addStatement("scopes.pop()")
            .addStatement("ctx.data().remove($L)", SCOPE_KEY)
            .addStatement("markRollbackOnly(nested, ctx.cause())")
            .addStatement("return")
            .endControlFlow()
            .addComment("Removed whether or not the JDBC call succeeds: nothing calls rollback for this scope")
            .addComment("again, and a failed top-level rollback is left to PinnedConnection.release, whose")
            .addComment("open-transaction detection covers it.")
            .addStatement("scopes.pop()")
            .addStatement("ctx.data().remove($L)", SCOPE_KEY)
            .beginControlFlow("try")
            .addStatement("close(closing, true)")
            .nextControlFlow("catch ($T e)", SQL_EXCEPTION)
            .addStatement("throw new $T($S, e)", DATA_ACCESS_EXCEPTION, "Could not roll back transaction")
            .endControlFlow()
            .build();

        var end = MethodSpec.methodBuilder("end")
            .returns(void.class)
            .addParameter(scope, "closing")
            .addParameter(boolean.class, "failed")
            .addException(SQL_EXCEPTION)
            .addStatement("requireInnermost(closing, failed ? $S : $S)", "roll back", "commit")
            .beginControlFlow("if (!failed && closing.rollbackOnly)")
            .addComment("A nested scope failed: the caller that holds this scope rolls it back instead.")
            .addStatement("throw new $T($S)", IllegalStateException.class,
                "A nested transaction failed, so this scope cannot commit; end it as failed")
            .endControlFlow()
            .beginControlFlow("if (failed)")
            .addComment("As rollback: removed first, so a failed JDBC call leaves nothing to close twice;")
            .addComment("a failed top-level rollback is left to PinnedConnection.release.")
            .addStatement("scopes.pop()")
            .addStatement("close(closing, true)")
            .nextControlFlow("else")
            .addComment("As commit: removed only once the close succeeded, so a failed commit leaves the")
            .addComment("scope open for the caller's end(closing, true).")
            .addStatement("close(closing, false)")
            .addStatement("scopes.pop()")
            .endControlFlow()
            .addJavadoc("Ends {@code closing} without a {@code TransactionContext}: the connection carrier's\n"
                + "close for a mutation field's scope, which it opened through {@link #open} and holds\n"
                + "itself. Same ordering as the jOOQ pair: a successful end pops only once its commit or\n"
                + "release succeeded, so a throw leaves the scope open for {@code end(closing, true)}; a\n"
                + "failed end pops first. Refuses a scope that is not innermost with\n"
                + "{@link IllegalStateException}, leaving the stack as it is.\n"
                + "@throws SQLException the commit, release or rollback failure, unwrapped\n")
            .build();

        var settle = MethodSpec.methodBuilder("settle")
            .addModifiers(Modifier.PRIVATE)
            .returns(void.class)
            .addParameter(boolean.class, "failed")
            .addException(SQL_EXCEPTION)
            .beginControlFlow("if (failed)")
            .addStatement("connection.rollback()")
            .nextControlFlow("else")
            .addStatement("connection.commit()")
            .endControlFlow()
            .addComment("Graphitron asserts autocommit on a connection it owns: after a top-level")
            .addComment("transaction closes, the resting state is re-asserted unconditionally, whatever")
            .addComment("the pool lent. The mode is never captured or restored.")
            .addStatement("connection.setAutoCommit(true)")
            .addJavadoc("Closes the top-level transaction under the {@code COMMIT} policy: rolls back when\n"
                + "the transaction {@code failed}, otherwise commits, then asserts autocommit (the\n"
                + "resting state graphitron holds an owned connection in). Unreachable under\n"
                + "{@link CommitPolicy#ROLLBACK_ONLY}, whose field boundaries are savepoint-scoped and\n"
                + "whose one real transaction is discarded at release.\n")
            .build();

        var commitPolicyEnum = TypeSpec.enumBuilder(COMMIT_POLICY_ENUM_NAME)
            .addModifiers(Modifier.PUBLIC)
            .addEnumConstant("COMMIT")
            .addEnumConstant("ROLLBACK_ONLY")
            .addJavadoc("Global commit policy for every top-level transaction. {@code COMMIT} persists a\n"
                + "successful transaction; {@code ROLLBACK_ONLY} is the rollback-everything dev mode\n"
                + "(execute a mutation, observe its result, persist nothing): the operation transaction is\n"
                + "opened once and deferred across field settles (each field boundary is a savepoint), so\n"
                + "post-settle payload read-backs observe the uncommitted writes, and the whole transaction\n"
                + "is discarded when the pinned connection is released. Provider configuration, never\n"
                + "chosen per site.\n")
            .build();

        var scopeType = TypeSpec.classBuilder("Scope")
            .addModifiers(Modifier.STATIC, Modifier.SEALED, Modifier.ABSTRACT)
            .addJavadoc("One transaction this provider demarcates: the outermost transaction, the savepoint a\n"
                + "deferred-rollback field is, or a nested scope that joined the outermost one. Compared by\n"
                + "identity; every arm lives in this compilation unit, so the sealed class needs no\n"
                + "{@code permits} clause. The state below is only ever set on the outermost scope.\n")
            .addField(FieldSpec.builder(boolean.class, "rollbackOnly")
                .addJavadoc("Whether a joined scope rolled back: the scope can no longer commit.\n").build())
            .addField(FieldSpec.builder(boolean.class, "consumerFailure")
                .addJavadoc("Whether the failed joined scope was opened by a consumer's code, not graphitron's.\n").build())
            .addField(FieldSpec.builder(Throwable.class, "cause")
                .addJavadoc("The first failure of a consumer's joined scope, for the report; may be null.\n").build())
            .build();
        var topLevelType = TypeSpec.classBuilder("TopLevel")
            .addModifiers(Modifier.STATIC, Modifier.FINAL)
            .superclass(scope)
            .addJavadoc("A top-level transaction under {@link CommitPolicy#COMMIT}: opened by turning\n"
                + "autocommit off, closed by {@code settle}.\n")
            .build();
        var savepointedType = TypeSpec.classBuilder("Savepointed")
            .addModifiers(Modifier.STATIC, Modifier.FINAL)
            .superclass(scope)
            .addJavadoc("A field under {@link CommitPolicy#ROLLBACK_ONLY}: closed by releasing or rolling back\n"
                + "to its savepoint. The only savepoint this provider takes.\n")
            .addField(FieldSpec.builder(SAVEPOINT, "savepoint", Modifier.PRIVATE, Modifier.FINAL).build())
            .addMethod(MethodSpec.constructorBuilder()
                .addParameter(SAVEPOINT, "savepoint")
                .addStatement("this.savepoint = savepoint")
                .build())
            .addMethod(MethodSpec.methodBuilder("savepoint")
                .returns(SAVEPOINT)
                .addStatement("return savepoint")
                .build())
            .build();

        var joinedType = TypeSpec.classBuilder("Joined")
            .addModifiers(Modifier.STATIC, Modifier.FINAL)
            .superclass(scope)
            .addJavadoc("A nested scope that joined the outermost transaction: no JDBC state, so it takes no\n"
                + "savepoint and cannot fail to open. {@code own} is whether graphitron's own fetcher\n"
                + "opened it.\n")
            .addField(FieldSpec.builder(boolean.class, "own", Modifier.FINAL).build())
            .addMethod(MethodSpec.constructorBuilder()
                .addParameter(boolean.class, "own")
                .addStatement("this.own = own")
                .build())
            .build();

        return TypeSpec.classBuilder(CLASS_NAME)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(TRANSACTION_PROVIDER)
            .addJavadoc("Custom jOOQ {@link $T} over one pinned connection: the one seam every\n"
                + "mutation transaction boundary routes through. Reimplemented from scratch (jOOQ's\n"
                + "{@code DefaultTransactionProvider} is {@code final} on commit) so\n"
                + "{@link CommitPolicy#ROLLBACK_ONLY} can suppress a commit. See\n"
                + "{@code GraphitronTransactionProviderGenerator} for the full contract.\n", TRANSACTION_PROVIDER)
            .addType(commitPolicyEnum)
            .addType(scopeType)
            .addType(topLevelType)
            .addType(savepointedType)
            .addType(joinedType)
            .addType(preCommitInterface)
            .addType(autocommitWritesType)
            .addField(scopeKeyField)
            .addField(ownScopeKeyField)
            .addField(connectionField)
            .addField(policyField)
            .addField(consumerJoinField)
            .addField(autocommitWriteField)
            .addField(scopesField)
            .addField(preCommitField)
            .addMethod(canonicalConstructor)
            .addMethod(of)
            .addMethod(owned)
            .addMethod(isOwn)
            .addMethod(begin)
            .addMethod(commit)
            .addMethod(rollback)
            .addMethod(beforeOutermostCommit)
            .addMethod(requireOutboxDialect)
            .addMethod(warningAutocommitWrites)
            .addMethod(transactionWrote)
            .addMethod(open)
            .addMethod(join)
            .addMethod(end)
            .addMethod(close)
            .addMethod(innermost)
            .addMethod(markRollbackOnly)
            .addMethod(reportConsumerJoin)
            .addMethod(caller)
            .addMethod(releaseSavepoint)
            .addMethod(settle)
            .build();
    }
}
