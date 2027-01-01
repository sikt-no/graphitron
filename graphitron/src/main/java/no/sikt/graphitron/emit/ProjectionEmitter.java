package no.sikt.graphitron.emit;

import no.sikt.graphitron.render.TableAliasFragments;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.render.ColumnComparison;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Renders a table-bound type's projection unit, its {@code $project}, from the facts
 * {@link ProjectionQuery} reads, or names why it cannot yet. The generator writes every table-bound
 * type's unit ({@link #emitEvery}), with its nesting fields' fetchers ({@link NestingFetchers}).
 *
 * <p>A unit is emitted whole or not at all. Its fields are the type's own and, inline beneath a
 * nesting field, the nesting type's, each nesting level a method of the unit's class rather than a
 * class of its own. A column is projected by its identity, and a
 * node id by its key columns in key order, the encode being its reader's, and an
 * {@code @externalField} by its method called on the unit's row. A list read inline is a
 * multiset over the rows its path reaches, projected by the listed type's own unit, so it is
 * emitted only where that unit is.
 *
 * <p>{@code $project} takes a row gate after its environment, a condition on the row its table
 * names, which it ANDs into each correlated read whose name the unit's type owns as a discriminated
 * participant: the participant's fold hands it the discriminator equal to the participant's value,
 * so those reads run for its rows alone, and every other caller hands {@code DSL.noCondition()}.
 *
 * <p>Each nesting occurrence the store states can be absent projects one boolean, whatever the
 * selection, under an alias the unit's class declares once as a constant: whether the object is
 * absent on the row, its provable members being absent as its mode says, any of its non-null ones
 * or all of them: a member by its parent-row columns being null, or an inner nesting field by its own
 * absence.
 *
 * <p>Every reason is a fact not yet stated or a shape not yet rendered, and each closes as its node
 * lands; a generation run meeting one fails ({@link #emitEvery}), so each that remains is to become
 * a stored defect of basis {@code UNSUPPORTED}, and {@link Result.NotYet} goes.
 */
public final class ProjectionEmitter {

    private ProjectionEmitter() {}

    /** Why an occurrence of a unit is not rendered from the store yet. */
    public enum Reason {
        /**
         * A field resolved by a producer of its own, a split, a service, a batched or polymorphic
         * fetch, whose parent row must carry the columns its loader keys on, where no lift states
         * them on the unit's table: a producer whose source has no primary key, or one under a
         * record a producer handed over rather than a row the unit selects.
         */
        CHILD_PRODUCER_COLUMNS,
        /**
         * A child read inline down a path not rendered yet: one whose path is not one chain of steps
         * from the unit's row to its type's table, each joined on its column pairs, by its condition
         * method or both, a list with an order read against a table other than the one it lands on,
         * a list looked up by keys and limited by a page argument too, or a read whose condition
         * method the store states at another table than the one it lands on.
         */
        INLINE_CHILD,
        /**
         * A child read inline whose shape renders, but whose type's unit is not emitted, so there is
         * no unit to call: it closes when the callee's own refusals do.
         */
        CALLEE_NOT_EMITTED,
        /**
         * A node id down a path whose key the unit's row does not carry: a path of several steps, or
         * one foreign key onto a key other than the node's, which no column of the row pairs with
         * every key position ({@code graphitron_occurrence_node_id_carried}).
         */
        SCALAR_PATH,
        /**
         * A child read inline whose rows take the session, in the unit of a type bound to no table: the
         * store states which units take it for the table-bound types alone.
         */
        SESSION_UNSTATED,
        /**
         * A field the store states no way of reading on the unit's row, an {@code @externalField}
         * among them where no method is stated computing it from the unit's table.
         */
        UNSTATED
    }

    /** What emitting a unit yields: its class, or each occurrence not yet rendered with its reason. */
    public sealed interface Result {
        /** The unit's class, named for the type. */
        record Emitted(TypeSpec unit) implements Result {
            public Emitted {
                Objects.requireNonNull(unit, "unit");
            }
        }

        /** The occurrences not yet rendered, each with why. */
        record NotYet(List<Refusal> refusals) implements Result {
            public NotYet {
                refusals = List.copyOf(refusals);
            }
        }
    }

    /** One occurrence not yet rendered and why. */
    public record Refusal(String coordinate, Reason reason) {}

    private static final ClassName FIELD = ClassName.get("org.jooq", "Field");
    private static final ClassName DSL = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName SELECTED_FIELD = ClassName.get("graphql.schema", "SelectedField");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName CONDITION = ClassName.get("org.jooq", "Condition");
    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName LIST = ClassName.get(List.class);
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName SET = ClassName.get("java.util", "Set");
    private static final ClassName LINKED_HASH_SET = ClassName.get("java.util", "LinkedHashSet");
    private static final ClassName ARRAY_LIST = ClassName.get(ArrayList.class);
    private static final ClassName SORT_ORDER = ClassName.get("org.jooq", "SortOrder");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");

    /** The subpackage of the output package a type's unit lands in, where every caller calls it. */
    public static final String PACKAGE = "types";

    /** The class {@code type}'s unit is named in the output package {@code outputPackage}. */
    public static ClassName unitClass(String outputPackage, String type) {
        return ClassName.get(outputPackage + "." + PACKAGE, type);
    }

    /** The alias a unit projecting nothing selects, so its statement stays one column wide. */
    private static final String ROW_PRESENT = "__row_present__";

    /** What the name a nesting occurrence's absence is projected under starts with. */
    static final String ABSENCE_PREFIX = "__absent_";

    /**
     * The name the absence of the nesting occurrence {@code chain} reaches in {@code type}'s unit is
     * projected under: the prefix, the type and its delimiter, and the field names down to it, each
     * apart by the path delimiter.
     */
    static String absenceAlias(String type, List<String> chain) {
        return ABSENCE_PREFIX + type + "$" + String.join(PATH_DELIMITER, chain);
    }

    /** The constant a unit's class declares {@link #absenceAlias} under, for the nesting occurrence {@code chain} reaches. */
    static String absenceConstant(List<String> chain) {
        return "ABSENT$" + String.join("$", chain);
    }

    /** What the name a construct occurrence's slot is projected under starts with. */
    static final String SLOT_PREFIX = "__slot_";

    /**
     * The name the slot {@code slot} of the construct occurrence {@code chain} reaches in {@code type}'s
     * unit is projected under: the prefix, the type and its delimiter, the field names down to it and the
     * slot, each apart by the path delimiter. Two constructs of one type under one parent are apart by
     * their chains.
     */
    static String slotAlias(String type, List<String> chain, String slot) {
        return SLOT_PREFIX + type + "$" + String.join(PATH_DELIMITER, chain) + PATH_DELIMITER + slot;
    }

    /** The constant a unit's class declares {@link #slotAlias} under. */
    static String slotConstant(List<String> chain, String slot) {
        return identifier("SLOT$" + String.join("$", chain) + "$" + slot);
    }

    /** The subpackage of the output package the record a construct builds lands in. */
    public static final String CONSTRUCTS = "constructs";

    /** The record the type {@code type} a construct builds is, in the output package {@code outputPackage}. */
    public static ClassName constructRecordClass(String outputPackage, String type) {
        return ClassName.get(outputPackage + "." + CONSTRUCTS, type);
    }

    /** The record component and accessor the slot of {@code component} is held under. */
    public static String componentName(ConstructEmission.Component component) {
        return javax.lang.model.SourceVersion.isName(component.slot()) ? component.slot()
            : "slot" + component.position();
    }

    /** {@code name} with every character no Java identifier may hold replaced by an underscore. */
    private static String identifier(String name) {
        var out = new StringBuilder();
        name.codePoints().forEach(cp -> out.appendCodePoint(Character.isJavaIdentifierPart(cp) ? cp : '_'));
        return out.toString();
    }

    /** What a nesting level's result key is followed by in the names written beneath it. */
    static final String PATH_DELIMITER = "/";

    /**
     * What a written name starts with: a marker, then the owner and its delimiter where the name is
     * owned. The field readers compose the same prefix, so the two are held equal by a test until
     * both read their names from one place.
     */
    static String aliasPrefix(String owner) {
        return owner == null ? "__rk_" : "__rk_" + owner + "$";
    }

    /**
     * The unit's class, named by {@link #unitClass}, its fields read through the selection adapters in
     * {@code <outputPackage>.util}, or the occurrences that keep it from being emitted; a list it
     * reads inline is emitted only where it lists its own type.
     */
    public static Result emit(ProjectionQuery.Unit unit, String outputPackage) {
        return emitAll(Map.of(unit.type(), unit), outputPackage).get(unit.type());
    }

    /**
     * Each of {@code units} emitted into {@code outputPackage} or refused, by type. A list read
     * inline calls its listed type's unit, so a unit is emitted where its own occurrences render and
     * every unit it lists is emitted too: the units that can be are found by striking out, until
     * none is left to strike, each unit refusing an occurrence among those still standing, so two
     * units listing each other are emitted together.
     */
    public static Map<String, Result> emitAll(Map<String, ProjectionQuery.Unit> units, String outputPackage) {
        var callable = new LinkedHashMap<>(units);
        boolean struck = true;
        while (struck) {
            struck = callable.values().removeIf(unit -> !refusals(unit, callable, units).isEmpty());
        }
        var results = new LinkedHashMap<String, Result>();
        for (var unit : units.values()) {
            var refusals = refusals(unit, callable, units);
            results.put(unit.type(), refusals.isEmpty() ? new Result.Emitted(render(unit, callable, outputPackage))
                : new Result.NotYet(refusals));
        }
        return results;
    }

    /**
     * Each of {@code units} emitted into {@code outputPackage}, by type, as {@link #emitAll} emits it,
     * {@code reaches} what hands each type's rows to its {@code $project} ({@link ProjectionQuery#reaches}).
     * A unit not rendered fails the run here, naming each occurrence and why, rather than leaving its
     * callers calling a class not written; but one nothing live reaches has no caller, the store
     * stating no read of its fields, and is left out. A type is live where a field of a type with no
     * unit reaches it (a root operation, a nesting or record type), the entity dispatch does, or a live
     * unit reaches or calls it: a type reached only from units nothing live reaches, such as a cycle of
     * types no root seeds, is not.
     */
    public static Map<String, TypeSpec> emitEvery(Map<String, ProjectionQuery.Unit> units,
                                                  Map<String, List<String>> reaches, String outputPackage) {
        var results = emitAll(units, outputPackage);
        var live = new java.util.HashSet<String>();
        boolean grew = true;
        while (grew) {
            grew = false;
            for (var unit : units.values()) {
                String type = unit.type();
                if (!live.contains(type) && reaches.getOrDefault(type, List.of()).stream().anyMatch(coordinate -> {
                        int dot = coordinate.indexOf('.');
                        String parent = dot < 0 ? coordinate : coordinate.substring(0, dot);
                        return !units.containsKey(parent) || live.contains(parent);
                    })) {
                    live.add(type);
                    grew = true;
                }
                if (live.contains(type)) {
                    grew |= live.addAll(callees(unit));
                }
            }
        }
        var emitted = new java.util.TreeMap<String, TypeSpec>();
        var refused = new ArrayList<String>();
        results.forEach((type, result) -> {
            switch (result) {
                case Result.Emitted e -> emitted.put(type, e.unit());
                case Result.NotYet n -> {
                    if (live.contains(type)) {
                        n.refusals().forEach(r -> refused.add(r.coordinate() + " (" + r.reason() + ")"));
                    }
                }
            }
        });
        if (!refused.isEmpty()) {
            throw new IllegalStateException("Graphitron cannot render the projection of these fields yet: "
                + String.join(", ", refused));
        }
        return java.util.Collections.unmodifiableMap(emitted);
    }

    /** The types whose units {@code unit} calls, each of a child it reads inline, each once. */
    public static List<String> callees(ProjectionQuery.Unit unit) {
        var callees = new java.util.LinkedHashSet<String>();
        walk(unit.arms(), arm -> {
            if (inline(arm)) callees.add(arm.targetType());
        });
        return List.copyOf(callees);
    }

    /** The orders whose methods {@code unit} calls, each of a list it reads inline, each once. */
    public static List<OrderDispatchQuery.Order> orderCalls(ProjectionQuery.Unit unit) {
        var orders = new java.util.LinkedHashSet<OrderDispatchQuery.Order>();
        walk(unit.arms(), arm -> {
            if (inline(arm) && arm.listDepth() > 0 && arm.list() != null) {
                orders.addAll(orders(arm.list()));
            }
        });
        return List.copyOf(orders);
    }

    /**
     * The types whose conditions classes {@code unit} calls, each declaring a child it reads inline
     * narrowed by a condition method at the table it lands on, each once ({@link ConditionNames#call}).
     */
    public static List<String> conditionCalls(ProjectionQuery.Unit unit) {
        var types = new java.util.LinkedHashSet<String>();
        walk(unit.arms(), arm -> {
            if (inline(arm) && condition(arm, landing(arm, unit.key())) != null) types.add(arm.declaringType());
        });
        return List.copyOf(types);
    }

    /** A child read inline down a path, through its type's own unit; a {@code @pivot} calls none. */
    private static boolean inline(ProjectionQuery.Arm arm) {
        return "NESTED".equals(arm.reads()) && !arm.nesting() && !arm.pivoted();
    }

    /** Each arm among {@code arms} and, beneath a nesting field, its nested arms, each before those it nests. */
    private static void walk(List<ProjectionQuery.Arm> arms, java.util.function.Consumer<ProjectionQuery.Arm> visit) {
        for (var arm : arms) {
            visit.accept(arm);
            if (arm.nesting()) walk(arm.nested(), visit);
        }
    }

    private static List<Refusal> refusals(ProjectionQuery.Unit unit, Map<String, ProjectionQuery.Unit> callable,
                                          Map<String, ProjectionQuery.Unit> units) {
        var refusals = new ArrayList<Refusal>();
        refuse(unit, unit.arms(), callable, units, refusals);
        return refusals;
    }

    private static TypeSpec render(ProjectionQuery.Unit unit, Map<String, ProjectionQuery.Unit> callable,
                                   String outputPackage) {
        var occurrences = ClassName.get(outputPackage + ".util", "SelectionOccurrences");
        var table = ClassName.bestGuess(unit.table().tableClassName());
        var type = TypeSpec.classBuilder(unit.type())
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());
        var project = MethodSpec.methodBuilder("$project")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(LIST, fieldWildcard()))
            .addParameter(groupedType(), "grouped")
            .addParameter(table, "table")
            .addParameter(ENV, "env")
            .addParameter(CONDITION, "rowGate");
        if (unit.session()) {
            project.addParameter(DSL_CONTEXT, "dsl");
        }
        project.addStatement("$T<$T> fields = new $T<>()", SET, fieldWildcard(), LINKED_HASH_SET)
            .addStatement("$L(fields, grouped, table, env, $S, rowGate$L)", levelName(List.of()), "",
                ProjectionCalls.dslTail(unit.session()));
        // Each nesting occurrence's absence, whatever the selection: the fetcher reads it off the row.
        for (var nesting : absentNestings(unit.arms())) {
            String constant = absenceConstant(nesting.chain());
            type.addField(FieldSpec.builder(String.class, constant, Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .initializer("$S", absenceAlias(unit.type(), nesting.chain()))
                .build());
            project.addStatement("fields.add($T.field($L).as($L))", DSL, absenceCondition(nesting), constant);
        }
        // Each construct occurrence's slots, whatever the selection: its fetcher builds its record of them.
        for (var construct : constructs(unit.arms())) {
            for (var slot : construct.slots()) {
                String constant = slotConstant(construct.chain(), slot.slot());
                type.addField(FieldSpec.builder(String.class, constant, Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                    .initializer("$S", slotAlias(unit.type(), construct.chain(), slot.slot()))
                    .build());
                project.addStatement("fields.add($L.as($L))", slotColumn(slot), constant);
            }
        }
        type.addMethod(project
            .beginControlFlow("if (fields.isEmpty())")
            .addStatement("fields.add($T.inline(1).as($S))", DSL, ROW_PRESENT)
            .endControlFlow()
            .addStatement("return new $T<>(fields)", ARRAY_LIST)
            .build());
        levels(type, unit, List.of(), unit.arms(), table, occurrences, callable, outputPackage);
        return type.build();
    }

    /**
     * The record the type {@code type} a construct builds is: one component per slot its fields read,
     * in the record's order, each of the Java type every fill agrees on. Graphitron's own; no code but
     * the construct's fetcher and the type's field fetchers names it.
     */
    public static TypeSpec constructRecord(ConstructEmission.Type type) {
        var constructor = MethodSpec.constructorBuilder();
        for (var component : type.components()) {
            constructor.addParameter(CatalogRefs.decodeBindingType(component.javaType()), componentName(component));
        }
        return TypeSpec.recordBuilder(type.name())
            .addModifiers(Modifier.PUBLIC)
            .addJavadoc("The values a {@code @construct} builds {@code $L} of, one per slot its fields read.\n",
                type.name())
            .recordConstructor(constructor.build())
            .build();
    }

    /**
     * The fetcher of the field {@code read} of a type a construct builds, {@code public static Object
     * <field>(DataFetchingEnvironment env)}, as a store-owned field is registered, its source the record: a column field the component its slot names,
     * a foreign node id field its key components encoded, in key order, by the owner's foreign encoder,
     * which answers null where any of them is null. Null where the record is.
     */
    public static MethodSpec componentFetcher(String outputPackage, ConstructEmission.Type type,
                                              ConstructEmission.FieldRead read) {
        var record = constructRecordClass(outputPackage, type.name());
        var method = MethodSpec.methodBuilder(read.field())
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(ENV, "env")
            .addStatement("$T source = env.getSource()", Object.class)
            .beginControlFlow("if (source == null)")
            .addStatement("return null")
            .endControlFlow()
            .addStatement("$T value = ($T) source", record, record);
        return switch (read) {
            case ConstructEmission.ComponentRead component -> {
                var value = CodeBlock.of("value.$L()", componentName(type.component(component.slot())));
                yield method
                    .addStatement("return $L", component.literal()
                        ? no.sikt.graphitron.render.ColumnValuesRef.literal(outputPackage, value)
                        : value)
                    .build();
            }
            case ConstructEmission.ForeignNodeIdRead id -> method
                .addStatement("return $T.$L($L)", ClassName.get(outputPackage + ".util", "NodeIdEncoder"),
                    NodeIdHelperNames.encodeForeign(id.typeId()),
                    CodeBlock.join(id.slots().stream()
                        .map(slot -> CodeBlock.of("value.$L()", componentName(type.component(slot)))).toList(), ", "))
                .build();
        };
    }

    /**
     * The column filling {@code slot}, read off the unit's {@code table} local: what the unit selects under
     * the slot's alias, rendered here so a test can run it alone.
     */
    static CodeBlock slotColumn(ProjectionQuery.Slot slot) {
        return CodeBlock.of("table.$L", slot.column().javaName());
    }

    /** The construct arms among {@code arms} and beneath them, each before those it nests. */
    private static List<ProjectionQuery.Arm> constructs(List<ProjectionQuery.Arm> arms) {
        var found = new ArrayList<ProjectionQuery.Arm>();
        for (var arm : arms) {
            if (nesting(arm)) {
                if (arm.construct()) found.add(arm);
                found.addAll(constructs(arm.nested()));
            }
        }
        return found;
    }

    /** The nesting arms among {@code arms} and beneath them that can be absent, each before those it nests. */
    private static List<ProjectionQuery.Arm> absentNestings(List<ProjectionQuery.Arm> arms) {
        var found = new ArrayList<ProjectionQuery.Arm>();
        for (var arm : arms) {
            if (nesting(arm)) {
                if (arm.absence() != null) found.add(arm);
                found.addAll(absentNestings(arm.nested()));
            }
        }
        return found;
    }

    /**
     * Whether the nesting occurrence {@code arm} is absent on the row, as one condition over the
     * members the store says take part, in the order their fields are declared: a {@code COLUMNS}
     * member absent where any of its parent-row columns is null, a {@code NESTING} member by its own
     * absence; joined by {@code or} under {@code ANY}, by {@code and} under {@code ALL}.
     */
    static CodeBlock absenceCondition(ProjectionQuery.Arm arm) {
        var absence = arm.absence();
        var members = new ArrayList<CodeBlock>();
        for (var field : arm.nested()) {
            var member = absence.members().get(field.coordinate());
            if (member == null) continue;
            if (member.nesting()) {
                if (field.absence() == null) {
                    throw new IllegalStateException("The store states " + field.coordinate()
                        + " is proved by its own absence, but states none for it");
                }
                members.add(absenceCondition(field));
            } else {
                var nulls = member.columns().stream().map(c -> CodeBlock.of("table.$L.isNull()", c.javaName())).toList();
                members.add(nulls.size() == 1 ? nulls.get(0) : CodeBlock.of("$T.or($L)", DSL, CodeBlock.join(nulls, ", ")));
            }
        }
        if (members.isEmpty()) {
            // The mode rule states an absence only where some member takes part.
            throw new IllegalStateException("The store states " + arm.coordinate() + " can be absent, "
                + absence.mode() + ", but none of its fields takes part");
        }
        return CodeBlock.of("$T.$L($L)", DSL, absence.any() ? "or" : "and", CodeBlock.join(members, ", "));
    }

    /** Each arm beneath {@code arms} not yet rendered, with its reason, in the arms' order. */
    private static void refuse(ProjectionQuery.Unit unit, List<ProjectionQuery.Arm> arms,
                               Map<String, ProjectionQuery.Unit> callable, Map<String, ProjectionQuery.Unit> units,
                               List<Refusal> refusals) {
        for (var arm : arms) {
            var reason = reasonFor(arm, unit, callable, units);
            if (reason != null) {
                refusals.add(new Refusal(arm.coordinate(), reason));
            } else if (nesting(arm)) {
                refuse(unit, arm.nested(), callable, units, refusals);
            }
        }
    }

    /** Why {@code arm} is not rendered, or null where it is. */
    private static Reason reasonFor(ProjectionQuery.Arm arm, ProjectionQuery.Unit unit,
                                    Map<String, ProjectionQuery.Unit> callable, Map<String, ProjectionQuery.Unit> units) {
        var unitTable = unit.key();
        if ("PRODUCER".equals(arm.side())) return handed(arm, unitTable) ? null : Reason.CHILD_PRODUCER_COLUMNS;
        if (arm.reads() == null) return Reason.UNSTATED;
        return switch (arm.reads()) {
            case "EXPRESSION" -> expression(arm, unitTable) != null ? null : Reason.UNSTATED;
            case "NESTED" -> nesting(arm) ? null
                : arm.pivoted() ? pivotReason(arm, unitTable) : inlineReason(arm, unit, callable, units);
            case "COLUMN" -> (sameRow(arm) || carriedBack(arm)) && !projected(arm, unitTable).isEmpty()
                || terminal(arm, unitTable) != null || readsNothing(arm) ? null : Reason.SCALAR_PATH;
            default -> Reason.UNSTATED;
        };
    }

    /**
     * The expression an {@code @externalField} is computed by on the unit's row: the one the store
     * states at the unit's table, else null.
     */
    private static ProjectionQuery.Expression expression(ProjectionQuery.Arm arm, ProjectionQuery.TableKey unitTable) {
        String bound = unitTable.schema() + "." + unitTable.name();
        return arm.expressions().stream().filter(e -> e.bound().equals(bound)).findFirst().orElse(null);
    }

    /**
     * The column a scalar down a path reads where its steps land, or null where they cannot be
     * rendered as one correlated subselect: steps that are no chain from the unit's table
     * ({@link #landing}), a node id, whose key is read off the row where its path carries it back
     * ({@link #carriedBack}), or not one column on the last step's table.
     */
    private static ProjectionQuery.Column terminal(ProjectionQuery.Arm arm, ProjectionQuery.TableKey unitTable) {
        if (!arm.nodeKeys().isEmpty()) return null;
        var landing = landing(arm, unitTable);
        if (landing == null) return null;
        var columns = arm.columns().stream().filter(c -> c.table().equals(landing)).toList();
        return columns.size() == 1 ? columns.get(0) : null;
    }

    /**
     * The table a path lands on where it is one chain of rendered steps from the unit's table, each
     * stepping from where the one before reached, else null: no steps, or a step that
     * {@link #renders} not or that steps from another table.
     */
    private static ProjectionQuery.TableKey landing(ProjectionQuery.Arm arm, ProjectionQuery.TableKey unitTable) {
        if (arm.steps().isEmpty()) return null;
        var from = unitTable;
        for (var step : arm.steps()) {
            if (!renders(step) || !step.from().equals(from)) return null;
            from = step.to();
        }
        return from;
    }

    /**
     * A step {@link #on} renders: one joined on its column pairs, by its condition method, or on
     * its pairs with the method filtering beside them, or one calling a routine, joined laterally.
     */
    private static boolean renders(ProjectionQuery.Step step) {
        return !step.pairs().isEmpty() || step.method() != null || step.routine() != null;
    }

    /**
     * What {@code step} joins on, from the table aliased {@code from} to the one aliased {@code to}:
     * its column pairs, its condition method called with the two tables, or both, as the store states
     * them. The one place a step's correlation or {@code ON} condition is rendered, for a scalar's
     * subselect, a list's multiset and a single child's row alike.
     */
    static CodeBlock on(ProjectionQuery.Step step, String from, String to) {
        var parts = new ArrayList<CodeBlock>();
        if (!step.pairs().isEmpty()) {
            parts.add(pairs(step.pairs(), from, to));
        }
        if (step.method() != null) {
            parts.add(CodeBlock.of("$T.$L($L, $L)", ClassName.bestGuess(step.method().className()),
                step.method().methodName(), from, to));
        }
        if (parts.isEmpty()) {
            // landing refuses such a step, so no rendered shape reaches here.
            throw new IllegalStateException("A join path step from " + step.from() + " to " + step.to()
                + " states neither column pairs nor a condition method");
        }
        return parts.size() == 1 ? parts.get(0) : CodeBlock.of("$T.and($L)", DSL, CodeBlock.join(parts, ", "));
    }

    /** The first of {@code steps} as the condition on the unit's row: none where it calls a routine, whose arguments read the row. */
    private static CodeBlock correlated(List<ProjectionQuery.Step> steps) {
        var first = steps.getFirst();
        return first.routine() != null ? CodeBlock.of("$T.noCondition()", DSL) : on(first, "table", "x0");
    }

    /**
     * A lookup's path as a filter on the table it lands on, the last of {@code steps}: an {@code EXISTS}
     * over the aliases between, its first step correlated to the unit's row and its last to the landing
     * table, so the read returns each row the path reaches once however many routes reach it. A path of
     * one step has nothing between, its step the condition itself. No step of a lookup's path calls a
     * routine; the store refuses that.
     */
    private static CodeBlock reached(List<ProjectionQuery.Step> steps) {
        int last = steps.size() - 1;
        if (last == 0) return correlated(steps);
        var interior = CodeBlock.builder().add("$T.selectOne().from(x0)", DSL);
        for (int i = 1; i < last; i++) {
            interior.add("$L", joined(steps, i));
        }
        interior.add(".where($L).and($L)", correlated(steps), on(steps.get(last), "x" + (last - 1), "x" + last));
        return CodeBlock.of("$T.exists($L)", DSL, interior.build());
    }

    /** The join of the step at {@code i}, past the first: on what {@link #on} renders, laterally where it calls a routine. */
    private static CodeBlock joined(List<ProjectionQuery.Step> steps, int i) {
        return steps.get(i).routine() != null ? RoutineStepEmitter.join("x" + i)
            : CodeBlock.of(".join(x$L).on($L)", i, on(steps.get(i), "x" + (i - 1), "x" + i));
    }

    /**
     * Declares the step at {@code i} of {@code arm}'s path as {@code x<i>}, its SQL alias the expression
     * {@code as}: the table it reaches, or the call of the routine it steps by, its arguments read off
     * the field's own selection and the alias to its left.
     */
    private static CodeBlock declared(ProjectionQuery.Arm arm, int i, CodeBlock as) {
        var step = arm.steps().get(i);
        var table = ClassName.bestGuess(step.tableClassName());
        if (step.routine() != null) {
            return RoutineStepEmitter.declare(arm.coordinate(), step.routine(), table, "x" + i, as,
                i == 0 ? "table" : "x" + (i - 1),
                (type, local, path) -> ArgumentReads.valueIn(CodeBlock.of("sf.getArguments()"), type, local, path));
        }
        return CodeBlock.builder().addStatement("$T x$L = $T.$L.as($L)", table, i,
            ClassName.bestGuess(step.constantsClassName()), step.javaFieldName(), as).build();
    }

    /** Whether a routine {@code arm}'s path steps by is given an argument of the field. */
    private static boolean calledWithArguments(ProjectionQuery.Arm arm) {
        return arm.steps().stream().filter(step -> step.routine() != null)
            .flatMap(step -> step.routine().parameters().stream()).anyMatch(parameter -> !parameter.fromColumn());
    }

    /**
     * Why a child read inline down a path is not rendered, or null where it is: its own shape first,
     * judged against its type's unit whether or not that unit is emitted, then whether the unit it
     * calls is.
     *
     * <p>What narrows it is read as the store states it ({@link ProjectionQuery.Narrowing}): its keys,
     * its condition method and its page argument. An argument nothing of those takes would be dropped,
     * and the store states none: each argument of a table-bound field is a key, an order or a page, a
     * compared column, a {@code @condition} or a parameter of one, which the condition method reads, a routine
     * step's parameter, which the step's call reads, or stands under an overriding condition, which
     * stands in for it. So one left over is a bug in the model, as is a condition
     * method taking a batch's parent keys, which a read inline has none of, or one reading the session
     * in a unit the store states reads none.
     */
    private static Reason inlineReason(ProjectionQuery.Arm arm, ProjectionQuery.Unit unit,
                                       Map<String, ProjectionQuery.Unit> callable, Map<String, ProjectionQuery.Unit> units) {
        var unitTable = unit.key();
        var narrowing = arm.narrowing();
        if (!narrowing.uncovered().isEmpty()) {
            throw new IllegalStateException("Graphitron model bug (projection): the store states nothing reading "
                + String.join(", ", narrowing.uncovered()) + ", an argument of " + arm.coordinate()
                + ", read inline in " + unit.type() + "'s unit");
        }
        var target = units.get(arm.targetType());
        boolean shaped = arm.listDepth() > 0 ? inlineList(arm, unitTable, target) : singleChild(arm, unitTable, target);
        if (!shaped) return Reason.INLINE_CHILD;
        var condition = condition(arm, landing(arm, unitTable));
        if (condition != null && condition.takesKeys()) {
            throw new IllegalStateException("Graphitron model bug (projection): the store states the condition of "
                + arm.coordinate() + " takes its batch's parent keys, where a read inline has no batch");
        }
        boolean session = condition != null && condition.takesSession() || target.session();
        if (session && !unit.session() && !unit.bound()) return Reason.SESSION_UNSTATED;
        if (condition != null && condition.takesSession() && !unit.session()) {
            throw new IllegalStateException("Graphitron model bug (projection): the store states the condition of "
                + arm.coordinate() + " reads the session, and states no session read of " + unit.type()
                + "'s projection");
        }
        return callable.containsKey(arm.targetType()) ? null : Reason.CALLEE_NOT_EMITTED;
    }

    /**
     * Why a {@code @pivot} read inline is not rendered, or null where it is: a path that is no chain of
     * rendered steps to the table its columns are on. The store refuses a pivot it states nothing
     * for, so one without a row here is a fault of the model.
     */
    private static Reason pivotReason(ProjectionQuery.Arm arm, ProjectionQuery.TableKey unitTable) {
        if (arm.pivot() == null) {
            throw new IllegalStateException("Graphitron model bug: " + arm.coordinate()
                + " carries @pivot, but the store states no columns it reads and no defect at it");
        }
        return arm.pivot().table().equals(landing(arm, unitTable)) ? null : Reason.INLINE_CHILD;
    }

    /**
     * The condition method {@code arm} is filtered by at the table {@code landing} it lands on, null
     * where it has none: one stated at another table only is a shape {@link #conditioned} refuses.
     */
    private static RootQuery.Signature condition(ProjectionQuery.Arm arm, ProjectionQuery.TableKey landing) {
        return landing == null ? null : arm.narrowing().conditions().get(bound(landing));
    }

    /** {@code table} as a binding spells it, {@code schema.table}. */
    private static String bound(ProjectionQuery.TableKey table) {
        return table.schema() + "." + table.name();
    }

    /** Whether {@code arm}'s condition methods, if any, include one at the table {@code landing} it lands on. */
    private static boolean conditioned(ProjectionQuery.Arm arm, ProjectionQuery.TableKey landing) {
        return arm.narrowing().conditions().isEmpty() || condition(arm, landing) != null;
    }

    /**
     * A single object of a table-bound type read down one chain of rendered steps to the table of
     * its type's unit {@code target}, its condition method, if any, at that table. Its keys land on
     * that table, the table the occurrence binds ({@code graphitron_occurrence_lookup_key_landing}).
     */
    private static boolean singleChild(ProjectionQuery.Arm arm, ProjectionQuery.TableKey unitTable,
                                       ProjectionQuery.Unit target) {
        var landing = landing(arm, unitTable);
        return target != null && landing != null && landing.equals(target.key()) && conditioned(arm, landing);
    }

    /**
     * A list of one table-bound type read inline down one chain of rendered steps to the table of
     * its type's unit {@code target}, its condition method, if any, at that table: one looked up by
     * keys, its rows placed one per key, so no order is read and no page limits it; any other read
     * once, each of its orders read against that table, so its method takes the table the list lands on,
     * limited by its {@code first} where it has one; a connection's paging is read by a fetcher.
     */
    private static boolean inlineList(ProjectionQuery.Arm arm, ProjectionQuery.TableKey unitTable,
                                      ProjectionQuery.Unit target) {
        var list = arm.list();
        boolean keyed = !arm.narrowing().keys().isEmpty();
        if (arm.listDepth() != 1 || list != null && list.bounds().size() != 1
                || list == null && !keyed || keyed && !arm.narrowing().pages().isEmpty()
                || arm.narrowing().pages().size() > 1) {
            return false;
        }
        var landing = landing(arm, unitTable);
        if (target == null || landing == null || !landing.equals(target.key()) || !conditioned(arm, landing)) {
            return false;
        }
        return keyed || orders(list).stream().allMatch(order -> order.key().equals(landing));
    }

    /** The orders {@code list} can be read in, its default first where it has one, then its choices. */
    static List<OrderDispatchQuery.Order> orders(ProjectionQuery.ListRead list) {
        return list.dispatch() == null ? List.of() : list.dispatch().orders();
    }

    /**
     * A field fetched by a producer of its own whose lift states the columns of the unit's row its
     * keys are read off, all of them the unit's table's: the unit projects them for the producer.
     */
    private static boolean handed(ProjectionQuery.Arm arm, ProjectionQuery.TableKey unitTable) {
        return !arm.liftColumns().isEmpty() && arm.liftColumns().stream().allMatch(c -> c.table().equals(unitTable));
    }

    /** A nesting field, its fields read off its parent's row; anything else nested is read down a path. */
    private static boolean nesting(ProjectionQuery.Arm arm) {
        return arm.nesting();
    }

    /**
     * A node id down a path whose key the row carries: {@link ProjectionQuery} states a node id read
     * down steps with key columns only where its path's one foreign key carries every key position
     * back to a column of the row it departs.
     */
    private static boolean carriedBack(ProjectionQuery.Arm arm) {
        return !arm.steps().isEmpty() && !arm.nodeKeys().isEmpty();
    }

    /**
     * A read of its parent's row the store states no column for, which projects nothing: an accepting
     * type's voucher field, signed over nothing ({@link VoucherBindingQuery}).
     */
    private static boolean readsNothing(ProjectionQuery.Arm arm) {
        return sameRow(arm) && arm.columns().isEmpty() && arm.nodeKeys().isEmpty();
    }

    /** The occurrence's one path is empty: what it reads ends where its parent's row starts. */
    private static boolean sameRow(ProjectionQuery.Arm arm) {
        return arm.pathOrigins().equals(List.of("EMPTY"));
    }

    /**
     * The columns a rendered column arm projects: a node id's key columns where it packs them, its
     * own or those its path's one foreign key carries back to the row, else its columns, each on the
     * unit's own table; empty where any lies on another.
     */
    private static List<ProjectionQuery.Column> projected(ProjectionQuery.Arm arm, ProjectionQuery.TableKey unitTable) {
        var columns = arm.nodeKeys().isEmpty() ? arm.columns() : arm.nodeKeys();
        return columns.stream().allMatch(c -> c.table().equals(unitTable)) ? columns : List.of();
    }

    /**
     * One method per nesting level, the unit's own fields first, each nesting field's beneath, each
     * taking the statement's {@code dsl} last where the unit's projection reads the session.
     */
    private static void levels(TypeSpec.Builder type, ProjectionQuery.Unit unit, List<String> chain,
                               List<ProjectionQuery.Arm> arms, ClassName table, ClassName occurrences,
                               Map<String, ProjectionQuery.Unit> callable, String outputPackage) {
        var method = MethodSpec.methodBuilder(levelName(chain))
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addParameter(ParameterizedTypeName.get(SET, fieldWildcard()), "fields")
            .addParameter(groupedType(), "grouped")
            .addParameter(table, "table")
            .addParameter(ENV, "env")
            .addParameter(String.class, "rkPath")
            .addParameter(CONDITION, "rowGate");
        if (unit.session()) {
            method.addParameter(DSL_CONTEXT, "dsl");
        }
        method.beginControlFlow("for ($T entry : grouped.entrySet())", entryType());
        method.addStatement("$T sf = $T.canonical(entry.getKey(), entry.getValue())", SELECTED_FIELD, occurrences);
        method.beginControlFlow("switch (sf.getName())");
        for (var arm : arms) {
            method.addCode("case $S -> ", arm.field());
            method.addCode(armBody(arm, unit, occurrences, callable, outputPackage));
        }
        method.addCode("default -> { }\n");
        method.endControlFlow();
        method.endControlFlow();
        type.addMethod(method.build());
        for (var arm : arms) {
            if (nesting(arm)) {
                levels(type, unit, arm.chain(), arm.nested(), table, occurrences, callable, outputPackage);
            }
        }
    }

    /**
     * The statements one rendered arm adds its fields with. A nesting level takes the result keys
     * from the row's owner down to it, each followed by the path delimiter, which a name it writes
     * puts between the prefix and its own key, so every selection set nested into one row gets a
     * name space of its own; the readers compose the same name.
     */
    private static CodeBlock armBody(ProjectionQuery.Arm arm, ProjectionQuery.Unit unit, ClassName occurrences,
                                     Map<String, ProjectionQuery.Unit> callable, String outputPackage) {
        var unitTable = unit.key();
        if ("NESTED".equals(arm.reads()) && !nesting(arm)) {
            if (arm.pivoted()) return pivot(arm, occurrences, outputPackage);
            return arm.listDepth() > 0 ? multiset(arm, unit, occurrences, callable, outputPackage)
                : singleRow(arm, unit, occurrences, callable, outputPackage);
        }
        if (nesting(arm)) {
            return CodeBlock.of("$L(fields, $T.mergeByResultKey(entry.getValue()), table, env, rkPath + entry.getKey() + $S, rowGate$L);\n",
                levelName(arm.chain()), occurrences, PATH_DELIMITER, ProjectionCalls.dslTail(unit.session()));
        }
        if (!"PRODUCER".equals(arm.side()) && "EXPRESSION".equals(arm.reads())) {
            // Named for the field's result key under its owner, so aliased selections stay apart.
            var expression = expression(arm, unitTable);
            return CodeBlock.of("fields.add($T.$L(table).as($S + rkPath + entry.getKey()));\n",
                ClassName.bestGuess(expression.className()), expression.methodName(), aliasPrefix(arm.aliasOwner()));
        }
        var columns = "PRODUCER".equals(arm.side()) ? arm.liftColumns() : projected(arm, unitTable);
        var terminal = terminal(arm, unitTable);
        if (!"PRODUCER".equals(arm.side()) && terminal != null && !sameRow(arm)) {
            return subselect(arm, terminal, occurrences);
        }
        var body = CodeBlock.builder().add("{\n").indent();
        for (var column : columns) {
            body.addStatement("fields.add(table.$L)", column.javaName());
        }
        return body.unindent().add("}\n").build();
    }

    /**
     * A scalar down a path as one correlated subselect: the steps joined in order, each as
     * {@link #on} renders it, the first correlated to the unit's row, selecting the column the last step
     * lands on, at most one row of it, named for the field's result key under its owner.
     */
    private static CodeBlock subselect(ProjectionQuery.Arm arm, ProjectionQuery.Column terminal,
                                       ClassName occurrences) {
        var steps = arm.steps();
        var body = CodeBlock.builder().add("{\n").indent();
        if (calledWithArguments(arm)) {
            body.addStatement("$T.requireConsistentArguments(entry.getKey(), entry.getValue())", occurrences);
        }
        for (int i = 0; i < steps.size(); i++) {
            body.add(declared(arm, i, CodeBlock.of("$S", "x" + i)));
        }
        var select = CodeBlock.builder().add("$T.select(x$L.$L).from(x0)", DSL, steps.size() - 1, terminal.javaName());
        for (int i = 1; i < steps.size(); i++) {
            select.add("$L", joined(steps, i));
        }
        // One row, as a scalar takes: a path that fans out reads its first row rather than failing
        // the statement it is selected into.
        select.add(".where($L)$L.limit(1)", correlated(steps), rowGate(arm));
        body.addStatement("fields.add($T.field($L).as($S + rkPath + entry.getKey()))", DSL, select.build(),
            aliasPrefix(arm.aliasOwner()));
        return body.unindent().add("}\n").build();
    }

    /**
     * A list read inline as one correlated multiset: the steps joined in order, each as {@link #on}
     * renders it, the first correlated to the unit's row, selecting the listed type's unit over the
     * table the last step lands on, filtered by its condition method where it has one, named for the
     * field's result key under its owner. Each step's alias is one nesting level deeper than the
     * row's own ({@link TableAliasFragments}), so a list nested in a list of its own type never
     * shadows the row it is correlated to, however deep.
     *
     * <p>A list looked up by keys joins its keys' rows ({@link LookupKeyset}) to the table its path
     * lands on, the path read as a filter ({@link #reached}), and answers one slot per key in key order, {@code null} where a key matched no row, the matched rows placed by the index
     * each carries, no keys answering an empty list. Any other is read in the order the client picks or
     * else the default, each the sort fields its order's method returns over the table, at most as many
     * rows as its page argument asks for where it has one.
     */
    private static CodeBlock multiset(ProjectionQuery.Arm arm, ProjectionQuery.Unit unit, ClassName occurrences,
                                      Map<String, ProjectionQuery.Unit> callable, String outputPackage) {
        var steps = arm.steps();
        var list = arm.list();
        var narrowing = arm.narrowing();
        var body = CodeBlock.builder().add("{\n").indent();
        var used = aliases(body, arm, outputPackage);
        String listed = "x" + (steps.size() - 1);
        var dispatch = list == null ? null : list.dispatch();
        boolean keyed = !narrowing.keys().isEmpty();
        if (keyed || calledWithArguments(arm) || dispatch != null && dispatch.choice() != null || !narrowing.pages().isEmpty()
                || !narrowing.conditions().isEmpty()) {
            // The read takes the field's own arguments, so every occurrence under its result key has to
            // agree on them.
            body.addStatement("$T.requireConsistentArguments(entry.getKey(), entry.getValue())", occurrences);
        }
        if (keyed) {
            var keyset = keyset(arm, listed, used, outputPackage);
            body.add(keyset.reads());
            body.beginControlFlow("if ($L == 0)", LookupKeyset.COUNT);
            body.addStatement("fields.add($T.multiset($T.select($L).from($L).where($T.falseCondition())).as($S + rkPath + entry.getKey()))",
                DSL, DSL, callee(arm, occurrences, listed, callable, outputPackage), listed, DSL, aliasPrefix(arm.aliasOwner()));
            body.nextControlFlow("else");
            body.add(keyset.rows());
            var select = CodeBlock.builder().add("$T.select($L).select($L).from($L)", DSL,
                callee(arm, occurrences, listed, callable, outputPackage), keyset.indexField(), listed);
            select.add(".join($L).on($L)", keyset.names().input(), keyset.on());
            select.add("$L", where(arm, unit, listed, reached(steps), outputPackage));
            // The matched rows placed one per key, each at the index it carries.
            String found = LookupKeyset.localFor("found", used);
            String slots = LookupKeyset.localFor("slots", used);
            // The scatter is statements, so the lambda holding them is written out rather than as one statement.
            body.add("fields.add($T.multiset($L).convertFrom($L -> {\n$>", DSL, select.build(), found)
                .add(LookupKeyset.scatter(arm.coordinate(), CodeBlock.of("$L", found), slots, keyset.names(), used))
                .add("return $L;\n$<}).as($S + rkPath + entry.getKey()));\n", slots, aliasPrefix(arm.aliasOwner()));
            body.endControlFlow();
            return body.unindent().add("}\n").build();
        }
        if (dispatch != null) {
            body.add(OrderDispatchEmitter.ordered(dispatch, listed,
                argument -> CodeBlock.of("sf.getArguments().get($S)", argument), outputPackage));
        }
        var select = CodeBlock.builder().add("$T.select($L).from(x0)", DSL,
            callee(arm, occurrences, listed, callable, outputPackage));
        for (int i = 1; i < steps.size(); i++) {
            select.add("$L", joined(steps, i));
        }
        select.add("$L", where(arm, unit, listed, correlated(steps), outputPackage));
        if (dispatch != null) {
            select.add(".orderBy($L.$L())", OrderDispatchEmitter.ORDERED, OrderedEmitter.SORT_FIELDS);
        }
        for (var page : narrowing.pages()) {
            // The page argument is read off the field's own selection, absent meaning every row.
            select.add(".limit(sf.getArguments().get($S) == null ? $T.MAX_VALUE : ($T) sf.getArguments().get($S))",
                page, Integer.class, Integer.class, page);
        }
        body.addStatement("fields.add($T.multiset($L).as($S + rkPath + entry.getKey()))", DSL, select.build(),
            aliasPrefix(arm.aliasOwner()));
        return body.unindent().add("}\n").build();
    }

    /**
     * A {@code @pivot} as one correlated multiset of one row: each selected slot's aggregate
     * ({@link PivotUnitEmitter#selected}) over the rows the steps land on. An aggregate gives its row whether
     * or not any row matches, so the object is never null.
     */
    private static CodeBlock pivot(ProjectionQuery.Arm arm, ClassName occurrences, String outputPackage) {
        var steps = arm.steps();
        var body = CodeBlock.builder().add("{\n").indent();
        if (calledWithArguments(arm)) {
            body.addStatement("$T.requireConsistentArguments(entry.getKey(), entry.getValue())", occurrences);
        }
        for (int i = 0; i < steps.size(); i++) {
            body.add(declared(arm, i, TableAliasFragments.nested(outputPackage, "table",
                steps.get(i).javaFieldName(), String.valueOf(i))));
        }
        String read = "x" + (steps.size() - 1);
        body.add(PivotUnitEmitter.selected(arm.pivot(), read,
            CodeBlock.of("$T.mergeByResultKey(entry.getValue())", occurrences)));
        var select = CodeBlock.builder().add("$T.select(slots.values()).from(x0)", DSL);
        for (int i = 1; i < steps.size(); i++) {
            select.add("$L", joined(steps, i));
        }
        select.add(".where($L)$L", correlated(steps), rowGate(arm));
        body.addStatement("fields.add($T.multiset($L).as($S + rkPath + entry.getKey()))", DSL, select.build(),
            aliasPrefix(arm.aliasOwner()));
        return body.unindent().add("}\n").build();
    }

    /**
     * A single child read inline as the readers read one: a multiset of the listed type's unit over
     * the table the steps land on, correlated to the unit's row, filtered by its condition method where
     * it has one and narrowed by its lookup keys where it has them ({@link LookupKeyset}), null exactly
     * where it finds no row. Each key's value is read once off the field's arguments, an input object's
     * field off the object it takes; a node id that does not decode fails the field, and a key with no
     * value matches no row, as no keys do. A keyed single reads its path as a filter ({@link #reached}),
     * so the row its keys identify comes back once however many routes reach it. An unkeyed single's
     * path reaches one row, or it fans out and reads two, so the field's reader fails where a second
     * comes back rather than answering the first.
     */
    private static CodeBlock singleRow(ProjectionQuery.Arm arm, ProjectionQuery.Unit unit, ClassName occurrences,
                                       Map<String, ProjectionQuery.Unit> callable, String outputPackage) {
        var steps = arm.steps();
        var narrowing = arm.narrowing();
        var body = CodeBlock.builder().add("{\n").indent();
        var used = aliases(body, arm, outputPackage);
        String listed = "x" + (steps.size() - 1);
        boolean keyed = !narrowing.keys().isEmpty();
        if (keyed || calledWithArguments(arm) || !narrowing.conditions().isEmpty()) {
            // The read takes the field's own arguments, so every occurrence under its result key has to
            // agree on them.
            body.addStatement("$T.requireConsistentArguments(entry.getKey(), entry.getValue())", occurrences);
        }
        var select = CodeBlock.builder();
        LookupKeyset.Rendered keyset = null;
        if (keyed) {
            keyset = keyset(arm, listed, used, outputPackage);
            body.add(keyset.reads());
            select.add("$T.select($L).from($L)", DSL, callee(arm, occurrences, listed, callable, outputPackage), listed);
            select.add(".join($L).on($L)", keyset.names().input(), keyset.on());
            select.add("$L", where(arm, unit, listed, reached(steps), outputPackage));
        } else {
            select.add("$T.select($L).from(x0)", DSL, callee(arm, occurrences, listed, callable, outputPackage));
            for (int i = 1; i < steps.size(); i++) {
                select.add("$L", joined(steps, i));
            }
            select.add("$L", where(arm, unit, listed, correlated(steps), outputPackage));
        }
        select.add(".limit(2)");
        var add = CodeBlock.of("fields.add($T.multiset($L).as($S + rkPath + entry.getKey()))", DSL, select.build(),
            aliasPrefix(arm.aliasOwner()));
        if (keyset == null) {
            body.addStatement("$L", add);
        } else if (keyset.counted()) {
            body.beginControlFlow("if ($L == 0)", LookupKeyset.COUNT);
            body.addStatement("fields.add($T.multiset($T.select($L).from($L).where($T.falseCondition())).as($S + rkPath + entry.getKey()))",
                DSL, DSL, callee(arm, occurrences, listed, callable, outputPackage), listed, DSL, aliasPrefix(arm.aliasOwner()));
            body.nextControlFlow("else");
            body.add(keyset.rows());
            body.addStatement("$L", add);
            body.endControlFlow();
        } else {
            body.add(keyset.rows());
            body.addStatement("$L", add);
        }
        return body.unindent().add("}\n").build();
    }

    /**
     * Declares one alias per step, each one nesting level deeper than the row's own, into {@code body},
     * and answers the locals the arm's block holds by then, which a keyset's locals keep apart from.
     */
    private static java.util.Set<String> aliases(CodeBlock.Builder body, ProjectionQuery.Arm arm,
                                                 String outputPackage) {
        var used = new java.util.HashSet<>(java.util.Set.of("fields", "grouped", "table", "env", "rkPath", "rowGate",
            "dsl", "entry", "sf", OrderDispatchEmitter.ORDERED));
        for (int i = 0; i < arm.steps().size(); i++) {
            var step = arm.steps().get(i);
            body.add(declared(arm, i, TableAliasFragments.nested(outputPackage, "table",
                step.javaFieldName(), String.valueOf(i))));
            used.add("x" + i);
            if (step.routine() != null) {
                for (var parameter : step.routine().parameters()) used.add("x" + i + "_" + parameter.name());
            }
        }
        return used;
    }

    /** {@code arm}'s keys as rows keyed at the table aliased {@code listed}, read off the field's own arguments. */
    private static LookupKeyset.Rendered keyset(ProjectionQuery.Arm arm, String listed, java.util.Set<String> used,
                                                String outputPackage) {
        var names = new LookupKeyset.Locals(LookupKeyset.localFor("input", used), LookupKeyset.localFor("keys", used),
            KeyedValues.INDEX);
        return LookupKeyset.render(arm.field(), arm.narrowing().keys(), listed,
            (argument, list) -> list ? CodeBlock.of("($T<?>) sf.getArguments().get($S)", LIST, argument)
                : CodeBlock.of("sf.getArguments().get($S)", argument), false, names, used, outputPackage);
    }

    /**
     * The correlated read's {@code WHERE}: {@code correlation}, tying the read to the unit's row, the row
     * gate where the participant owns the name, and the condition method at the table aliased
     * {@code listed}, called with the field's own arguments ({@link ConditionNames#call}).
     */
    private static CodeBlock where(ProjectionQuery.Arm arm, ProjectionQuery.Unit unit, String listed,
                                   CodeBlock correlation, String outputPackage) {
        var where = CodeBlock.builder().add(".where($L)$L", correlation, rowGate(arm));
        var condition = condition(arm, landing(arm, unit.key()));
        if (condition != null) {
            where.add(".and($L)", ConditionNames.call(outputPackage, arm.declaringType(),
                ConditionNames.method(arm.field()), condition, CodeBlock.of("sf.getArguments()"), listed, null));
        }
        return where.build();
    }

    /**
     * A step's column pairs as one condition, each pair's from column on {@code from} equal to its to
     * column on {@code to}, the two reconciled where a converter has made their Java types differ.
     */
    private static CodeBlock pairs(List<ProjectionQuery.Pair> pairs, String from, String to) {
        var condition = CodeBlock.builder();
        for (int i = 0; i < pairs.size(); i++) {
            if (i > 0) condition.add(".and(");
            var pair = pairs.get(i);
            condition.add("$L", ColumnComparison.equality(CodeBlock.of("$L.$L", to, pair.toJavaName()),
                CatalogRefs.decodeBindingType(pair.toType()), CodeBlock.of("$L.$L", from, pair.fromJavaName()),
                CatalogRefs.decodeBindingType(pair.fromType())));
            if (i > 0) condition.add(")");
        }
        return condition.build();
    }

    /**
     * The listed type's unit over the table the steps land on, {@code listed}, as a correlated read
     * selects it: the read's own WHERE confines its rows, so the unit is handed no gate of its own.
     */
    private static CodeBlock callee(ProjectionQuery.Arm arm, ClassName occurrences, String listed,
                                    Map<String, ProjectionQuery.Unit> callable, String outputPackage) {
        return ProjectionCalls.fromGrouped(unitClass(outputPackage, arm.targetType()),
            CodeBlock.of("$T.mergeByResultKey(entry.getValue())", occurrences), CodeBlock.of("$L", listed),
            ProjectionCalls.NO_ROW_GATE, callable.get(arm.targetType()).session());
    }

    /**
     * {@code .and(rowGate)} where the participant owns the name {@code arm} is written under, so its
     * correlated read runs for the participant's rows alone; nothing where another type owns the
     * name, which every participant's rows read from one term. The unit is handed the gate as
     * {@code rowGate} and every level passes it on; a nesting level's fields are owned by no
     * participant today, so none of them reads it.
     */
    private static CodeBlock rowGate(ProjectionQuery.Arm arm) {
        return arm.participantOwned() ? CodeBlock.of(".and(rowGate)") : CodeBlock.of("");
    }

    /** The method projecting the fields of the nesting level {@code chain} reaches, the unit's own at the empty chain. */
    private static String levelName(List<String> chain) {
        return chain.isEmpty() ? "own" : "nested$" + String.join("$", chain);
    }

    private static TypeName fieldWildcard() {
        return ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
    }

    private static TypeName groupedType() {
        return ParameterizedTypeName.get(MAP, ClassName.get(String.class), ParameterizedTypeName.get(LIST, SELECTED_FIELD));
    }

    private static TypeName entryType() {
        return ParameterizedTypeName.get(ClassName.get("java.util", "Map", "Entry"), ClassName.get(String.class),
            ParameterizedTypeName.get(LIST, SELECTED_FIELD));
    }
}
