package no.sikt.graphitron.rewrite.generators;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.rewrite.generators.util.LightFetcherClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.model.CallSiteCompaction;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.ErrorArmAnswer;
import no.sikt.graphitron.rewrite.model.FieldWrapper;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.ResultKeyAliasedField;
import no.sikt.graphitron.rewrite.model.SourceEnvelope;
import no.sikt.graphitron.rewrite.model.SourceKey;
import no.sikt.graphitron.model.jooq.TableRef;

import java.util.List;

import javax.lang.model.element.Modifier;

import static no.sikt.graphitron.rewrite.generators.GeneratorUtils.DSL;

/**
 * Binds a single classified field to its {@code DataFetcher}: the registration value the
 * {@code codeRegistry.dataFetcher(coords, ...)} call receives, paired with the named
 * {@code <Type>Fetchers} method that owns the read (when the read is reified here).
 *
 * <p>Consumed by {@link no.sikt.graphitron.rewrite.generators.schema.FetcherRegistrationsEmitter}
 * (emits the registration value) and {@link TypeFetcherGenerator} (collects the reified method
 * onto the owning {@code <Type>Fetchers} class). The fetcher logic lives in one place so the
 * classifier-to-registration pipeline stays the only path from schema model to a
 * {@code DataFetcher}. {@link #bind} returns a {@link FetcherBinding} pairing the registration
 * value with the reified method (when any), so the two cannot drift.
 */
public final class FetcherEmitter {

    private static final ClassName DATA_FETCHING_ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");

    private FetcherEmitter() {}

    /**
     * The binding between a classified field and its {@code DataFetcher}. {@link Reified} owns a
     * named {@code <Type>Fetchers} method here; {@link Inline} leaves the method to
     * {@link TypeFetcherGenerator}'s switch (method-backed variants) or carries an inline value
     * (shapes not reified here).
     */
    public sealed interface FetcherBinding {
        /** The expression the {@code codeRegistry.dataFetcher(coords, ...)} call receives. */
        CodeBlock registrationValue();

        /** No method emitted by {@code bind}; the registration value is carried as-is. */
        record Inline(CodeBlock registrationValue) implements FetcherBinding {}

        /**
         * Reified into a named {@code public static} method on {@code <Type>Fetchers}.
         * {@code registrationValue} is either the bare reference {@code Fetchers::field}
         * (env-dependent read) or the light wrapper {@code new LightFetcher<>(Fetchers::field)}
         * (source-only read).
         */
        record Reified(MethodSpec method, CodeBlock registrationValue) implements FetcherBinding {}
    }

    /** Builds a source-only reified binding: a {@code (Object source)} method wrapped in {@code LightFetcher}. */
    private static FetcherBinding sourceOnly(
            String name, ClassName fetchersClass, String outputPackage, CodeBlock body) {
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(Object.class, "source")
            .addCode(body)
            .build();
        var lightFetcher = ClassName.get(outputPackage + ".util", LightFetcherClassGenerator.CLASS_NAME);
        return new FetcherBinding.Reified(method,
            CodeBlock.of("new $T<>($T::$L)", lightFetcher, fetchersClass, name));
    }

    /** Builds an env-dependent reified binding: a {@code (DataFetchingEnvironment env)} method, bare reference. */
    private static FetcherBinding envDependent(String name, ClassName fetchersClass, CodeBlock body) {
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(DATA_FETCHING_ENV, "env")
            .addCode(body)
            .build();
        return new FetcherBinding.Reified(method, CodeBlock.of("$T::$L", fetchersClass, name));
    }

    /**
     * Whether {@code fields} include an errors field on the {@code Outcome} wrapper transport.
     * When true the type is a flipped outcome payload: its fetchers receive a non-null
     * {@code Outcome} as {@code env.getSource()}, so every data-channel sibling must arm-switch on
     * {@code Success}. The signal is the parent's own {@code WrapperArm} errors field, knowable at
     * generation time without re-walking the classifier.
     *
     * <p>Single home for the predicate so its two consumers, the registration-site routing in
     * {@code FetcherRegistrationsEmitter} and the DataLoader-method emission in
     * {@code TypeFetcherGenerator}, cannot drift.
     */
    public static boolean hasWrapperArmErrors(List<? extends GraphitronField> fields) {
        return fields.stream().anyMatch(f -> f instanceof ChildField.ErrorsField);
    }

