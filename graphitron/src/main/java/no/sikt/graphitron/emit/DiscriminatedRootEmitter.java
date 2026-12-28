package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.emit.RootQuery.Emitted;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.TableRef;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.render.ColumnComparison;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * The body of a query root over a discriminated table the page read admits
 * ({@link DiscriminatedPageQuery#admits}): a page of the shared table, then one lookup per participant
 * on a table of its own with rows on the page, each page row merged with its participant's row into
 * the record graphql-java resolves. A root whose participants all sit on the shared table runs no
 * lookup; the same body, an empty set of them.
 *
 * <p>The page is {@link RootReadEmitter}'s read of a table: the root's condition method over it and
 * its rows restricted to the participants' values, its order, its list, one record or connection page.
 * A connection's facets count the shared table's rows under the same restriction, so a row of a value
 * no participant states is in no bucket, as it is on no page and in no count.
 * What it selects is the discriminator under the alias the type resolver reads, each participant on
 * the shared table's projection gated by its value with the fields it reads one step off the table,
 * and for each participant on a table of its own the base columns its lookup's key is read off and the
 * base columns its page-read fields are, each base column once under its own name.
 *
 * <pre>{@code
 * public static List<Record> parties$Rows(DSLContext dsl, DataFetchingEnvironment env) {
 *     Party partyTable = Tables.PARTY;
 *     Condition knownValues = <party_kind in ('INDIVIDUAL', 'COMPANY')>;
 *     Condition condition = DSL.noCondition().and(knownValues);
 *     Map<String, List<SelectedField>> selection = SelectionOccurrences.ownFields(env.getSelectionSet());
 *     LinkedHashSet<Field<?>> fields = new LinkedHashSet<>();
 *     fields.add(<party_kind>.as("__discriminator__"));
 *     fields.add(partyTable.PARTY_ID);
 *     fields.add(partyTable.DISPLAY_NAME);
 *     Result<Record> page = dsl.select(fields).from(partyTable).where(condition).orderBy(orderBy).fetch();
 *     return parties$RowsParticipants(env, dsl, page);
 * }
 * }</pre>
 *
 * <p>The participants method looks each participant on a table of its own up by the page rows of its
 * value ({@link ParticipantLookupEmitter#participantLookup}), and replaces each such row with one holding the
 * participant row's fields, or each {@code null} where the page row has none
 * ({@link ParticipantLookupEmitter#participantShape}), then the fields the page row answers for the participant
 * under the names its fetchers read, then the page row's own, which the cursor and the type resolver
 * read. Its statements are the page and one per participant with rows on the page and a selected field
 * read off its own row.
 */
public final class DiscriminatedRootEmitter {

    /**
     * The column the generated type resolver reads a discriminated row's participant value under, the
     * same alias as {@code ReservedAliases.DISCRIMINATOR}, which this package does not import.
     */
    static final String DISCRIMINATOR = "__discriminator__";

    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName CONDITION = ClassName.get("org.jooq", "Condition");
    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName RESULT = ClassName.get("org.jooq", "Result");
    private static final ClassName FIELD = ClassName.get("org.jooq", "Field");
    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName SET = ClassName.get("java.util", "Set");
    private static final ClassName ARRAY_LIST = ClassName.get("java.util", "ArrayList");
    private static final ClassName LINKED_HASH_SET = ClassName.get("java.util", "LinkedHashSet");
    private static final ClassName SELECTED_FIELD = ClassName.get("graphql.schema", "SelectedField");
    private static final TypeName ANY_FIELD = ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
    private static final TypeName FIELD_LIST = ParameterizedTypeName.get(LIST, ANY_FIELD);
    private static final TypeName LIST_OF_RECORD = ParameterizedTypeName.get(LIST, RECORD);
    private static final TypeName GROUPED = ParameterizedTypeName.get(MAP, ClassName.get(String.class),
        ParameterizedTypeName.get(LIST, SELECTED_FIELD));

    /** The local the page's restriction to the participants' values is bound to. */
    static final String KNOWN = "knownValues";

    private DiscriminatedRootEmitter() {}

    /** The body, its participants method and each participant's lookup and shape, which go beside it. */
    static RootReadEmitter.Rendered render(Emitted root, RootReadEmitter.Names names,
                                           ConnectionsQuery.FieldConnection connection) {
        if (!(root.selection() instanceof PageValues.Participants(var told))) {
            throw new IllegalStateException("Graphitron generator bug (discriminated root read): " + root.coordinate()
                + " is no read the page admits; its caller dispatched it here regardless");
        }
        boolean page = root.pageSize() != null;
        if (page && connection == null) {
            throw new IllegalStateException("Graphitron generator bug (discriminated root read): the store states "
                + root.coordinate() + " a connection and states no connection class for its field");
        }
        String bodyName = names.launcherMethod(root.parentType(), root.fieldName());
        String participantsName = bodyName + "Participants";
        var method = MethodSpec.methodBuilder(bodyName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(RootReadEmitter.valueTypeOf(root, names, connection))
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(ENV, "env");
        var source = RootReadEmitter.table(root.table());
        String table = source.terminal();
        method.addCode(source.declarations());

        method.addCode(condition(root.page(), told, names, table));

        var scope = ProjectionCalls.SelectionScope.of(page);
        method.addCode(selection(told, table, names, scope));

        var helpers = participantHelpers(told, root.table(), participantsName, names, scope);
        boolean looksUp = !helpers.isEmpty();
        if (page) {
            method.addCode(RootReadEmitter.order(root, names, table, true));
            method.addCode(RootReadEmitter.connectionPage(root, names, connection, source,
                CodeBlock.of("new $T<>(fields)", ARRAY_LIST),
                looksUp ? CodeBlock.of("$L(env, dsl, result, page.pageSize())", participantsName)
                    : CodeBlock.of("result"), CodeBlock.of("$L", KNOWN)));
            return new RootReadEmitter.Rendered(method.build(), helpers);
        }
        if (!root.list()) {
            method.addStatement("$T one = dsl.select(fields).from($L).where(condition).fetchOne()", RECORD, source.from());
            if (!looksUp) {
                return new RootReadEmitter.Rendered(method.addStatement("return one").build(), helpers);
            }
            method.addStatement("if (one == null) return null");
            method.addStatement("return $L(env, dsl, $T.of(one), 1).get(0)", participantsName, LIST);
            return new RootReadEmitter.Rendered(method.build(), helpers);
        }
        boolean ordered = root.dispatch() != null;
        if (ordered) {
            method.addCode(RootReadEmitter.order(root, names, table, false));
        }
        var fetch = CodeBlock.builder().add("dsl.select(fields).from($L).where(condition)", source.from());
        if (ordered) {
            fetch.add(".orderBy(orderBy)");
        }
        method.addStatement("$T page = $L.fetch()", ParameterizedTypeName.get(RESULT, RECORD), fetch.build());
        if (looksUp) {
            method.addStatement("return $L(env, dsl, page, page.size())", participantsName);
        } else {
            method.addStatement("return new $T<>(page)", ARRAY_LIST);
        }
        return new RootReadEmitter.Rendered(method.build(), helpers);
    }

    /**
     * The read's condition off the shared table's local {@code table}, whichever page reads it, a root's
     * or a child connection's keyed page: its condition method over that table where it has one, called
     * with the arguments its field was fetched with, and its rows kept to the participants' values
     * ({@link #restriction}), bound as the local {@code condition}, which the page and its count read
     * alike. The restriction is bound once so a page's facets count under it as its page does.
     */
    static CodeBlock condition(PageValues page, RootQuery.Discriminated told, RootReadEmitter.Names names, String table) {
        var condition = page.condition() == null
            ? CodeBlock.of("$T.noCondition()", DSL)
            : RootReadEmitter.conditionCall(page, names, table);
        return CodeBlock.builder()
            .add(restriction(told, table))
            .addStatement("$T condition = $L.and($L)", CONDITION, condition, KNOWN)
            .build();
    }

    /**
     * The page's rows kept to the participants' values, bound to the local {@code knownValues}, which a
     * page, its count and its facets read under alike.
     */
    static CodeBlock restriction(RootQuery.Discriminated told, String table) {
        var values = new ArrayList<CodeBlock>();
        told.participants().forEach(participant -> values.add(value(table, told.column(), participant.value())));
        told.details().forEach(detail -> values.add(value(table, told.column(), detail.value())));
        return CodeBlock.builder().addStatement("$T $L = $L.in($L)", CONDITION, KNOWN,
            discriminator(table, told.column()), CodeBlock.join(values, ", ")).build();
    }

    /**
     * The discriminated selection off the shared table's local {@code table}, whichever page reads it,
     * a root's or a child connection's keyed page: the {@code selection} local and the {@code fields}
     * set, holding the discriminator under the alias the type resolver reads, each participant on the
     * shared table's projection and the base columns each participant on a table of its own is looked
     * up by and answered off.
     */
    static CodeBlock selection(RootQuery.Discriminated told, String table, RootReadEmitter.Names names,
                               ProjectionCalls.SelectionScope scope) {
        var code = CodeBlock.builder();
        code.addStatement("$T selection = $L", GROUPED, ProjectionCalls.envSelection(names.selectionOccurrences(), scope));
        code.addStatement("$T<$T> fields = new $T<>()", LINKED_HASH_SET, ANY_FIELD, LINKED_HASH_SET);
        // The type resolver reads the column back as the participant's value; untyped, so an enum
        // column comes back as its literal.
        code.addStatement("fields.add($L.as($S))", discriminator(table, told.column()), DISCRIMINATOR);
        code.add(sharedTableParticipants(told, table, names));
        code.add(detailColumns(told, table));
        return code.build();
    }

    /**
     * The participants method named {@code participantsName}, and beside it each participant's lookup
     * and shape, where a participant sits on a table of its own; none where every one sits on the
     * shared table {@code base}. Whichever page calls it hands it its rows, all its parents' at once
     * for a keyed page, so a participant's lookup is one statement however many parents there are.
     */
    static List<MethodSpec> participantHelpers(RootQuery.Discriminated told, TableRef base, String participantsName,
                                               RootReadEmitter.Names names, ProjectionCalls.SelectionScope scope) {
        var helpers = new ArrayList<MethodSpec>();
        if (told.details().isEmpty()) {
            return helpers;
        }
        helpers.add(participants(told, base, participantsName, names, scope));
        for (var detail : told.details()) {
            helpers.add(ParticipantLookupEmitter.participantLookup(detail.lookup(), lookupName(participantsName, detail),
                names.projectionUnit(detail.typeName()), names.selectionOccurrences(), scope,
                column -> CodeBlock.of("record.get($T.$L.$L)", CatalogRefs.constantsClass(base),
                    base.javaFieldName(), column.javaName()),
                told.readsSession().contains(detail.typeName())));
            helpers.add(ParticipantLookupEmitter.participantShape(detail.lookup(), shapeName(participantsName, detail),
                names.projectionUnit(detail.typeName()), names.selectionOccurrences(), scope,
                told.readsSession().contains(detail.typeName())));
        }
        return helpers;
    }

    /**
     * Each participant on the shared table's projection, gated by its value, and each of its fields
     * read one step off the table, as a capped correlated subselect under the participant's name and the
     * field's, which the field's fetcher reads, for its rows alone and where the selection asks it.
     */
    private static CodeBlock sharedTableParticipants(RootQuery.Discriminated told, String table,
                                                     RootReadEmitter.Names names) {
        var code = CodeBlock.builder();
        var occurrences = names.selectionOccurrences();
        var shared = CodeBlock.join(told.sharedFields().stream().map(name -> CodeBlock.of("$S", name)).toList(), ", ");
        int hop = 0;
        for (var participant : told.participants()) {
            var gate = CodeBlock.of("$L.eq($L)", discriminator(table, told.column()),
                value(table, told.column(), participant.value()));
            code.addStatement("fields.addAll($L)", ProjectionCalls.fromGrouped(
                names.projectionUnit(participant.typeName()),
                CodeBlock.of("$T.restrictTo(selection, $S, $T.of($L))", occurrences, participant.typeName(), SET, shared),
                CodeBlock.of("$L", table), gate, told.readsSession().contains(participant.typeName())));
            for (var cross : participant.crossColumns()) {
                String alias = table + "Hop" + hop++;
                var on = new ArrayList<CodeBlock>();
                for (var pair : cross.pairs()) {
                    on.add(ColumnComparison.equality(table, pair.from(), alias, pair.to()));
                }
                var where = CodeBlock.builder().add("$L", on.getFirst());
                on.stream().skip(1).forEach(c -> where.add(".and($L)", c));
                where.add(".and($L)", gate);
                code.beginControlFlow("if (selection.values().stream().anyMatch(bucket -> bucket.stream()"
                        + ".anyMatch(f -> f.getName().equals($S) && f.getObjectTypeNames().contains($S))))",
                        cross.fieldName(), participant.typeName())
                    .addStatement("$T $L = $T.$L.as($S)", CatalogRefs.tableClass(cross.target()), alias,
                        CatalogRefs.constantsClass(cross.target()), cross.target().javaFieldName(), alias)
                    .addStatement("fields.add($T.field($T.select($L.$L).from($L).where($L).limit(1)).as($S))", DSL, DSL,
                        alias, cross.column().javaName(), alias, where.build(),
                        participant.typeName() + "_" + cross.fieldName())
                    .endControlFlow();
            }
        }
        return code.build();
    }

    /**
     * For each participant on a table of its own, the base columns its lookup's key is read off and
     * those its page-read fields are; the set keeps one of each.
     */
    private static CodeBlock detailColumns(RootQuery.Discriminated told, String table) {
        var code = CodeBlock.builder();
        var added = new java.util.LinkedHashSet<String>();
        for (var detail : told.details()) {
            for (var key : detail.lookup().key()) {
                if (added.add(key.baseColumn().javaName())) {
                    code.addStatement("fields.add($L.$L)", table, key.baseColumn().javaName());
                }
            }
            for (var read : detail.reads()) {
                if (added.add(read.baseColumn().javaName())) {
                    code.addStatement("fields.add($L.$L)", table, read.baseColumn().javaName());
                }
            }
        }
        return code.build();
    }

    /**
     * The participants method: {@code page}'s records, each of the first {@code merged} of a participant
     * on a table of its own replaced by its merge with the participant's row, the rest as they are.
     */
    private static MethodSpec participants(RootQuery.Discriminated told, TableRef base, String name,
                                           RootReadEmitter.Names names, ProjectionCalls.SelectionScope scope) {
        var table = CatalogRefs.constantsClass(base);
        var builder = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(LIST_OF_RECORD)
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(ParameterizedTypeName.get(LIST, WildcardTypeName.subtypeOf(RECORD)), "page")
            .addParameter(int.class, "merged")
            .addStatement("$T out = new $T<>(page)", LIST_OF_RECORD, ARRAY_LIST)
            .addStatement("int count = Math.min(merged, page.size())")
            .addStatement("$T selection = $L", GROUPED, ProjectionCalls.envSelection(names.selectionOccurrences(), scope))
            .addStatement("$T<$T> discriminator = $T.field($T.name($S), $T.class)", FIELD, String.class, DSL, DSL,
                DISCRIMINATOR, String.class);
        for (var detail : told.details()) {
            String type = detail.typeName();
            builder.addComment("$L: its rows on the page, looked up on its own table.", type)
                .beginControlFlow("")
                .addStatement("$T of = new $T<>(page.size())", LIST_OF_RECORD, ARRAY_LIST)
                .addStatement("boolean present = false")
                .beginControlFlow("for (int i = 0; i < page.size(); i++)")
                .addStatement("$T r = i < count ? page.get(i) : null", RECORD)
                .addStatement("boolean is = r != null && $S.equals(r.get(discriminator))", detail.value())
                .addStatement("of.add(is ? r : null)")
                .addStatement("present |= is")
                .endControlFlow()
                .beginControlFlow("if (present)")
                .addStatement("$T found = $L(env, dsl, of)", LIST_OF_RECORD, lookupName(name, detail))
                .addStatement("$T own = $T.restrictTo(selection, $S)", GROUPED, names.selectionOccurrences(), type)
                .addStatement("$T shape = null", FIELD_LIST)
                .beginControlFlow("for (int i = 0; i < of.size(); i++)")
                .addStatement("$T r = of.get(i)", RECORD)
                .addStatement("if (r == null) continue")
                .addStatement("$T row = found.get(i)", RECORD)
                .addStatement("$T fields = new $T<>()", FIELD_LIST, ARRAY_LIST)
                .addStatement("$T<$T> values = new $T<>()", LIST, Object.class, ARRAY_LIST)
                // The participant's row first, so its own columns are what its fetchers find by name.
                .beginControlFlow("if (row != null)")
                .beginControlFlow("for (int f = 0; f < row.size(); f++)")
                .addStatement("if ($S.equals(row.field(f).getName())) continue", KeyedValues.INDEX)
                .addStatement("fields.add(row.field(f))")
                .addStatement("values.add(row.get(f))")
                .endControlFlow()
                .nextControlFlow("else")
                .addStatement("if (shape == null) shape = $L(env, dsl)", shapeName(name, detail))
                // A nesting field of the participant is absent with the row it would be read off, so its
                // absence reads true where every other field reads null.
                .beginControlFlow("for ($T f : shape)", ANY_FIELD)
                .addStatement("fields.add(f)")
                .addStatement("values.add(f.getName().startsWith($S) ? $T.TRUE : null)", ProjectionEmitter.ABSENCE_PREFIX,
                    Boolean.class)
                .endControlFlow()
                .endControlFlow();
            var resident = new ArrayList<DiscriminatedPageQuery.PageRead.Resident>();
            for (var read : detail.reads()) {
                switch (read) {
                    case DiscriminatedPageQuery.PageRead.JoinColumn column -> builder
                        .addStatement("fields.add($T.$L.$L)", ClassName.bestGuess(detail.lookup().detail().constantsClassName()),
                            detail.lookup().detail().javaFieldName(), column.column().javaName())
                        .addStatement("values.add(r.get($T.$L.$L))", table, base.javaFieldName(),
                            column.baseColumn().javaName());
                    case DiscriminatedPageQuery.PageRead.Resident r -> resident.add(r);
                }
            }
            if (!resident.isEmpty()) {
                // A field read off the base row, under each result key it is selected by.
                builder.beginControlFlow("for ($T.Entry<$T, $T<$T>> entry : own.entrySet())", MAP, String.class, LIST,
                        SELECTED_FIELD)
                    .beginControlFlow("switch (entry.getValue().get(0).getName())");
                for (var read : resident) {
                    builder.beginControlFlow("case $S:", read.fieldName())
                        .addStatement("fields.add($T.field($T.name($S + entry.getKey())))", DSL, DSL, read.aliasPrefix())
                        .addStatement("values.add(r.get($T.$L.$L))", table, base.javaFieldName(),
                            read.baseColumn().javaName())
                        .addStatement("break")
                        .endControlFlow();
                }
                builder.addStatement("default: break")
                    .endControlFlow()
                    .endControlFlow();
            }
            builder.beginControlFlow("for (int f = 0; f < r.size(); f++)")
                .addStatement("fields.add(r.field(f))")
                .addStatement("values.add(r.get(f))")
                .endControlFlow()
                .addStatement("$T joined = dsl.newRecord(fields.toArray(new $T<?>[0]))", RECORD, FIELD)
                .addStatement("joined.fromArray(values.toArray())")
                .addStatement("out.set(i, joined)")
                .endControlFlow()
                .endControlFlow()
                .endControlFlow();
        }
        return builder.addStatement("return out").build();
    }

    private static String lookupName(String participantsName, DiscriminatedPageQuery.Detail detail) {
        return participantsName + detail.typeName() + "Lookup";
    }

    private static String shapeName(String participantsName, DiscriminatedPageQuery.Detail detail) {
        return participantsName + detail.typeName() + "Shape";
    }

    /** The discriminating column, read off the table local untyped. */
    private static CodeBlock discriminator(String table, ColumnRef column) {
        return CodeBlock.of("$T.field($L.getQualifiedName().append($T.name($S)), $T.class)", DSL, table, DSL,
            column.sqlName(), Object.class);
    }

    /** A participant's value, bound through the column's own type, so an enum column compares to its own type. */
    private static CodeBlock value(String table, ColumnRef column, String value) {
        return CodeBlock.of("$T.val($S, $L.$L.getDataType())", DSL, value, table, column.javaName());
    }
}
