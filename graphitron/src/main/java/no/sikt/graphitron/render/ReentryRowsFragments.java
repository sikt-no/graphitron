package no.sikt.graphitron.render;

import no.sikt.graphitron.emit.KeyedValues;
import no.sikt.graphitron.command.LaunchSource;
import no.sikt.graphitron.command.LauncherCommand;
import no.sikt.graphitron.command.ResultShape;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.rewrite.model.ParentCorrelation;
import no.sikt.graphitron.rewrite.model.SourceKey;

import java.util.List;

/**
 * The reentry companion's body fragments: the follow-up SELECT run against keys the entry point
 * captured, rendered from the row's {@link LaunchSource.Reentry} arm. A mutation's write
 * captures the keys through {@code RETURNING} and calls this companion. The companion resolves its correlation (the carried
 * {@link ParentCorrelation.OnLiftedSlots} fact) through one seam at two cardinalities: the list
 * arm renders the keys as a {@link KeyedValues} table, {@code VALUES (__idx__, key...)},
 * joined to the target over the correlation and ordered by its index so the payload aligns
 * one-to-one and in order with the keys the caller handed over; the single arm renders the legible degenerate, plain key equality,
 * with no VALUES table and no ORDER BY.
 *
 * <p>Deliberately no empty-input gate: the caller owns it. The write emitter has the no-match
 * guard (a single-row write with no match short-circuits before the call; a list write's
 * empty-input contract short-circuits before the transaction). So the companion is only ever
 * called with captured keys, and adding a gate here would duplicate a contract another emission
 * already owns.
 */
public final class ReentryRowsFragments {

    private ReentryRowsFragments() {}

    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName CONDITION = ClassName.get("org.jooq", "Condition");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName RESULT = ClassName.get("org.jooq", "Result");
    private static final ClassName LIST = ClassName.get("java.util", "List");

    /** Generated-local names for the list arm's VALUES-join primitive. */
    private static final String KEY_ROWS = "keyRows";
    private static final String KEYS_INPUT = "keysInput";

    /**
     * The companion's {@code keys} parameter type, derived from the row's one correlation fact
     * (the same fact each caller derives its key list from, so the assignment compatibility
     * across the generated call boundary is structural): the typed {@code RecordN} key row,
     * lifted to {@code Result} for the list shape.
     */
    public static TypeName keysType(LauncherCommand row) {
        var correlation = ((LaunchSource.Reentry) row.source()).correlation();
        TypeName keyRowType = SourceKey.keyElementType(
            new SourceKey.Wrap.Record(), correlation.columns());
        return row.result() instanceof ResultShape.RecordList
            ? ParameterizedTypeName.get(RESULT, keyRowType)
            : keyRowType;
    }

    /**
     * The companion's public payload type, a stated decision rather than a derivation quirk:
     * {@code List<Record>} for the list shape (the mapped {@code fetch(r -> r)} terminal's own
     * type, pinned by the SQL baselines and the compile spec) and {@code Record} for the single
     * shape. The other shapes are unrepresentable on a reentry row (the command constructor
     * rejects them).
     */
    public static TypeName valueTypeOf(LauncherCommand row) {
        return switch (row.result()) {
            case ResultShape.RecordList ignored -> ParameterizedTypeName.get(LIST, RECORD);
            case ResultShape.SingleRecord ignored -> RECORD;
            case ResultShape.Connection ignored -> throw new IllegalStateException(
                "a reentry companion never paginates; the command constructor rejects the pair");
        };
    }

    /**
     * The projected arm's body: the dsl declaration (the shell's fragment, the same
     * dsl-declaration carve-out the batched families consume), the table local, and the
     * key-restricted re-select through the projection unit's {@code $project}.
     */
    public static CodeBlock projectedBody(LauncherCommand row, LaunchSource.ProjectedReentry source,
            CodeBlock dslDeclaration) {
        var table = source.table();
        String tableLocal = TableLocal.name(table);
        var correlation = source.correlation();
        var select = ProjectionCall.fromLauncher(
            ClassName.get(source.projection().packageName(), source.projection().simpleName()),
            tableLocal, no.sikt.graphitron.emit.ProjectionCalls.NO_ROW_GATE, row);
        var b = CodeBlock.builder()
            .add(dslDeclaration)
            .add(TableLocal.declare(table));
        if (row.result() instanceof ResultShape.RecordList) {
            b.add(valuesJoinDecls(correlation))
                .add("return dsl.select($L)\n", select)
                .add("    .from($L)\n", tableLocal)
                .add("    .join($L).on($L)\n", KEYS_INPUT, keyed(correlation).on(KEYS_INPUT))
                .add("    .orderBy($L)\n", idxField())
                .add("    .fetch(r -> r);\n");
        } else {
            b.add("return dsl.select($L)\n", select)
                .add("    .from($L)\n", tableLocal)
                .add("    .where(").add(keyEquality(correlation)).add(")\n")
                .add("    .fetchOne(r -> r);\n");
        }
        return b.build();
    }