    /**
     * Whether a nested object type owns any fetcher, i.e. any field {@code ownership} says has one.
     * Every such field {@link #bind}s to a fetcher, so a nested type owning one gets its own
     * {@code <Type>Fetchers} class and the registration references into it. The gate's one home
     * is the reach fold ({@link no.sikt.graphitron.rewrite.NestingReach#ownsFetchers}), which
     * the type-unit producer's membership and the registrations emitter read; this is the
     * legacy tree's delegation.
     */
    public static boolean nestedTypeOwnsFetchers(List<? extends GraphitronField> nestedFields,
                                                 no.sikt.graphitron.rewrite.FetcherOwnership ownership) {
        return no.sikt.graphitron.rewrite.NestingReach.ownsFetchers(nestedFields, ownership);
    }

    /**
     * The value a plain-value read hands graphql-java: {@code read} itself under
     * {@link CallSiteCompaction.Direct}, and {@code read} passed through the enum's generated
     * {@code knownOrNull} helper under {@link CallSiteCompaction.EnumKnownOrNull}, with the field's
     * coordinate for the helper's log line, and through {@code ColumnValues.literal} under
     * {@link CallSiteCompaction.EnumLiteral}. An expression, so the statement-shaped and the
     * expression-shaped read sites share it; exhaustive over {@link CallSiteCompaction.PlainValue}
     * with no default, so a new plain arm is a compile error here.
     */
    private static CodeBlock plainValueRead(CodeBlock read, CallSiteCompaction.PlainValue value, GraphitronField field) {
        return switch (value) {
            case CallSiteCompaction.Direct ignored -> read;
            case CallSiteCompaction.EnumKnownOrNull e -> CodeBlock.of("$T.$L($L, $S)",
                ClassName.bestGuess(e.helper().hostClassFqcn()), e.helper().methodName(), read, field.qualifiedName());
            case CallSiteCompaction.EnumLiteral e -> CodeBlock.of("$T.$L($L)",
                ClassName.bestGuess(e.helperClassFqcn()), CallSiteCompaction.EnumLiteral.METHOD, read);
        };
    }

    private static ClassName successClass(String outputPackage) {
        return outcomeClass(outputPackage)
            .nestedClass(no.sikt.graphitron.rewrite.generators.schema.OutcomeClassGenerator.SUCCESS_CLASS);
    }

    private static ClassName errorListClass(String outputPackage) {
        return outcomeClass(outputPackage)
            .nestedClass(no.sikt.graphitron.rewrite.generators.schema.OutcomeClassGenerator.ERROR_LIST_CLASS);
    }

    private static ClassName outcomeClass(String outputPackage) {
        return ClassName.get(outputPackage + ".schema",
            no.sikt.graphitron.rewrite.generators.schema.OutcomeClassGenerator.CLASS_NAME);
    }

    /**
     * Emit the {@code source} local for a record-carrier fetcher body, narrowing the
     * {@code Outcome} wrapper when the producer flipped to it ({@code OUTCOME_SUCCESS}): the
     * leaf-level twin of {@link ParentSourceBinding.OutcomeRecord#prelude}, with the same guard and
     * the same escape.
     *
     * <p>Both paths are cast-free and warning-free. {@code env.getSource()} is {@code <T> T}, so
     * the typed local drives inference: under DIRECT we bind {@code env.getSource()} straight to
     * {@code elementType}. Under the wrapper we bind it to the typed {@code Outcome<elementType>}
     * first, then pattern-match the <em>concrete</em> {@code Success<elementType>}. Because
     * {@code Success<T> implements Outcome<T>} with the same argument, that type test is checked
     * (not a {@code Success<?>} capture), so {@code success.value()} is already {@code elementType}
     * and needs no cast. The {@code ErrorList} arm and a {@code Success} carrying {@code null}
     * (nothing was produced) return the field's {@link ErrorArmAnswer} as a plain value, so on the
     * wrapped arm {@code source} is non-null after this; on the DIRECT arm it may still be
     * {@code null}, which the caller guards.
     */
    private static void emitRecordSourceLocal(
            CodeBlock.Builder body, TypeName elementType, boolean outcomeWrapped, String outputPackage,
            String coordinate, ErrorArmAnswer answer) {
        if (outcomeWrapped) {
            body.add("    $T outcome = env.getSource();\n",
                ParameterizedTypeName.get(outcomeClass(outputPackage), elementType));
            body.add("    if (!(outcome instanceof $T success) || success.value() == null) return $L;\n",
                ParameterizedTypeName.get(successClass(outputPackage), elementType),
                ParentSourceBinding.errorArmEscape(coordinate, answer, new ParentSourceBinding.EscapeForm.Plain()));
            body.add("    $T source = success.value();\n", elementType);
        } else {
            body.add("    $T source = env.getSource();\n", elementType);
        }
    }

