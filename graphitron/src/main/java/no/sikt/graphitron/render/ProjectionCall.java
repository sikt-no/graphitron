package no.sikt.graphitron.render;

import no.sikt.graphitron.command.LauncherCommand;
import no.sikt.graphitron.command.ResultShape;
import no.sikt.graphitron.command.UnitRef;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import no.sikt.graphitron.emit.ProjectionCalls;
import no.sikt.graphitron.emit.ProjectionCalls.SelectionScope;

/**
 * The shared {@code $project} call-expression emitter every projection consumer reads: the
 * projection renderer's own nested descents and the launcher hosts (root and batched fetchers,
 * the polymorphic per-participant selects, the federation entity dispatch) all compose the call
 * through these shapes, so the call convention has one derivation and the launcher family has
 * one place to repoint.
 *
 * <p>One emitted method per projection unit, grouped selection in
 * ({@code Map<String, List<SelectedField>>}) and select list out. Every grouped map is built by
 * the generated {@code SelectionOccurrences} adapters, which group immediate children only: a
 * launcher reads the fetched field's selection through {@link SelectionScope} (the field's own
 * children, or the node level of a connection), and a nested descent reads one result-key
 * bucket through {@code mergeByResultKey}. The {@code env} argument is the enclosing fetcher's
 * environment, in scope as {@code env} at every consumer, threaded for request-scoped context
 * reads only. The spellings that take no command live in {@link ProjectionCalls}; the ones here
 * delegate to them.
 */
public final class ProjectionCall {

    /** The projection method's name; its one spelling is {@link ProjectionCalls#METHOD_NAME}. */
    public static final String METHOD_NAME = ProjectionCalls.METHOD_NAME;

    /** The scope a launcher returning {@code shape} reads its unit's fields at. */
    public static SelectionScope scopeOf(ResultShape shape) {
        return SelectionScope.of(shape instanceof ResultShape.Connection);
    }

    private ProjectionCall() {}

    /**
     * {@code <Unit>.$project(SelectionOccurrences.<scope>(env.getSelectionSet()), <table>, env, <rowGate>[, dsl])}
     * for a launcher row: the scaffold rides the command and the scope is the one its result
     * entails, and {@code dsl} is handed where the unit is among {@code sessionUnits}, the units of
     * the types the store states read the session ({@link no.sikt.graphitron.emit.ProjectionSessionQuery}).
     */
    public static CodeBlock fromLauncher(ClassName unitClass, String tableLocal, CodeBlock rowGate,
            LauncherCommand row, java.util.Set<UnitRef> sessionUnits) {
        return fromEnvSelection(unitClass, tableLocal, rowGate,
            className(row.selectionOccurrences()), scopeOf(row.result()),
            sessionUnits.stream().anyMatch(u -> u.fqcn().equals(unitClass.canonicalName())));
    }

    /**
     * {@code <Unit>.$project(SelectionOccurrences.<scope>(env.getSelectionSet()), <table>, env)} for a
     * launcher whose unit is a {@code @pivot} projection's, which takes no row gate.
     */
    public static CodeBlock pivotFromLauncher(ClassName unitClass, String tableLocal, LauncherCommand row) {
        return ProjectionCalls.pivotFromGrouped(unitClass,
            envSelection(className(row.selectionOccurrences()), scopeOf(row.result())),
            CodeBlock.of("$L", tableLocal));
    }

    /**
     * {@code <Unit>.$project(SelectionOccurrences.<scope>(env.getSelectionSet()), <table>, env, <rowGate>)}:
     * the entry for an emitter that holds the scaffold's class and the scope itself, appending
     * {@code dsl} for a callee whose {@code $project} takes the executing {@code dsl}
     * ({@code takesDsl}), which every consumer holds in scope as {@code dsl} when it builds the
     * statement.
     */
    public static CodeBlock fromEnvSelection(ClassName unitClass, String tableLocal, CodeBlock rowGate,
            ClassName selectionOccurrences, SelectionScope scope, boolean takesDsl) {
        return fromGrouped(unitClass, envSelection(selectionOccurrences, scope),
            CodeBlock.of("$L", tableLocal), rowGate, takesDsl);
    }

