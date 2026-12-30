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
 * Two kinds of transaction reach the provider: the ones graphitron opens for mutation fields, which
 * write, and the ones a {@code @service} opens itself on the context it was handed, a Query field's
 * included. Graphitron's own reads run in autocommit and never reach it. {@code CommitPolicy} is global provider
 * configuration, never site-declared: {@code COMMIT} persists a successful top-level transaction; {@code ROLLBACK_ONLY}
 * (the dev-execution mode) defers one operation transaction across field settles, savepoint-scoping each
 * field, so the read-back that follows a field's early commit, and every later field, observes the
 * uncommitted write, and the whole transaction is discarded by {@code PinnedConnection#release} at operation
 * completion. A site opens a transaction; it does not get to choose
 * commit-versus-rollback. Session identity stays orthogonal: the provider knows nothing about
 * hooks, handles, or payloads, and identity survives settles because the mount ran in autocommit
 * as its own committed transaction, not because anything here defends it. What it does run is what
 * its scopes were given: the step a scope began, and the after-commit actions registered on it.
 *
 * <h2>Graphitron asserts the transaction mode it settles into</h2>
 * The provider runs over a connection graphitron owns for the operation, so autocommit-on is the
 * resting state it asserts after closing a top-level transaction, whatever preceded it; there is
 * no prior mode to capture and restore, because the pool's configuration is not an input to a
 * connection graphitron holds. The two surviving {@code getAutoCommit()} reads interrogate state
 * graphitron itself asserted ({@code begin}'s deferred-rollback reopen guard, and
 * {@code PinnedConnection.release}'s open-transaction detection), never a mode to preserve.
 *
 * <h2>Properties are set on the transaction, never on the connection</h2>
 * jOOQ leaves the read-only and isolation properties a caller passes to {@code transactionResult} to
 * the provider, so one that did not read them would hand out an ordinary transaction in silence.
 * {@code begin} reads them once into {@code Asked}, before any call on the connection, and refuses
 * there what it cannot carry out: any property on a database other than PostgreSQL, and a property it
 * does not know, the interface being open. The rest is sent as {@code SET TRANSACTION} in the scope
 * just recorded, which PostgreSQL ends with that scope, a savepoint included, so nothing is captured,
 * put back or left behind. The isolation level is sent first, before the step's message, PostgreSQL
 * taking a level only before a transaction's first statement; read-only is sent after it, so the
 * message can still be written. PostgreSQL itself decides whether an open transaction has the level
 * asked for. Of several levels in one call jOOQ hands on the first alone, so the provider never sees
 * that there were more. The JDBC setters are not used: they outlive the transaction, throw inside an open one, and
 * JDBC lets a driver treat read-only as a hint.
 *
 * <p>jOOQ has these properties from 3.21, and a consumer may run an older one, so the emitted class
 * looks {@code TransactionContext.properties()} up by reflection, and knows the two properties by the
 * names of their enums. When 3.21 becomes the minimum, {@code asked} reads them directly.
 *
 * <h2>Every close names the scope its open recorded</h2>
 * The provider keeps a stack of open scopes: the outermost one, a {@code TopLevel} transaction or (under
 * {@code ROLLBACK_ONLY}) a {@code Savepointed} one, and above it the {@code Savepointed} scopes
 * nested transactions took. It ties every close to its open through jOOQ's per-call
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
 * settles. A jOOQ transaction opened while a scope is open takes a savepoint, as under jOOQ's
 * default provider: its commit releases the savepoint and its rollback rolls back to it, so code
 * that catches a nested failure carries on in a usable transaction with only the nested writes
 * undone. Graphitron's own generated writes take none: they go through {@code inTransaction},
 * which runs them in the open scope rather than opening one.
 * Savepoint release is skipped where the driver does not implement it (Oracle), since an
 * unreleased marker dies with the enclosing transaction; no other release failure is hidden,
 * because a swallowed release over an aborted transaction turns into a silent rollback at the
 * enclosing commit.
 *
 * <h2>A step as each outermost transaction opens and closes</h2>
 * A mutation field whose {@code @service} owns its transactions, in a build that configures
 * {@code @outbox} begin messages, has its begin message written first in each outermost transaction
 * its service opens on the {@code DSLContext} graphitron handed it. Its fetcher installs a step on
 * the provider for the length of the service call ({@code onOutermost}, restoring the previous step
 * in a {@code finally}). {@code begin} calls the step's {@code outermostBegun} once the outermost scope
 * is recorded, when autocommit is off (or, under {@code ROLLBACK_ONLY}, the outermost scope's savepoint
 * is set), before the provider hands the transaction to the service, and records the step on that
 * scope. If it throws, {@code begin} throws with it, and jOOQ's follow-up rollback of the recorded
 * scope discards what it wrote; nothing of the service's has run in it. {@code outermostClosed} is
 * called on the step the scope recorded, from the one close every scope goes through, once the scope
 * is popped and before its after-commit actions run, so begun and closed pair by construction
 * whatever is installed by the time the scope closes. Under {@code ROLLBACK_ONLY} the outermost
 * scope is a savepoint, and its release reports {@code outermostClosed(true)}. A nested scope calls
 * neither. The carrier's own field scopes never run the step: they are opened through {@code open()},
 * not {@code begin}, so none records one.
 *
 * <h2>Actions after a real commit</h2>
 * {@code afterCommit} registers an action on the innermost open scope. A savepoint's release hands
 * its actions to the scope below and its rollback drops them; a top-level scope runs its own once it
 * committed, was popped and reported to its step, in registration order, each through the runner the
 * carrier hands the constructor, which is {@code ErrorRouter}'s one containment, so a throw is one
 * ERROR line and the rest still run. Handed in rather than called, so the provider's bodies keep
 * depending only on the JDK and jOOQ. They are a
 * list on the scope rather than a step because the two answer different events: under
 * {@code ROLLBACK_ONLY} the outermost scope closes successfully as a savepoint release, which the
 * step must see and where nothing committed. So under {@code ROLLBACK_ONLY} every action is dropped as
 * it is registered, decided on the policy; under {@code COMMIT} with no scope open the write has
 * committed in autocommit, and the action runs at once. A commit whose autocommit re-assertion throws
 * leaves the scope open, and the rollback that follows drops its actions: they run at most once.
 *
 * <p>The same fetcher hands its service a {@code DSLContext} that names, through the carrier's
 * callback, the calling method of every jOOQ write run while no scope is open: a write that
 * commits on its own, with no begin message before it ({@code warningAutocommitWrites}).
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
    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName TRANSACTIONAL_CALLABLE = ClassName.get("org.jooq", "TransactionalCallable");
    private static final com.palantir.javapoet.TypeVariableName TYPE_VARIABLE = com.palantir.javapoet.TypeVariableName.get("T");
    private static final ClassName CONSUMER = ClassName.get("java.util.function", "Consumer");
    private static final ClassName STACK_WALKER = ClassName.get("java.lang", "StackWalker");
    private static final ClassName STACK_FRAME = ClassName.get("java.lang", "StackWalker", "StackFrame");
    private static final ClassName EXECUTE_LISTENER = ClassName.get("org.jooq", "ExecuteListener");
    private static final ClassName EXECUTE_CONTEXT = ClassName.get("org.jooq", "ExecuteContext");
    private static final ClassName EXECUTE_TYPE = ClassName.get("org.jooq", "ExecuteType");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName OBJECTS = ClassName.get("java.util", "Objects");
    private static final ClassName STATEMENT = ClassName.get("java.sql", "Statement");
    private static final ClassName METHOD = ClassName.get("java.lang.reflect", "Method");
    private static final ClassName SQL_DIALECT = ClassName.get("org.jooq", "SQLDialect");

    /** The nested interface a step run as each outermost transaction opens and closes is. */
    private static final String OUTERMOST_STEP_INTERFACE_NAME = no.sikt.graphitron.emit.OwnedScope.OUTERMOST_STEP_INTERFACE_NAME;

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
        var scopeDeque = ParameterizedTypeName.get(DEQUE, scope);
        var stepType = self.nestedClass(OUTERMOST_STEP_INTERFACE_NAME);
        var autocommitWrites = self.nestedClass("AutocommitWrites");

        var asked = self.nestedClass("Asked");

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

        var callable = ParameterizedTypeName.get(TRANSACTIONAL_CALLABLE, TYPE_VARIABLE);
        var inTransaction = MethodSpec.methodBuilder("inTransaction")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addTypeVariable(TYPE_VARIABLE)
            .returns(TYPE_VARIABLE)
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(callable, "body")
            .addStatement("$T provider = of(dsl)", self)
            .beginControlFlow("if (provider == null || provider.scopes.isEmpty())")
            .addStatement("return dsl.transactionResult(body)")
            .endControlFlow()
            .addComment("A scope is open: graphitron's own write runs in it and takes no savepoint.")
            .beginControlFlow("try")
            .addStatement("return body.run(dsl.configuration())")
            .nextControlFlow("catch ($T | $T e)", RuntimeException.class, Error.class)
            .addStatement("throw e")
            .nextControlFlow("catch ($T e)", Throwable.class)
            .addComment("As DSLContext.transactionResult wraps a checked exception.")
            .addStatement("throw new $T($S, e)", DATA_ACCESS_EXCEPTION, "Rollback caused")
            .endControlFlow()
            .addJavadoc("The seam every generated fetcher runs its own transaction through. Inside a scope\n"
                + "already open on {@code dsl}'s provider, {@code body} runs in that scope directly, taking\n"
                + "no savepoint and making no JDBC call, and its exception propagates as\n"
                + "{@code transactionResult} would throw it. Otherwise, with no scope open or on a provider\n"
                + "graphitron does not own, it is {@code dsl.transactionResult(body)}.\n"
                + "@param dsl  the context the fetcher writes on\n"
                + "@param body the write\n"
                + "@return what {@code body} returns\n")
            .build();

        var autocommitWriteField = FieldSpec.builder(ParameterizedTypeName.get(CONSUMER, ClassName.get(String.class)),
                "autocommitWrite", Modifier.PRIVATE, Modifier.FINAL)
            .addJavadoc("Told the calling method of every jOOQ write run on a {@link #warningAutocommitWrites}\n"
                + "context while no scope is open, so the carrier can warn once per method that the write\n"
                + "committed on its own, with no {@code @outbox} begin message before it.\n")
            .build();

        var runnerType = ParameterizedTypeName.get(CONSUMER, ClassName.get(Runnable.class));
        var afterCommitRunnerField = FieldSpec.builder(runnerType, "afterCommitRunner", Modifier.PRIVATE, Modifier.FINAL)
            .addJavadoc("Runs one after-commit action, contained: the carrier hands in the one containment every\n"
                + "call into consumer code goes through, so a throw is one ERROR line and changes nothing\n"
                + "that has committed.\n")
            .build();

        var stepField = FieldSpec.builder(stepType, "outermost", Modifier.PRIVATE)
            .addJavadoc("What runs as each outermost transaction opens and closes, or {@code null}; set only\n"
                + "around a call whose service owns its transactions.\n")
            .build();

        var canonicalConstructor = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(CONNECTION, "connection")
            .addParameter(commitPolicy, "commitPolicy")
            .addParameter(ParameterizedTypeName.get(CONSUMER, ClassName.get(String.class)), "autocommitWrite")
            .addParameter(runnerType, "afterCommitRunner")
            .addStatement("this.connection = connection")
            .addStatement("this.commitPolicy = commitPolicy")
            .addStatement("this.autocommitWrite = autocommitWrite")
            .addStatement("this.afterCommitRunner = afterCommitRunner")
            .addJavadoc("Builds a provider over the pinned {@code connection} applying {@code commitPolicy}\n"
                + "to every top-level transaction it demarcates. One instance per pinned connection,\n"
                + "constructed inside the carrier entry that owns the connection's one cached\n"
                + "{@code DSLContext}, so this instance's scope stack is the only record of open\n"
                + "transactions on that connection. {@code autocommitWrite} receives the calling method\n"
                + "of each write run outside any scope on a context {@link #warningAutocommitWrites}\n"
                + "handed out. {@code afterCommitRunner} runs each after-commit action, containing a\n"
                + "throw.\n")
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

        var onOutermost = MethodSpec.methodBuilder("onOutermost")
            .addModifiers(Modifier.PUBLIC)
            .returns(stepType)
            .addParameter(stepType, "step")
            .addStatement("$T previous = outermost", stepType)
            .addStatement("outermost = step")
            .addStatement("return previous")
            .addJavadoc("Sets what runs as each outermost transaction opens and closes: a service-controlled\n"
                + "field's {@code @outbox} begin message. The fetcher sets it before the service call and\n"
                + "restores the previous step in a {@code finally}.\n"
                + "@param step the step, or {@code null} for none\n"
                + "@return the step it replaces\n")
            .build();

        var afterCommit = MethodSpec.methodBuilder("afterCommit")
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class)
            .addParameter(Runnable.class, "action")
            .addStatement("$T.requireNonNull(action, $S)", OBJECTS, "action")
            .beginControlFlow("if (commitPolicy == $T.ROLLBACK_ONLY)", commitPolicy)
            .addComment("Nothing commits. Decided on the policy, not the stack: once a field's savepoint")
            .addComment("closed the stack is empty while the operation transaction stays open, to be")
            .addComment("discarded by PinnedConnection.release.")
            .addStatement("return")
            .endControlFlow()
            .addStatement("$T innermost = scopes.peek()", scope)
            .beginControlFlow("if (innermost == null)")
            .addComment("Under COMMIT an empty stack is autocommit: the write it follows has committed.")
            .addStatement("afterCommitRunner.accept(action)")
            .nextControlFlow("else")
            .addStatement("innermost.actions.add(action)")
            .endControlFlow()
            .addJavadoc("Runs {@code action} once the transaction it is registered in has really committed. It\n"
                + "joins the innermost open scope's actions: a savepoint's are handed to the scope below as\n"
                + "it is released and dropped as it rolls back, and a top-level scope runs its own, in\n"
                + "registration order, after its commit. Under {@code COMMIT} with no scope open it runs at\n"
                + "once. Under {@link CommitPolicy#ROLLBACK_ONLY} it is dropped, wherever it is registered.\n"
                + "@param action what to run after the commit\n")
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
            .addComment("it open across field settles and early commits, so later reads observe the writes; each")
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
                "A scope is already open: only the outermost scope is opened here, a nested one by begin")
            .endControlFlow()
            .addComment("Every JDBC call succeeded: only now does the provider's state change.")
            .addStatement("scopes.push(opened)")
            .addStatement("return opened")
            .addJavadoc("Opens the outermost scope, all or nothing: the JDBC calls run first and the scope is\n"
                + "pushed only once they all succeeded, so a failed open leaves the stack as it was. A\n"
                + "scope opened while another is open takes a savepoint instead ({@link #nest}).\n"
                + "Package-private: {@code begin} records the scope on jOOQ's context, and the connection\n"
                + "carrier holds a mutation field's scope itself and hands it back to {@link #end}.\n")
            .build();

        var nest = MethodSpec.methodBuilder("nest")
            .addModifiers(Modifier.PRIVATE)
            .returns(scope)
            .addException(SQL_EXCEPTION)
            .addStatement("$T opened = new $T(connection.setSavepoint())", scope, savepointed)
            .addComment("The savepoint was taken: only now does the provider's state change.")
            .addStatement("scopes.push(opened)")
            .addStatement("return opened")
            .addJavadoc("Opens a nested scope, all or nothing: a savepoint in the open transaction, pushed only\n"
                + "once it was taken. A refused savepoint (inside an aborted PostgreSQL transaction) leaves\n"
                + "the stack as it was, so jOOQ's follow-up rollback has no scope to close and the\n"
                + "enclosing one stays open.\n")
            .build();

        var begin = MethodSpec.methodBuilder("begin")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class)
            .addParameter(TRANSACTION_CONTEXT, "ctx")
            .addComment("Refused here, before any call on the connection, where the answer is known.")
            .addStatement("$T asked = asked(ctx)", asked)
            .addStatement("boolean outermostScope = scopes.isEmpty()")
            .addStatement("$T opened", scope)
            .beginControlFlow("try")
            .addStatement("opened = outermostScope ? open() : nest()")
            .nextControlFlow("catch ($T e)", SQL_EXCEPTION)
            .addStatement("throw new $T($S, e)", DATA_ACCESS_EXCEPTION, "Could not begin transaction")
            .endControlFlow()
            .addStatement("ctx.data($L, opened)", SCOPE_KEY)
            .beginControlFlow("if (asked.isolation() != null)")
            .addComment("The database takes a level only before the transaction's first statement, so ahead of")
            .addComment("the step. The scope is recorded, so jOOQ's rollback of it follows a refusal.")
            .addStatement("isolate(asked.isolation(), outermostScope)")
            .endControlFlow()
            .beginControlFlow("if (outermostScope && outermost != null)")
            .addComment("The scope records the step it began, so its close reports to that step whatever is")
            .addComment("installed by then. Recorded first, so a throw here is followed by jOOQ's rollback of")
            .addComment("this scope, which discards what the step wrote and reports it closed uncommitted.")
            .addStatement("opened.step = outermost")
            .addStatement("outermost.outermostBegun($T.using(ctx.configuration()))", DSL)
            .endControlFlow()
            .beginControlFlow("if (asked.readOnly())")
            .addComment("Last, so the step could write.")
            .beginControlFlow("try")
            .addStatement("set($S)", "READ ONLY")
            .nextControlFlow("catch ($T e)", SQL_EXCEPTION)
            .addStatement("throw new $T($S, e)", DATA_ACCESS_EXCEPTION,
                "Could not make the transaction read-only, as Readonly.READONLY asks")
            .endControlFlow()
            .endControlFlow()
            .addJavadoc("Opens the outermost scope on an empty stack, and a savepoint on any other. Once an\n"
                + "outermost scope is recorded, the installed step's {@code outermostBegun} runs in it, and\n"
                + "the scope keeps the step, so its close reports to the step that began it. The isolation\n"
                + "level the caller asked for is set before the step, and read-only after it; both end with\n"
                + "the scope. What cannot be given throws, and nothing of the caller's has run.\n")
            .build();

        var askedType = TypeSpec.recordBuilder("Asked")
            .addModifiers(Modifier.PRIVATE)
            .recordConstructor(MethodSpec.constructorBuilder()
                .addParameter(String.class, "isolation")
                .addParameter(boolean.class, "readOnly")
                .build())
            .addJavadoc("What a caller asked of the transaction it opens: an isolation level by the name of its\n"
                + "jOOQ constant, or {@code null} for none, and whether it is read-only.\n")
            .build();

        var propertiesField = FieldSpec.builder(METHOD, "PROPERTIES", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .initializer("lookUpProperties()")
            .addJavadoc("{@code TransactionContext.properties()}, or {@code null} on a jOOQ older than 3.21, whose\n"
                + "callers have no property to pass. Looked up by reflection so this class compiles and runs\n"
                + "on both.\n")
            .build();

        var lookUpProperties = MethodSpec.methodBuilder("lookUpProperties")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(METHOD)
            .beginControlFlow("try")
            .addStatement("return $T.class.getMethod($S)", TRANSACTION_CONTEXT, "properties")
            .nextControlFlow("catch ($T olderThanTheProperties)", NoSuchMethodException.class)
            .addStatement("return null")
            .endControlFlow()
            .build();

        var askedMethod = MethodSpec.methodBuilder("asked")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(asked)
            .addParameter(TRANSACTION_CONTEXT, "ctx")
            .addStatement("$T isolation = null", String.class)
            .addStatement("boolean readOnly = false")
            .beginControlFlow("if (PROPERTIES == null)")
            .addStatement("return new $T(isolation, readOnly)", asked)
            .endControlFlow()
            .addStatement("$T<?> properties", Iterable.class)
            .beginControlFlow("try")
            .addStatement("properties = ($T<?>) PROPERTIES.invoke(ctx)", Iterable.class)
            .nextControlFlow("catch ($T e)", ReflectiveOperationException.class)
            .addStatement("throw new $T($S, e)", DATA_ACCESS_EXCEPTION,
                "Could not read which properties the transaction was asked for")
            .endControlFlow()
            .beginControlFlow("for ($T property : properties)", Object.class)
            .addStatement("$T name = property instanceof $T<?> e ? e.getDeclaringClass().getName() + $S + e.name()"
                + " : property.getClass().getName()", String.class, Enum.class, ".")
            .beginControlFlow("if (ctx.dialect().family() != $T.POSTGRES)", SQL_DIALECT)
            .addStatement("throw new $T($S + name + $S + ctx.dialect() + $S)", DATA_ACCESS_EXCEPTION,
                "The transaction was asked for ", ", which Graphitron can give on PostgreSQL only, and this is ",
                ". Open it without the property.")
            .endControlFlow()
            .beginControlFlow("if (name.equals($S))", "org.jooq.Readonly.READONLY")
            .addStatement("readOnly = true")
            .nextControlFlow("else if (name.startsWith($S))", "org.jooq.Isolation.")
            .addStatement("isolation = name.substring($S.length())", "org.jooq.Isolation.")
            .nextControlFlow("else")
            .addStatement("throw new $T($S + name + $S)", DATA_ACCESS_EXCEPTION,
                "The transaction was asked for ", ", a property Graphitron does not know how to give."
                    + " Open it without the property.")
            .endControlFlow()
            .endControlFlow()
            .addStatement("return new $T(isolation, readOnly)", asked)
            .addJavadoc("Reads what {@code ctx}'s caller asked for, refusing what cannot be given on any scope.\n"
                + "The two properties are known by name, since a jOOQ older than 3.21 has neither type.\n")
            .build();

        var isolate = MethodSpec.methodBuilder("isolate")
            .addModifiers(Modifier.PRIVATE)
            .returns(void.class)
            .addParameter(String.class, "isolation")
            .addParameter(boolean.class, "outermostScope")
            .beginControlFlow("try")
            .addStatement("set($S + isolation.replace('_', ' '))", "ISOLATION LEVEL ")
            .nextControlFlow("catch ($T e)", SQL_EXCEPTION)
            .addStatement("$T asked = $S + isolation + $S", String.class,
                "The transaction was asked for Isolation.", ", and ")
            .beginControlFlow("if (!$S.equals(e.getSQLState()))", "25001")
            .addStatement("throw new $T(asked + $S, e)", DATA_ACCESS_EXCEPTION, "the database refused it")
            .endControlFlow()
            .beginControlFlow("if (outermostScope)")
            .addComment("Outermost and still inside a transaction: only the discarded one of dev mode.")
            .addStatement("throw new $T(asked + $S, e)", DATA_ACCESS_EXCEPTION,
                "the dev mode that discards every write runs it inside the operation's one transaction, which has"
                    + " another level. It is given where writes are committed.")
            .endControlFlow()
            .addStatement("throw new $T(asked + $S, e)", DATA_ACCESS_EXCEPTION,
                "it was opened inside a transaction that has another level. The level is set where the outermost"
                    + " transaction opens; on a mutation field, the method opens that itself where its @service says"
                    + " transactionControl: SERVICE.")
            .endControlFlow()
            .addJavadoc("Sets the isolation level of the open transaction. PostgreSQL takes the level the\n"
                + "transaction already has anywhere, and any level before its first statement; otherwise it\n"
                + "refuses with SQLState {@code 25001}, which is said in the caller's terms.\n")
            .build();

        var set = MethodSpec.methodBuilder("set")
            .addModifiers(Modifier.PRIVATE)
            .returns(void.class)
            .addParameter(String.class, "mode")
            .addException(SQL_EXCEPTION)
            .beginControlFlow("try ($T statement = connection.createStatement())", STATEMENT)
            .addStatement("statement.execute($S + mode)", "SET TRANSACTION ")
            .endControlFlow()
            .addJavadoc("Sets a mode of the innermost open scope, which ends with it: a savepoint's release and\n"
                + "its rollback both give the enclosing transaction its own mode back.\n")
            .build();

        var close = MethodSpec.methodBuilder("close")
            .addModifiers(Modifier.PRIVATE)
            .returns(void.class)
            .addParameter(scope, "closing")
            .addParameter(boolean.class, "failed")
            .addException(SQL_EXCEPTION)
            .beginControlFlow("if (failed)")
            .addComment("Removed first, so a failed JDBC call leaves nothing to close twice; a failed")
            .addComment("top-level rollback is left to PinnedConnection.release, whose open-transaction")
            .addComment("detection covers it. The scope's after-commit actions go with it.")
            .addStatement("scopes.pop()")
            .beginControlFlow("try")
            .beginControlFlow("if (closing instanceof $T sp)", savepointed)
            .addComment("A nested scope or a deferred-rollback field: discard exactly this scope's writes")
            .addComment("and keep the enclosing (or operation) transaction open and usable.")
            .addStatement("connection.rollback(sp.savepoint())")
            .nextControlFlow("else")
            .addStatement("settle(true)")
            .endControlFlow()
            .nextControlFlow("finally")
            .beginControlFlow("if (closing.step != null)")
            .addStatement("closing.step.outermostClosed(false)")
            .endControlFlow()
            .endControlFlow()
            .addStatement("return")
            .endControlFlow()
            .beginControlFlow("if (closing instanceof $T sp)", savepointed)
            .addComment("Release the marker; the enclosing (or operation) transaction stays open.")
            .addStatement("releaseSavepoint(sp.savepoint())")
            .nextControlFlow("else")
            .addComment("Top-level: the commit, then autocommit re-asserted.")
            .addStatement("settle(false)")
            .endControlFlow()
            .addComment("Removed only once the close succeeded: a throw above leaves the scope open for the")
            .addComment("rollback that follows, which drops its actions.")
            .addStatement("scopes.pop()")
            .beginControlFlow("if (closing.step != null)")
            .addStatement("closing.step.outermostClosed(true)")
            .endControlFlow()
            .beginControlFlow("if (closing instanceof $T)", savepointed)
            .addComment("Released, not committed: the actions wait for the scope below. Under COMMIT there")
            .addComment("always is one, the bottom of the stack being top-level; under ROLLBACK_ONLY no")
            .addComment("scope holds an action (afterCommit drops them).")
            .beginControlFlow("if (!closing.actions.isEmpty())")
            .addStatement("scopes.peek().actions.addAll(closing.actions)")
            .endControlFlow()
            .nextControlFlow("else")
            .addComment("Committed, and graphitron's own record of it settled: now the consumer's actions.")
            .beginControlFlow("for ($T action : closing.actions)", Runnable.class)
            .addStatement("afterCommitRunner.accept(action)")
            .endControlFlow()
            .endControlFlow()
            .addJavadoc("Closes {@code closing}, the innermost open scope, and settles everything it owes: the one\n"
                + "close {@code commit}, {@code rollback} and {@link #end} all reach. On success the scope\n"
                + "releases its savepoint or commits, is removed, reports to the step it began, and then hands\n"
                + "its after-commit actions to the scope below (a savepoint) or runs them (a commit). A throw\n"
                + "from the release or the commit leaves it open for the rollback that follows. On failure it\n"
                + "is removed first, rolls back to its savepoint or rolls back, reports to its step even when\n"
                + "the rollback throws, and drops its actions.\n")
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
            .beginControlFlow("try")
            .addStatement("close(closing, false)")
            .nextControlFlow("catch ($T e)", SQL_EXCEPTION)
            .addStatement("throw new $T($S, e)", DATA_ACCESS_EXCEPTION, "Could not commit transaction")
            .nextControlFlow("finally")
            .addComment("The context entry goes with the scope: when the commit threw, the scope is still open")
            .addComment("and the rollback jOOQ issues next for the same context closes it exactly once.")
            .beginControlFlow("if (scopes.peek() != closing)")
            .addStatement("ctx.data().remove($L)", SCOPE_KEY)
            .endControlFlow()
            .endControlFlow()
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

        var stepInterface = TypeSpec.interfaceBuilder(OUTERMOST_STEP_INTERFACE_NAME)
            .addModifiers(Modifier.PUBLIC)
            .addJavadoc("What runs as each outermost transaction opens and closes.\n")
            .addMethod(MethodSpec.methodBuilder("outermostBegun")
                .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                .returns(void.class)
                .addParameter(DSL_CONTEXT, "tx")
                .addJavadoc("Runs first in an outermost transaction, before the transaction is handed on.\n"
                    + "@param tx the transaction just opened\n")
                .build())
            .addMethod(MethodSpec.methodBuilder("outermostClosed")
                .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                .returns(void.class)
                .addParameter(boolean.class, "committed")
                .addJavadoc("Runs once the outermost transaction committed or rolled back.\n"
                    + "@param committed whether it committed\n")
                .build())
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
            .addComment("Cleared whether or not the JDBC call succeeds, as close removes the scope first:")
            .addComment("nothing calls rollback for this scope again.")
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
            .addStatement("close(closing, failed)")
            .addJavadoc("Ends {@code closing} without a {@code TransactionContext}: the connection carrier's\n"
                + "close for a mutation field's scope, which it opened through {@link #open} and holds\n"
                + "itself. The same close as the jOOQ pair: a successful end removes the scope only once its\n"
                + "commit or release succeeded, so a throw leaves it open for {@code end(closing, true)}; a\n"
                + "failed end removes it first. Refuses a scope that is not innermost with\n"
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
                + "opened once and deferred across field settles (each field boundary is a savepoint, and a\n"
                + "field's early commit releases it), so read-backs and later fields observe the\n"
                + "uncommitted writes, and the whole transaction\n"
                + "is discarded when the pinned connection is released. Provider configuration, never\n"
                + "chosen per site.\n")
            .build();

        var scopeType = TypeSpec.classBuilder("Scope")
            .addModifiers(Modifier.STATIC, Modifier.SEALED, Modifier.ABSTRACT)
            .addJavadoc("One transaction this provider demarcates: the outermost transaction, or a savepoint\n"
                + "(a nested transaction, or a deferred-rollback field), with what its close owes. Compared\n"
                + "by identity; every arm lives in this compilation unit, so the sealed class needs no\n"
                + "{@code permits} clause.\n")
            .addField(FieldSpec.builder(stepType, "step", Modifier.PRIVATE)
                .addJavadoc("The step {@code begin} ran {@code outermostBegun} on as it opened this scope as the\n"
                    + "outermost one, or {@code null}: the step its close reports to.\n")
                .build())
            .addField(FieldSpec.builder(ParameterizedTypeName.get(LIST, ClassName.get(Runnable.class)), "actions",
                    Modifier.PRIVATE, Modifier.FINAL)
                .initializer("new $T<>()", ARRAY_LIST)
                .addJavadoc("The after-commit actions registered while this was the innermost scope, or handed\n"
                    + "to it as a savepoint above it was released, in registration order.\n")
                .build())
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
            .addJavadoc("A savepoint: a transaction nested in an open one, or a field under\n"
                + "{@link CommitPolicy#ROLLBACK_ONLY}. Closed by releasing or rolling back to its savepoint.\n")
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

        return TypeSpec.classBuilder(CLASS_NAME)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(TRANSACTION_PROVIDER)
            .addJavadoc("Custom jOOQ {@link $T} over one pinned connection: the one seam every\n"
                + "transaction boundary on that connection routes through. Reimplemented from scratch (jOOQ's\n"
                + "{@code DefaultTransactionProvider} is {@code final} on commit) so\n"
                + "{@link CommitPolicy#ROLLBACK_ONLY} can suppress a commit. See\n"
                + "{@code GraphitronTransactionProviderGenerator} for the full contract.\n", TRANSACTION_PROVIDER)
            .addType(commitPolicyEnum)
            .addType(scopeType)
            .addType(topLevelType)
            .addType(savepointedType)
            .addType(stepInterface)
            .addType(askedType)
            .addType(autocommitWritesType)
            .addField(scopeKeyField)
            .addField(propertiesField)
            .addField(connectionField)
            .addField(policyField)
            .addField(autocommitWriteField)
            .addField(afterCommitRunnerField)
            .addField(scopesField)
            .addField(stepField)
            .addMethod(canonicalConstructor)
            .addMethod(of)
            .addMethod(inTransaction)
            .addMethod(begin)
            .addMethod(commit)
            .addMethod(rollback)
            .addMethod(onOutermost)
            .addMethod(afterCommit)
            .addMethod(warningAutocommitWrites)
            .addMethod(askedMethod)
            .addMethod(lookUpProperties)
            .addMethod(isolate)
            .addMethod(set)
            .addMethod(open)
            .addMethod(nest)
            .addMethod(end)
            .addMethod(close)
            .addMethod(innermost)
            .addMethod(caller)
            .addMethod(releaseSavepoint)
            .addMethod(settle)
            .build();
    }
}