    /**
     * The DIRECT arm's null-source guard for a record-carrier body after
     * {@link #emitRecordSourceLocal}: a producer that hands down no record answers {@code null}.
     * Nothing on the wrapped arm, where the narrowing already escaped on a {@code null} value.
     */
    private static void emitDirectNullSourceGuard(CodeBlock.Builder body, boolean outcomeWrapped) {
        if (!outcomeWrapped) {
            body.add("    if (source == null) return null;\n");
        }
    }

    /**
     * The fetcher body of a single child read as a multiset aliased {@code __rk_<resultKey>}: null
     * exactly where its read finds no row, the row where it finds one, and a failure of the field
     * where it finds more, never the first of them. The multiset reads at most two rows, so a second
     * is seen without reading the rest.
     */
    private static <F extends ChildField & ResultKeyAliasedField> CodeBlock singleRowBody(F field, String outputPackage) {
        var resultClass = ClassName.get("org.jooq", "Result");
        var resultWildcard = ParameterizedTypeName.get(resultClass, WildcardTypeName.subtypeOf(Object.class));
        return CodeBlock.builder()
            .add("Object raw = (($T) env.getSource()).get($L, $T.class);\n",
                RECORD, resultKeyAliasRead(field, outputPackage), resultClass)
            .add("if (!(raw instanceof $T r) || r.isEmpty()) return null;\n", resultWildcard)
            .add("if (r.size() > 1) throw new $T($S);\n", ClassName.get("org.jooq.exception", "TooManyRowsException"),
                "The single child " + field.qualifiedName() + " reached more than one row, so no one of them is its answer")
            .add("return r.get(0);\n")
            .build();
    }