    /**
     * The discriminated arm's body: the same dsl declaration and key restriction, with the
     * borrowed {@link LaunchSource.DiscriminatedTable} payload's whole assembly as the
     * re-projection. The condition composition order is pin-arbitrated: the key restriction is
     * seeded first (the single arm's equality; the list arm rides the {@code keysInput} join
     * instead, seeding the neutral condition) and the assembly ANDs the discriminator
     * {@code IN} on top.
     */
    public static CodeBlock discriminatedBody(LauncherCommand row,
            LaunchSource.DiscriminatedReentry source, CodeBlock dslDeclaration) {
        var disc = source.discriminated();
        var table = disc.table();
        String tableLocal = TableLocal.name(table);
        var correlation = source.correlation();
        var b = CodeBlock.builder()
            .add(dslDeclaration)
            .add(TableLocal.declare(table));
        if (row.result() instanceof ResultShape.RecordList) {
            b.add(valuesJoinDecls(correlation))
                .addStatement("$T condition = $T.noCondition()", CONDITION, DSL)
                .add(DiscriminatedTableFragments.assembly(disc, List.of(), tableLocal,
                    ProjectionCall.scopeOf(row.result()),
                    TableAliasFragments.tableAliasesBeside(row.selectionOccurrences())))
                .addStatement("return step.join($L).on($L).where(condition).orderBy($L).fetch()",
                    KEYS_INPUT, keyed(correlation).on(KEYS_INPUT),
                    idxField());
        } else {
            b.addStatement("$T condition = $L", CONDITION, keyEquality(correlation))
                .add(DiscriminatedTableFragments.assembly(disc, List.of(), tableLocal,
                    ProjectionCall.scopeOf(row.result()),
                    TableAliasFragments.tableAliasesBeside(row.selectionOccurrences())))
                .addStatement("return step.where(condition).fetchOne()");
        }
        return b.build();
    }

    /**
     * The list arm's correlation resolution: collects one typed key row per captured key row in
     * {@code keyRows} and declares the {@code keysInput} {@link KeyedValues} table the follow-up
     * SELECT joins. Requires the {@code keys} local ({@code Result<RecordN<...>>}) in scope.
     */
    private static CodeBlock valuesJoinDecls(ParentCorrelation.OnLiftedSlots correlation) {
        var cols = correlation.columns();
        CodeBlock tableExpr = ownerExpr(correlation);
        var input = keyed(correlation);
        var keyRowType = SourceKey.keyElementType(new SourceKey.Wrap.Record(), cols);
        var b = CodeBlock.builder();
        b.addStatement("$T<$T> $L = new $T<>(keys.size())", LIST, input.keyRowType(),
            KEY_ROWS, ClassName.get("java.util", "ArrayList"));
        b.beginControlFlow("for ($T k : keys)", keyRowType);
        b.addStatement("$L.add($L)", KEY_ROWS, input.keyRow(cols.stream()
            .map(col -> CodeBlock.of("k.get($L.$L)", tableExpr, col.javaName())).toList()));
        b.endControlFlow();
        b.add(input.declare(KEYS_INPUT, CodeBlock.of("keys.size()"), CodeBlock.of("i"), KEY_ROWS));
        return b.build();
    }

    /** The correlation's keys as the {@code keysInput} table, bound at the correlation's target table. */
    private static KeyedValues keyed(ParentCorrelation.OnLiftedSlots correlation) {
        return new KeyedValues(KEYS_INPUT, ownerExpr(correlation), correlation.columns());
    }

    /**
     * The correlation's target table as a constants-class reference, {@code Tables.FILM}: the
     * table the {@code keysInput} cells bind against and the join predicate compares with.
     */
    private static CodeBlock ownerExpr(ParentCorrelation.OnLiftedSlots correlation) {
        var owner = correlation.targetTable();
        return CodeBlock.of("$T.$L", CatalogRefs.constantsClass(owner), owner.javaFieldName());
    }

    /** The list arm's ordering field, the {@code keysInput} table's index. */
    private static CodeBlock idxField() {
        return KeyedValues.index(KEYS_INPUT);
    }

    /**
     * The single arm's correlation resolution: plain key equality against the single
     * {@code RecordN} {@code keys} local ({@code col.eq(keys.value1())} for a one-column key,
     * the {@code DSL.row(...).eq(DSL.row(keys.get(...), ...))} row-value form for a composite
     * key). The legible degenerate of the VALUES-join primitive at row-count 1; no VALUES table
     * and no ORDER BY.
     */
    private static CodeBlock keyEquality(ParentCorrelation.OnLiftedSlots correlation) {
        var owner = correlation.targetTable();
        var colExprs = correlation.columns().stream()
            .map(col -> CodeBlock.of("$T.$L.$L",
                CatalogRefs.constantsClass(owner), owner.javaFieldName(), col.javaName()))
            .toList();
        var b = CodeBlock.builder();
        if (colExprs.size() == 1) {
            b.add("$L.eq(keys.value1())", colExprs.get(0));
        } else {
            b.add("$T.row(", DSL);
            for (int i = 0; i < colExprs.size(); i++) {
                if (i > 0) b.add(", ");
                b.add("$L", colExprs.get(i));
            }
            b.add(").eq($T.row(", DSL);
            for (int i = 0; i < colExprs.size(); i++) {
                if (i > 0) b.add(", ");
                b.add("keys.get($L)", colExprs.get(i));
            }
            b.add("))");
        }
        return b.build();
    }
}
