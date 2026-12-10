package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;

/**
 * The {@code $project} call's spellings that take no command: the method's name, the level a fetched
 * field's selection is grouped at, and the call over an already-grouped selection. One emitted method
 * per projection unit, grouped selection in ({@code Map<String, List<SelectedField>>}) and select list
 * out; every grouped map is built by the generated {@code SelectionOccurrences} adapters. The
 * {@code env} argument is the enclosing fetcher's environment, in scope as {@code env} at every
 * consumer.
 *
 * <p>Here in {@code emit} so a store-reading emitter and the walk's renderers call a projection one
 * way; {@code render.ProjectionCall} keeps the forms that read a command and delegates to these.
 */
public final class ProjectionCalls {

    /**
     * The projection method's name. The {@code $} prefix can never collide with a GraphQL field
     * name ({@code /[_A-Za-z][_0-9A-Za-z]*&#47;} by spec).
     */
    public static final String METHOD_NAME = "$project";

    /**
     * Where a launcher's unit fields sit relative to the fetched field: a connection's unit fields sit
     * at its node level ({@code edges.node} and {@code nodes}, merged), every other launcher's are the
     * fetched field's immediate children. A connection launcher reading the immediate children would
     * see only {@code edges} / {@code nodes} / {@code pageInfo}, match no arm, and silently project the
     * row-present sentinel, which is why the scope is never spelled by hand.
     */
    public enum SelectionScope {
        OWN_FIELDS("ownFields"),
        CONNECTION_NODES("connectionNodes");

        private final String adapter;

        SelectionScope(String adapter) {
            this.adapter = adapter;
        }

        /** The scope for an emitter that branches on whether the launcher returns a connection. */
        public static SelectionScope of(boolean connection) {
            return connection ? CONNECTION_NODES : OWN_FIELDS;
        }

        /** The generated {@code SelectionOccurrences} adapter grouping a selection at this level. */
        public String adapter() {
            return adapter;
        }
    }

    private ProjectionCalls() {}

    /**
     * {@code SelectionOccurrences.<scope>(env.getSelectionSet())}: the fetched field's selection,
     * grouped at the level its unit fields sit at.
     */
    public static CodeBlock envSelection(ClassName selectionOccurrences, SelectionScope scope) {
        return CodeBlock.of("$T.$L(env.getSelectionSet())", selectionOccurrences, scope.adapter());
    }

    /**
     * The row gate a caller hands an anchor unit when no participant of a discriminated fold is
     * calling it: {@code DSL.noCondition()}, which jOOQ drops from every {@code and}, so the unit
     * renders the SQL it renders ungated.
     */
    public static final CodeBlock NO_ROW_GATE = CodeBlock.of("$T.noCondition()", ClassName.get("org.jooq.impl", "DSL"));

    /**
     * {@code <Unit>.$project(<grouped>, <table>, env, <rowGate>)} for an already-grouped map expression:
     * a table-bound type's anchor unit, which ANDs {@code rowGate}, a predicate on the row
     * {@code table} names, into each correlated read whose alias the type owns. A discriminated fold
     * hands a participant its discriminator equality; every other caller hands {@link #NO_ROW_GATE}.
     */
    public static CodeBlock fromGrouped(ClassName unitClass, CodeBlock groupedExpr, CodeBlock tableExpr,
            CodeBlock rowGate) {
        return fromGrouped(unitClass, groupedExpr, tableExpr, rowGate, false);
    }

    /** {@link #fromGrouped(ClassName, CodeBlock, CodeBlock, CodeBlock)} appending {@code dsl} for a callee that takes it. */
    public static CodeBlock fromGrouped(ClassName unitClass, CodeBlock groupedExpr, CodeBlock tableExpr,
            CodeBlock rowGate, boolean takesDsl) {
        return CodeBlock.of("$T.$L($L, $L, env, $L$L)",
            unitClass, METHOD_NAME, groupedExpr, tableExpr, rowGate, dslTail(takesDsl));
    }

    /**
     * {@code <Unit>.$project(<grouped>, <table>, env)} for a {@code @pivot} projection's unit, which
     * reads only the attribute rows its caller correlated and so takes no row gate.
     */
    public static CodeBlock pivotFromGrouped(ClassName unitClass, CodeBlock groupedExpr, CodeBlock tableExpr) {
        return CodeBlock.of("$T.$L($L, $L, env)", unitClass, METHOD_NAME, groupedExpr, tableExpr);
    }

    /**
     * The trailing {@code , dsl} argument of a {@code $project} call whose callee takes the
     * executing {@code DSLContext}: the connection a session-reading condition reads the handle
     * off. Last on every form, after the alias path a nested unit takes and the row gate an anchor unit takes.
     */
    public static String dslTail(boolean takesDsl) {
        return takesDsl ? ", dsl" : "";
    }

    /** The generated {@code <outputPackage>.util.SelectionOccurrences} runtime scaffold. */
    public static ClassName selectionOccurrencesClass(String outputPackage) {
        return ClassName.get(outputPackage + ".util", "SelectionOccurrences");
    }
}