    /**
     * Builds the {@code DataFetcher} value expression for {@code field}.
     *
     * @param field         the classified field
     * @param fetchersClass the {@code <TypeName>Fetchers} class that owns the method reference
     *                      for unclassified / catch-all fields; may be {@code null} for nested
     *                      object types without their own fetchers class
     * @param parentTable   the parent type's resolved jOOQ table (for column-backed fields), or
     *                      {@code null} when the parent is not table-backed
     * @param outputPackage the base output package (e.g. {@code no.sikt.graphql})
     */
    public static FetcherBinding bind(
            GraphitronField field, ClassName fetchersClass, TableRef parentTable, String outputPackage) {
        if (field instanceof ChildField.NestingField) {
            // The method is the store's, rendered beside its unit's (NestingFetchers): the registration alone.
            return new FetcherBinding.Inline(CodeBlock.of("new $T<>($T::$L)",
                ClassName.get(outputPackage + ".util", LightFetcherClassGenerator.CLASS_NAME), fetchersClass,
                field.name()));
        }
        if (field instanceof ChildField.SingleRecordIdField serviceIdCarrier) {
            // ID-element data field on an @service source-record carrier: read the node-key
            // column(s) off each in-memory record and encode. No follow-up SELECT; the records
            // may be deleted rows.
            return envDependent(field.name(), fetchersClass,
                buildSingleRecordIdFetcherValue(serviceIdCarrier, outputPackage));
        }
        if (field instanceof ChildField.ErrorsField) {
            // An outcome's errors read its Outcome's error arm. On the Success arm resolve null
            // (not List.of()) to honour the errors field's SDL nullability on the wire; the
            // store's ERRORS_FIELD_NON_NULL guarantees the field is nullable.
            return sourceOnly(field.name(), fetchersClass, outputPackage,
                CodeBlock.of("return source instanceof $T<?> errorList ? errorList.errors() : null;\n",
                    errorListClass(outputPackage)));
        }
        if (field instanceof ChildField.ColumnBackedField cf && parentTable != null) {
            return switch (cf.compaction()) {
                case CallSiteCompaction.NodeIdEncodeKeys enc -> {
                    // NodeId-encoded projection: pass each key column positionally through
                    // encode<TypeName>(c1, ..., cN), one arity-uniform loop. The HelperRef.Encode
                    // reference carries both the encoder class and the helper method name, so neither
                    // is reconstructed from a raw typeId string at emission time.
                    var encoderClass = enc.encodeMethod().encoderClass();
                    var body = CodeBlock.builder()
                        .add("$T r = ($T) source;\n", RECORD, RECORD)
                        .add("return $T.$L(", encoderClass, enc.encodeMethod().methodName());
                    for (int i = 0; i < cf.columns().size(); i++) {
                        if (i > 0) body.add(", ");
                        body.add("r.get($T.$L.$L)",
                            CatalogRefs.constantsClass(parentTable), parentTable.javaFieldName(), cf.columns().get(i).javaName());
                    }
                    body.add(");\n");
                    yield sourceOnly(field.name(), fetchersClass, outputPackage, body.build());
                }
                // A plain value implies arity 1 (the carrier's constructor invariant): a typed-column read.
                case CallSiteCompaction.PlainValue value -> sourceOnly(field.name(), fetchersClass, outputPackage,
                    CodeBlock.of("return $L;\n", plainValueRead(
                        CodeBlock.of("(($T) source).get($T.$L.$L)",
                            RECORD, CatalogRefs.constantsClass(parentTable), parentTable.javaFieldName(),
                            cf.columns().get(0).javaName()),
                        value, cf)));
            };
        }
        if (field instanceof ChildField.TableField tf) {
            boolean single = tf.returnType().wrapper() instanceof FieldWrapper.Single;
            if (single) {
                // Env-dependent: the single-record multiset is aliased __rk_<resultKey>, so unwrap
                // the Result read by the runtime result key (aliased duplicates each read their own).
                return envDependent(field.name(), fetchersClass, singleRowBody(tf, outputPackage));
            }
            return columnByAlias(tf, fetchersClass, new CallSiteCompaction.Direct(), outputPackage);
        }
        if (field instanceof ChildField.PivotField pvf) {
            // Inline @pivot: the projection is a single-row multiset aliased __rk_<resultKey>
            // (the pivot multiset arm); unwrap it as the single-cardinality TableField read does.
            // The row always exists (a correlated aggregate over an empty set still yields one
            // row of nulls), so the empty-guard is defensive symmetry, not a semantic fork.
            var resultClass = ClassName.get("org.jooq", "Result");
            var resultWildcard = ParameterizedTypeName.get(resultClass, WildcardTypeName.subtypeOf(Object.class));
            CodeBlock body = CodeBlock.builder()
                .add("Object raw = (($T) env.getSource()).get($L, $T.class);\n",
                    RECORD, resultKeyAliasRead(pvf, outputPackage), resultClass)
                .add("return raw instanceof $T r && !r.isEmpty() ? r.get(0) : null;\n", resultWildcard)
                .build();
            return envDependent(field.name(), fetchersClass, body);
        }
        if (field instanceof ChildField.PivotSlotField slot) {
            // A projection slot reads its aggregate off the pivot record by its derived read
            // name, the same by-name generic-Record read nesting children emit; that lets one
            // registered fetcher per slot coordinate serve both the pivot subselect's Record and
            // a compatible nesting parent's record.
            return sourceOnly(field.name(), fetchersClass, outputPackage,
                CodeBlock.of("return $L;\n", plainValueRead(
                    CodeBlock.of("(($T) source).get($T.field($T.name($S)))", RECORD, DSL, DSL, slot.readName()),
                    slot.compaction(), slot)));
        }
        if (field instanceof ChildField.ComputedField cmp) {
            // Wired by result-key alias: the type's $project unit inlines the developer's method
            // call under the reserved result-key alias; the read picks the result Record up by
            // that alias, never by the bare field name.
            return columnByAlias(cmp, fetchersClass, new CallSiteCompaction.Direct(), outputPackage);
        }
        if (field instanceof ChildField.ParticipantColumnReferenceField pcrf) {
            // Cross-table participant field on a TableInterfaceType participant: the participant's
            // projection unit projects the column under its result-key alias; read it back from
            // the parent record by that alias. The Class<?> parameter on DSL.field carries the
            // column's concrete type so jOOQ's converter returns the right Java value (e.g. enum).
            return envDependent(field.name(), fetchersClass,
                CodeBlock.of("return $L;\n", plainValueRead(
                    CodeBlock.of("(($T) env.getSource()).get($T.field($T.name($L), $T.class))",
                        RECORD, DSL, DSL, resultKeyAliasRead(pcrf.aliasOwner(), pcrf.aliasScope(), outputPackage),
                        CatalogRefs.columnType(pcrf.column())),
                    pcrf.compaction(), pcrf)));
        }
        if (field instanceof ChildField.ColumnBackedReferenceField crf) {
            switch (crf.compaction()) {
                // Plain-value scalar @reference: the type's $project unit projects an aliased
                // correlated subquery; read the value out of the parent Record by alias.
                case CallSiteCompaction.PlainValue value -> {
                    return columnByAlias(crf, fetchersClass, value, outputPackage);
                }
                // Never reaches emission: the validator rejects it as deferred, and one leaking
                // through falls to the ResultKeyAliasedField guard below and fails loudly.
                case CallSiteCompaction.NodeIdEncodeKeys ignored -> { }
            }
        }
        // A ResultKeyAliasedField reaching here would fall through to a plain method-backed
        // reference and never read its __rk_ alias, silently mis-resolving aliased duplicates.
        // Fail loudly: this is the read half of the membership guard that keeps the write and
        // read alias sets from drifting (the write half is the projection producer's
        // default arm).
        if (field instanceof ResultKeyAliasedField) {
            throw new IllegalStateException(
                "ResultKeyAliasedField '" + field.name() + "' (" + field.getClass().getSimpleName()
                    + ") has no result-key-aware read binding; add one that reads by "
                    + "env.getField().getResultKey(), or drop the ResultKeyAliasedField marker.");
        }
        // Method-backed variants: TypeFetcherGenerator's switch owns the method; carry the reference.
        return new FetcherBinding.Inline(CodeBlock.of("$T::$L", fetchersClass, field.name()));
    }

