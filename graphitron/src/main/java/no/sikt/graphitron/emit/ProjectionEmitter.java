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
 * {@link ProjectionQuery} reads, or names why it cannot yet. The generator writes the units
 * {@link ProjectionFlip} flips, with their nesting fields' fetchers ({@link #nestingFetcher}); the
 * walk's {@code ProjectionUnitRenderer} renders the rest.
 *
 * <p>A unit is emitted whole or not at all. Its fields are the type's own and, inline beneath a
 * nesting field, the nesting type's, each nesting level a method of the unit's class rather than a
 * class of its own. A column is projected by its identity, as the walk's unit projects it, and a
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
 * lands; at the flip each that remains becomes a stored defect of basis {@code UNSUPPORTED}, and
 * {@link Result.NotYet} goes.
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
         * A child read inline down a path not rendered yet: one whose path is not one chain of
         * column-pair joins from the unit's row to its type's table, none joined or filtered by a
         * condition method, whose type's unit is not
         * emitted, a list with an order read against a table other than the one it lands on, or a
         * single child looked up by a key the read does not render, a node id or an input object's
         * field.
         */
        INLINE_CHILD,
        /**
         * A list read inline that an argument other than its {@code @orderBy} or a
         * {@code @condition} narrows: the multiset renders no filter yet.
         */
        NARROWED_LIST,
        /**
         * A scalar whose column lies down a path that is not one subselect of column-pair joins
         * from the unit's row: a step joining by a condition method or a routine, a step a condition
         * method filters beside its column pairs, or a node id down a path.
         */
        SCALAR_PATH,
        /** A {@code @pivot}: held back until the store states the pivot at its occurrence. */
        PIVOT,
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
    private static final ClassName LIST = ClassName.get(List.class);
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName SET = ClassName.get("java.util", "Set");
    private static final ClassName LINKED_HASH_SET = ClassName.get("java.util", "LinkedHashSet");
    private static final ClassName ARRAY_LIST = ClassName.get(ArrayList.class);
    private static final ClassName SORT_FIELD = ClassName.get("org.jooq", "SortField");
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
            struck = callable.values().removeIf(unit -> !refusals(unit, callable).isEmpty());
        }
        var results = new LinkedHashMap<String, Result>();
        for (var unit : units.values()) {
            var refusals = refusals(unit, callable);
            results.put(unit.type(), refusals.isEmpty() ? new Result.Emitted(render(unit, callable, outputPackage))
                : new Result.NotYet(refusals));
        }
        return results;
    }

    private static List<Refusal> refusals(ProjectionQuery.Unit unit, Map<String, ProjectionQuery.Unit> callable) {
        var refusals = new ArrayList<Refusal>();
        refuse(unit, unit.arms(), callable, refusals);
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
            .addParameter(CONDITION, "rowGate")
            .addStatement("$T<$T> fields = new $T<>()", SET, fieldWildcard(), LINKED_HASH_SET)
            .addStatement("$L(fields, grouped, table, env, $S, rowGate)", levelName(List.of()), "");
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
        levels(type, List.of(), unit.arms(), table, occurrences, unit.key(), callable, outputPackage);
        return type.build();
    }

    /**
     * The fetcher of a nesting field whose unit the store emits, {@code public static Object
     * <field>(Object source)}: the row it is projected on, or null where its unit projects its
     * absence and the row states it absent. One the store states no absence for is never absent.
     */
    public static MethodSpec nestingFetcher(String outputPackage, ProjectionFlip.Nesting nesting) {
        var method = MethodSpec.methodBuilder(nesting.field())
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(Object.class, "source");
        if (!nesting.absent()) {
            return method.addStatement("return source").build();
        }
        return method.addStatement("return $T.TRUE.equals((($T) source).get($T.$L, $T.class)) ? null : source",
            Boolean.class, RECORD, unitClass(outputPackage, nesting.unitType()), absenceConstant(nesting.chain()),
            Boolean.class).build();
    }

    /**
     * The fetcher of a {@code @construct} field whose unit the store emits, {@code public static Object
     * <field>(Object source)}: null where its unit projects its absence and the row states it absent,
     * else the record of {@code type}, its components read off the row under their slot aliases, in the
     * record's order.
     */
    public static MethodSpec constructFetcher(String outputPackage, ProjectionFlip.Nesting nesting,
                                              ConstructEmission.Type type, List<ProjectionQuery.Slot> slots) {
        var unit = unitClass(outputPackage, nesting.unitType());
        var method = MethodSpec.methodBuilder(nesting.field())
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(Object.class, "source")
            .addStatement("$T row = ($T) source", RECORD, RECORD);
        if (nesting.absent()) {
            method.beginControlFlow("if ($T.TRUE.equals(row.get($T.$L, $T.class)))", Boolean.class, unit,
                    absenceConstant(nesting.chain()), Boolean.class)
                .addStatement("return null")
                .endControlFlow();
        }
        var values = new ArrayList<CodeBlock>();
        for (var component : type.components()) {
            var slot = slots.stream().filter(sl -> sl.slot().equals(component.slot())).findFirst()
                .orElseThrow(() -> new IllegalStateException("The store states no column filling the slot "
                    + component.slot() + " of " + type.name() + " under " + nesting.coordinate()));
            values.add(CodeBlock.of("row.get($T.$L, $T.class)", unit, slotConstant(nesting.chain(), slot.slot()),
                CatalogRefs.decodeBindingType(component.javaType())));
        }
        return method.addStatement("return new $T($L)", constructRecordClass(outputPackage, type.name()),
            CodeBlock.join(values, ", ")).build();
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
            case ConstructEmission.ComponentRead component -> method
                .addStatement("return value.$L()", componentName(type.component(component.slot())))
                .build();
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
                               Map<String, ProjectionQuery.Unit> callable, List<Refusal> refusals) {
        for (var arm : arms) {
            var reason = reasonFor(arm, unit.key(), callable);
            if (reason != null) {
                refusals.add(new Refusal(arm.coordinate(), reason));
            } else if (nesting(arm)) {
                refuse(unit, arm.nested(), callable, refusals);
            }
        }
    }

    /** Why {@code arm} is not rendered, or null where it is. */
    private static Reason reasonFor(ProjectionQuery.Arm arm, ProjectionQuery.TableKey unitTable,
                                    Map<String, ProjectionQuery.Unit> callable) {
        if (arm.pivot()) return Reason.PIVOT;
        if ("PRODUCER".equals(arm.side())) return handed(arm, unitTable) ? null : Reason.CHILD_PRODUCER_COLUMNS;
        if (arm.reads() == null) return Reason.UNSTATED;
        return switch (arm.reads()) {
            case "EXPRESSION" -> expression(arm, unitTable) != null ? null : Reason.UNSTATED;
            case "NESTED" -> nesting(arm) ? null : inlineReason(arm, unitTable, callable);
            case "COLUMN" -> sameRow(arm) && !projected(arm, unitTable).isEmpty() || terminal(arm, unitTable) != null
                ? null : Reason.SCALAR_PATH;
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
     * rendered as one correlated subselect: no steps, a step joining on no column pair or carrying
     * a condition method, steps not chained from the unit's table, a node id, or not one column on
     * the last step's table.
     */
    private static ProjectionQuery.Column terminal(ProjectionQuery.Arm arm, ProjectionQuery.TableKey unitTable) {
        var steps = arm.steps();
        if (steps.isEmpty() || !arm.nodeKeys().isEmpty()) return null;
        var from = unitTable;
        for (var step : steps) {
            if (!pairsOnly(step) || !step.from().equals(from)) return null;
            from = step.to();
        }
        var landing = from;
        var columns = arm.columns().stream().filter(c -> c.table().equals(landing)).toList();
        return columns.size() == 1 ? columns.get(0) : null;
    }

    /**
     * The table a path lands on where it is one chain of column-pair joins from the unit's table,
     * else null.
     */
    private static ProjectionQuery.TableKey landing(ProjectionQuery.Arm arm, ProjectionQuery.TableKey unitTable) {
        if (arm.steps().isEmpty()) return null;
        var from = unitTable;
        for (var step : arm.steps()) {
            if (!pairsOnly(step) || !step.from().equals(from)) return null;
            from = step.to();
        }
        return from;
    }

    /**
     * A step joined on its column pairs alone: one a condition method joins, or filters beside its
     * pairs, is not rendered yet, so the hop is refused rather than rendered without its condition.
     */
    private static boolean pairsOnly(ProjectionQuery.Step step) {
        return !step.pairs().isEmpty() && !step.conditioned();
    }

    /** Why a child read inline down a path is not rendered, or null where it is. */
    private static Reason inlineReason(ProjectionQuery.Arm arm, ProjectionQuery.TableKey unitTable,
                                       Map<String, ProjectionQuery.Unit> callable) {
        if (arm.listDepth() > 0) {
            return narrowed(arm) ? Reason.NARROWED_LIST : inlineList(arm, unitTable, callable) ? null : Reason.INLINE_CHILD;
        }
        return singleChild(arm, unitTable, callable) ? null : Reason.INLINE_CHILD;
    }

    /**
     * A single object of a table-bound type read down one chain of column-pair joins to its type's
     * table, nothing narrowing it but lookup keys its read renders, and its type's unit emitted.
     */
    private static boolean singleChild(ProjectionQuery.Arm arm, ProjectionQuery.TableKey unitTable,
                                       Map<String, ProjectionQuery.Unit> callable) {
        var single = arm.single();
        if (!arm.targetTable() || single.narrowed() || single.otherKeys()) return false;
        var callee = callable.get(arm.targetType());
        var landing = landing(arm, unitTable);
        return callee != null && landing != null && landing.equals(callee.key())
            && single.keys().stream().allMatch(k -> k.column().table().equals(landing));
    }

    /** A list read inline that an argument besides its order's or a {@code @condition} narrows. */
    private static boolean narrowed(ProjectionQuery.Arm arm) {
        return arm.listDepth() > 0 && arm.list() != null && arm.list().narrowed();
    }

    /**
     * A list of one table-bound type read inline down one chain of column-pair joins to that type's
     * table, each of its orders read against that table, so its method takes the table the list
     * lands on, and whose type's unit is emitted.
     */
    private static boolean inlineList(ProjectionQuery.Arm arm, ProjectionQuery.TableKey unitTable,
                                      Map<String, ProjectionQuery.Unit> callable) {
        var list = arm.list();
        if (arm.listDepth() != 1 || !arm.targetTable() || list == null || list.bounds().size() != 1) {
            return false;
        }
        var callee = callable.get(arm.targetType());
        var landing = landing(arm, unitTable);
        if (callee == null || landing == null || !landing.equals(callee.key())) return false;
        return orders(list).stream().allMatch(order -> order.table().equals(landing));
    }

    /** The orders {@code list} can be read in, its default first where it has one, then its choices. */
    static List<ProjectionQuery.Order> orders(ProjectionQuery.ListRead list) {
        var orders = new ArrayList<ProjectionQuery.Order>();
        if (list.defaultOrder() != null) orders.add(list.defaultOrder());
        if (list.choice() != null) orders.addAll(list.choice().orders());
        return orders;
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

    /** The occurrence's one path is empty: what it reads ends where its parent's row starts. */
    private static boolean sameRow(ProjectionQuery.Arm arm) {
        return arm.pathOrigins().equals(List.of("EMPTY"));
    }

    /**
     * The columns a rendered column arm projects: a node id's key columns where it packs them,
     * else its columns, each on the unit's own table; empty where any lies on another.
     */
    private static List<ProjectionQuery.Column> projected(ProjectionQuery.Arm arm, ProjectionQuery.TableKey unitTable) {
        var columns = arm.nodeKeys().isEmpty() ? arm.columns() : arm.nodeKeys();
        return columns.stream().allMatch(c -> c.table().equals(unitTable)) ? columns : List.of();
    }

    /** One method per nesting level, the unit's own fields first, each nesting field's beneath. */
    private static void levels(TypeSpec.Builder type, List<String> chain, List<ProjectionQuery.Arm> arms,
                               ClassName table, ClassName occurrences, ProjectionQuery.TableKey unitTable,
                               Map<String, ProjectionQuery.Unit> callable, String outputPackage) {
        var method = MethodSpec.methodBuilder(levelName(chain))
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addParameter(ParameterizedTypeName.get(SET, fieldWildcard()), "fields")
            .addParameter(groupedType(), "grouped")
            .addParameter(table, "table")
            .addParameter(ENV, "env")
            .addParameter(String.class, "rkPath")
            .addParameter(CONDITION, "rowGate");
        method.beginControlFlow("for ($T entry : grouped.entrySet())", entryType());
        method.addStatement("$T sf = $T.canonical(entry.getKey(), entry.getValue())", SELECTED_FIELD, occurrences);
        method.beginControlFlow("switch (sf.getName())");
        for (var arm : arms) {
            method.addCode("case $S -> ", arm.field());
            method.addCode(armBody(arm, occurrences, unitTable, callable, outputPackage));
        }
        method.addCode("default -> { }\n");
        method.endControlFlow();
        method.endControlFlow();
        type.addMethod(method.build());
        for (var arm : arms) {
            if (nesting(arm)) {
                levels(type, arm.chain(), arm.nested(), table, occurrences, unitTable, callable, outputPackage);
            }
        }
    }

    /**
     * The statements one rendered arm adds its fields with. A nesting level takes the result keys
     * from the row's owner down to it, each followed by the path delimiter, which a name it writes
     * puts between the prefix and its own key, so every selection set nested into one row gets a
     * name space of its own; the readers compose the same name.
     */
    private static CodeBlock armBody(ProjectionQuery.Arm arm, ClassName occurrences, ProjectionQuery.TableKey unitTable,
                                     Map<String, ProjectionQuery.Unit> callable, String outputPackage) {
        if ("NESTED".equals(arm.reads()) && !nesting(arm)) {
            return arm.listDepth() > 0 ? multiset(arm, occurrences, outputPackage) : singleRow(arm, occurrences, outputPackage);
        }
        if (nesting(arm)) {
            return CodeBlock.of("$L(fields, $T.mergeByResultKey(entry.getValue()), table, env, rkPath + entry.getKey() + $S, rowGate);\n",
                levelName(arm.chain()), occurrences, PATH_DELIMITER);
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
            return subselect(arm, terminal);
        }
        var body = CodeBlock.builder().add("{\n").indent();
        for (var column : columns) {
            body.addStatement("fields.add(table.$L)", column.javaName());
        }
        return body.unindent().add("}\n").build();
    }

    /**
     * A scalar down a path as one correlated subselect: the steps joined in order, each on its
     * column pairs, the first correlated to the unit's row, selecting the column the last step
     * lands on, at most one row of it, named for the field's result key under its owner.
     */
    private static CodeBlock subselect(ProjectionQuery.Arm arm, ProjectionQuery.Column terminal) {
        var steps = arm.steps();
        var body = CodeBlock.builder().add("{\n").indent();
        for (int i = 0; i < steps.size(); i++) {
            var step = steps.get(i);
            body.addStatement("var x$L = $T.$L.as($S)", i, ClassName.bestGuess(step.constantsClassName()),
                step.javaFieldName(), "x" + i);
        }
        var select = CodeBlock.builder().add("$T.select(x$L.$L).from(x0)", DSL, steps.size() - 1, terminal.javaName());
        for (int i = 1; i < steps.size(); i++) {
            select.add(".join(x$L).on($L)", i, pairs(steps.get(i).pairs(), "x" + (i - 1), "x" + i));
        }
        // One row, as a scalar takes: a path that fans out reads its first row rather than failing
        // the statement it is selected into.
        select.add(".where($L)$L.limit(1)", pairs(steps.get(0).pairs(), "table", "x0"), rowGate(arm));
        body.addStatement("fields.add($T.field($L).as($S + rkPath + entry.getKey()))", DSL, select.build(),
            aliasPrefix(arm.aliasOwner()));
        return body.unindent().add("}\n").build();
    }

    /**
     * A list read inline as one correlated multiset: the steps joined in order, each on its column
     * pairs, the first correlated to the unit's row, selecting the listed type's unit over the
     * table the last step lands on, in the order the client picks or else the default, each the
     * sort fields its order's method returns over that table, named for the field's result key under
     * its owner. Each step's alias is one nesting level deeper than the
     * row's own ({@link TableAliasFragments}), so a list nested in a list of its own type never
     * shadows the row it is correlated to, however deep.
     */
    private static CodeBlock multiset(ProjectionQuery.Arm arm, ClassName occurrences, String outputPackage) {
        var steps = arm.steps();
        var list = arm.list();
        var body = CodeBlock.builder().add("{\n").indent();
        for (int i = 0; i < steps.size(); i++) {
            var step = steps.get(i);
            body.addStatement("var x$L = $T.$L.as($L)", i,
                ClassName.bestGuess(step.constantsClassName()), step.javaFieldName(),
                TableAliasFragments.nested(outputPackage, "table", step.javaFieldName(), String.valueOf(i)));
        }
        String listed = "x" + (steps.size() - 1);
        body.addStatement("$T<$T<?>> order = new $T<>()", LIST, SORT_FIELD, ARRAY_LIST);
        if (list.choice() != null) {
            var choice = list.choice();
            // The order is read off the field's own arguments, so every occurrence under its result
            // key has to agree on them.
            body.addStatement("$T.requireConsistentArguments(entry.getKey(), entry.getValue())", occurrences);
            body.addStatement("$T chosen = sf.getArguments().get($S)", Object.class, choice.argument());
            body.beginControlFlow("if (chosen instanceof $T<?, ?> pick)", MAP);
            body.addStatement("$T dir = $S.equals(String.valueOf(pick.get($S))) ? $T.DESC : $T.ASC", SORT_ORDER,
                "DESC", choice.directionField(), SORT_ORDER, SORT_ORDER);
            body.beginControlFlow("switch (String.valueOf(pick.get($S)))", choice.sortField());
            for (var order : choice.orders()) {
                body.add("case $S -> order.addAll($L);\n", order.value(), orderCall(order, listed, "dir", outputPackage));
            }
            body.add("default -> { }\n");
            body.endControlFlow();
            body.endControlFlow();
        }
        if (list.defaultOrder() != null) {
            body.beginControlFlow("if (order.isEmpty())");
            body.addStatement("order.addAll($L)", orderCall(list.defaultOrder(), listed, null, outputPackage));
            body.endControlFlow();
        }
        var select = CodeBlock.builder().add("$T.select($L).from(x0)", DSL, callee(arm, occurrences, listed, outputPackage));
        for (int i = 1; i < steps.size(); i++) {
            select.add(".join(x$L).on($L)", i, pairs(steps.get(i).pairs(), "x" + (i - 1), "x" + i));
        }
        select.add(".where($L)$L.orderBy(order)", pairs(steps.get(0).pairs(), "table", "x0"), rowGate(arm));
        body.addStatement("fields.add($T.multiset($L).as($S + rkPath + entry.getKey()))", DSL, select.build(),
            aliasPrefix(arm.aliasOwner()));
        return body.unindent().add("}\n").build();
    }

    /**
     * The sort fields of {@code order} over the list's table {@code table}, as its order's method returns
     * them: in the request's direction {@code dir} where a client picks it, the method's directed
     * overload, else in its written directions.
     */
    private static CodeBlock orderCall(ProjectionQuery.Order order, String table, String dir, String outputPackage) {
        var unit = OrderMethodEmitter.className(outputPackage, ClassName.bestGuess(order.constantsClassName()),
            ClassName.bestGuess(order.tableClassName()));
        var method = OrderMethodEmitter.methodName(order.choice());
        return dir == null
            ? CodeBlock.of("$T.$L($L).$L()", unit, method, table, OrderedEmitter.SORT_FIELDS)
            : CodeBlock.of("$T.$L($L, $L).$L()", unit, method, table, dir, OrderedEmitter.SORT_FIELDS);
    }

    /**
     * A single child read inline as the readers read one: a multiset of the listed type's unit over
     * the table the steps land on, correlated to the unit's row and narrowed by its lookup keys, each
     * a column equal to the value its argument passes, at most one row of it. Its keys identify a
     * row, or its path reaches one row; a path that fans out reads its first row, as the walk's does.
     */
    private static CodeBlock singleRow(ProjectionQuery.Arm arm, ClassName occurrences, String outputPackage) {
        var steps = arm.steps();
        var keys = arm.single().keys();
        var body = CodeBlock.builder().add("{\n").indent();
        for (int i = 0; i < steps.size(); i++) {
            var step = steps.get(i);
            body.addStatement("var x$L = $T.$L.as($L)", i,
                ClassName.bestGuess(step.constantsClassName()), step.javaFieldName(),
                TableAliasFragments.nested(outputPackage, "table", step.javaFieldName(), String.valueOf(i)));
        }
        String listed = "x" + (steps.size() - 1);
        if (!keys.isEmpty()) {
            // The keys are read off the field's own arguments, so every occurrence under its result
            // key has to agree on them.
            body.addStatement("$T.requireConsistentArguments(entry.getKey(), entry.getValue())", occurrences);
        }
        var select = CodeBlock.builder().add("$T.select($L).from(x0)", DSL, callee(arm, occurrences, listed, outputPackage));
        for (int i = 1; i < steps.size(); i++) {
            select.add(".join(x$L).on($L)", i, pairs(steps.get(i).pairs(), "x" + (i - 1), "x" + i));
        }
        select.add(".where($L)$L", pairs(steps.get(0).pairs(), "table", "x0"), rowGate(arm));
        for (var key : keys) {
            // The key is a client's wire value, coerced at its column behind the size bound.
            select.add(".and($L.$L.eq($T.val($T.fromWire($L.$L.getDataType(), sf.getArguments().get($S)), $L.$L)))",
                listed, key.column().javaName(), DSL, no.sikt.graphitron.render.ColumnValuesRef.of(outputPackage),
                listed, key.column().javaName(), key.argument(), listed, key.column().javaName());
        }
        select.add(".limit(1)");
        body.addStatement("fields.add($T.multiset($L).as($S + rkPath + entry.getKey()))", DSL, select.build(),
            aliasPrefix(arm.aliasOwner()));
        return body.unindent().add("}\n").build();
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
    private static CodeBlock callee(ProjectionQuery.Arm arm, ClassName occurrences, String listed, String outputPackage) {
        return ProjectionCalls.fromGrouped(unitClass(outputPackage, arm.targetType()),
            CodeBlock.of("$T.mergeByResultKey(entry.getValue())", occurrences), CodeBlock.of("$L", listed),
            ProjectionCalls.NO_ROW_GATE);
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