    /** {@link ProjectionCalls#envSelection}. */
    public static CodeBlock envSelection(ClassName selectionOccurrences, SelectionScope scope) {
        return ProjectionCalls.envSelection(selectionOccurrences, scope);
    }

    /**
     * {@code <Unit>.$project(SelectionOccurrences.mergeByResultKey(<occurrences>), <table>, env,
     * <rowGate>[, dsl])}: a descent into an anchor unit, appending {@code dsl} for a callee that
     * takes it.
     */
    public static CodeBlock fromOccurrences(UnitRef unit, CodeBlock occurrencesExpr, CodeBlock tableExpr,
            CodeBlock rowGate, String outputPackage, boolean takesDsl) {
        return CodeBlock.of("$T.$L($T.mergeByResultKey($L), $L, env, $L$L)",
            className(unit), METHOD_NAME, selectionOccurrencesClass(outputPackage), occurrencesExpr, tableExpr,
            rowGate, dslTail(takesDsl));
    }

    /**
     * {@code <Unit>.$project(SelectionOccurrences.mergeByResultKey(<occurrences>), <table>, env)}: a
     * descent into a {@code @pivot} projection's unit, which takes no row gate.
     */
    public static CodeBlock pivotFromOccurrences(UnitRef unit, CodeBlock occurrencesExpr, CodeBlock tableExpr,
            String outputPackage) {
        return CodeBlock.of("$T.$L($T.mergeByResultKey($L), $L, env)",
            className(unit), METHOD_NAME, selectionOccurrencesClass(outputPackage), occurrencesExpr, tableExpr);
    }

    /**
     * {@code <Unit>.$project(SelectionOccurrences.mergeByResultKey(<occurrences>), <table>, env,
     * <rkPath>[, dsl])}: the splice into a nested unit, which takes the alias path of the row it
     * writes into, and {@code dsl} after it for a callee that takes it.
     */
    public static CodeBlock spliced(UnitRef unit, CodeBlock occurrencesExpr, CodeBlock tableExpr,
            CodeBlock rkPathExpr, String outputPackage, boolean takesDsl) {
        return CodeBlock.of("$T.$L($T.mergeByResultKey($L), $L, env, $L$L)",
            className(unit), METHOD_NAME, selectionOccurrencesClass(outputPackage), occurrencesExpr,
            tableExpr, rkPathExpr, dslTail(takesDsl));
    }

    /** {@link ProjectionCalls#fromGrouped(ClassName, CodeBlock, CodeBlock, CodeBlock)}. */
    public static CodeBlock fromGrouped(ClassName unitClass, CodeBlock groupedExpr, CodeBlock tableExpr,
            CodeBlock rowGate) {
        return ProjectionCalls.fromGrouped(unitClass, groupedExpr, tableExpr, rowGate);
    }

    /** {@link ProjectionCalls#fromGrouped(ClassName, CodeBlock, CodeBlock, CodeBlock, boolean)}. */
    public static CodeBlock fromGrouped(ClassName unitClass, CodeBlock groupedExpr, CodeBlock tableExpr,
            CodeBlock rowGate, boolean takesDsl) {
        return ProjectionCalls.fromGrouped(unitClass, groupedExpr, tableExpr, rowGate, takesDsl);
    }

    private static String dslTail(boolean takesDsl) {
        return ProjectionCalls.dslTail(takesDsl);
    }

    /** {@link ProjectionCalls#selectionOccurrencesClass}. */
    public static ClassName selectionOccurrencesClass(String outputPackage) {
        return ProjectionCalls.selectionOccurrencesClass(outputPackage);
    }

    static ClassName className(UnitRef unit) {
        return ClassName.get(unit.packageName(), unit.simpleName());
    }
}