    /**
     * Env-dependent read of an aliased projection off the parent record, keyed by the runtime
     * result key. The projection is aliased {@code <prefix><resultKey>} on the write side, with
     * the prefix composed from the field's own stamped
     * {@link no.sikt.graphitron.rewrite.model.AliasOwner} through the one mint
     * ({@link GeneratorUtils#resultKeyPrefix}), so two aliases of the same reference
     * ({@code a: ref b: ref}) each read their own SELECT term via {@code env.getField().getResultKey()}
     * rather than colliding on a field-named alias, and two participants of one discriminated
     * interface declaring a same-named field read their own qualified term rather than each
     * other's. This is the read half of {@link ResultKeyAliasedField}; it must move in lockstep
     * with the write arms.
     *
     * <p>The lookup is name-based ({@code DSL.field(DSL.name(...))}), not the plain-SQL
     * {@code DSL.field(String)} form: an owner qualifier puts a {@code $} in the alias, and a
     * quoted-name reference addresses the projected alias whatever characters it carries.
     *
     * <p>The read passes through {@link #plainValueRead} under {@code value}: carriers without a
     * compaction slot pass {@link CallSiteCompaction.Direct}.
     */
    private static <F extends GraphitronField & ResultKeyAliasedField> FetcherBinding columnByAlias(
            F field, ClassName fetchersClass, CallSiteCompaction.PlainValue value, String outputPackage) {
        return envDependent(field.name(), fetchersClass,
            CodeBlock.of("return $L;\n", plainValueRead(
                CodeBlock.of("(($T) env.getSource()).get($T.field($T.name($L)))",
                    RECORD, DSL, DSL, resultKeyAliasRead(field, outputPackage)),
                value, field)));
    }

    /**
     * The read half of a result-key alias, the expression a reader addresses its term by:
     * the prefix composed from the field's stamped
     * {@link no.sikt.graphitron.rewrite.model.AliasOwner}, then, for a
     * {@link no.sikt.graphitron.rewrite.model.AliasScope.Spliced} field (written into an
     * ancestor's row by a spliced nesting unit), the alias path the generated
     * {@code NestingCoordinates.rkPath} composes from the execution step chain, then the runtime
     * result key. The write half is the projection renderer's alias composition; both read the
     * same two stamps off the same field.
     */
    private static CodeBlock resultKeyAliasRead(ResultKeyAliasedField field, String outputPackage) {
        return resultKeyAliasRead(field.aliasOwner(), field.aliasScope(), outputPackage);
    }

    /** {@link #resultKeyAliasRead(ResultKeyAliasedField, String)} over the two stamps themselves. */
    private static CodeBlock resultKeyAliasRead(no.sikt.graphitron.rewrite.model.AliasOwner owner,
            no.sikt.graphitron.rewrite.model.AliasScope scope, String outputPackage) {
        String prefix = GeneratorUtils.resultKeyPrefix(owner);
        return switch (scope) {
            case no.sikt.graphitron.rewrite.model.AliasScope.RowOwner ignored ->
                CodeBlock.of("$S + env.getField().getResultKey()", prefix);
            case no.sikt.graphitron.rewrite.model.AliasScope.Spliced ignored ->
                CodeBlock.of("$S + $T.rkPath(env) + env.getField().getResultKey()", prefix,
                    ClassName.get(outputPackage + "." + no.sikt.graphitron.plan.GeneratedUnits.SUB_UTIL,
                        no.sikt.graphitron.rewrite.generators.util.NestingCoordinatesClassGenerator.CLASS_NAME));
        };
    }

    /**
     * Data-fetcher value for a {@link ChildField.SingleRecordIdField}, the ID-element data field
     * on an {@code @service} source-record carrier. Uses {@link #emitRecordSourceLocal}'s
     * {@code SourceEnvelope} fork to bind the typed {@code XRecord} / {@code List<XRecord>}
     * {@code source} local, then maps each record through the pre-resolved NodeId encoder,
     * reading the node-key column(s) via the typed {@code Tables.X.COL} constants. No database
     * access: the producer's records may be deleted rows, and the encode is total over the
     * in-memory record.
     */
    private static CodeBlock buildSingleRecordIdFetcherValue(
            ChildField.SingleRecordIdField carrier, String outputPackage) {
        var sk = carrier.sourceKey();
        var table = carrier.table();
        var recordType = ((SourceKey.Wrap.TableRecord) sk.wrap()).className();
        var keyColumns = sk.columns();
        var encoder = carrier.encode().encodeMethod();
        boolean many = carrier.returnType().wrapper().isList();
        boolean outcomeWrapped = carrier.envelope() == SourceEnvelope.OUTCOME_SUCCESS;
        var answer = ErrorArmAnswer.of(carrier.returnType().wrapper());

        var body = CodeBlock.builder();
        if (many) {
            var javaUtilList = ClassName.get("java.util", "List");
            var stringClass = ClassName.get("java.lang", "String");
            // Read as any iterable: a service may hand back a list, a set or any iterable of records.
            var iterableOfRecord = ParameterizedTypeName.get(ClassName.get("java.lang", "Iterable"), recordType);
            var listOfString = ParameterizedTypeName.get(javaUtilList, stringClass);
            var arrayListOfString = ParameterizedTypeName.get(
                ClassName.get("java.util", "ArrayList"), stringClass);
            emitRecordSourceLocal(body, iterableOfRecord, outcomeWrapped, outputPackage, carrier.qualifiedName(), answer);
            emitDirectNullSourceGuard(body, outcomeWrapped);
            body.add("    $T ids = new $T();\n", listOfString, arrayListOfString);
            body.add("    for ($T row : source) {\n", recordType);
            body.add("        if (row == null) continue;\n");
            body.add("        ids.add($T.$L(", encoder.encoderClass(), encoder.methodName());
            for (int i = 0; i < keyColumns.size(); i++) {
                if (i > 0) body.add(", ");
                var col = keyColumns.get(i);
                body.add("row.get($T.$L.$L)",
                    CatalogRefs.constantsClass(table), table.javaFieldName(), col.javaName());
            }
            body.add("));\n");
            body.add("    }\n");
            body.add("    return ids;\n");
        } else {
            emitRecordSourceLocal(body, recordType, outcomeWrapped, outputPackage, carrier.qualifiedName(), answer);
            emitDirectNullSourceGuard(body, outcomeWrapped);
            body.add("    return $T.$L(", encoder.encoderClass(), encoder.methodName());
            for (int i = 0; i < keyColumns.size(); i++) {
                if (i > 0) body.add(", ");
                var col = keyColumns.get(i);
                body.add("source.get($T.$L.$L)",
                    CatalogRefs.constantsClass(table), table.javaFieldName(), col.javaName());
            }
            body.add(");\n");
        }
        return body.build();
    }
}
