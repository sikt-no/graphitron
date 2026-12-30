package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import no.sikt.graphitron.render.CatalogRefs;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * The fetchers of the nesting fields of the units the store emits, one per field. A nesting field's
 * fetcher hands its children the row its unit projected, or null where the unit projects the field
 * absent on that row. The absence is projected per occurrence, under a name its unit's class declares
 * as a constant, while graphql-java wires one fetcher per field: a
 * nesting type reached from two units, twice within one unit, or nested inside another nesting type
 * that is, has one fetcher per field of it serving every occurrence.
 *
 * <p>A field read at one occurrence has that occurrence's read as its fetcher, {@code public static
 * Object <field>(Object source)}. A field read at several has a method per occurrence, each reading its
 * own unit's flag or none, and the fetcher graphql-java calls picks one by the execution path
 * ({@link OccurrenceDispatch}), so it takes the environment.
 *
 * <p>A field reaching a type a {@code @construct} builds hands its children the record of that type
 * instead of the row, built from the slot columns its unit selects, null where the field is absent.
 */
public final class NestingFetchers {

    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");

    /**
     * One occurrence of a nesting field: its coordinate, read from the type whose unit projects it,
     * that type and the field names down to it, whether the unit projects its absence, the type a
     * construct builds that it reaches, empty for any other, and the slots its unit selects for that
     * record.
     */
    public record Occurrence(String coordinate, String unitType, List<String> chain, boolean absent,
                             Optional<ConstructEmission.Type> builds, List<ProjectionQuery.Slot> slots) {
        public Occurrence {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(unitType, "unitType");
            chain = List.copyOf(chain);
            Objects.requireNonNull(builds, "builds");
            slots = List.copyOf(slots);
        }
    }

    /** A nesting field, {@code typeName.fieldName}, and every occurrence of it a unit the store emits projects. */
    public record Field(String typeName, String fieldName, List<Occurrence> occurrences) {
        public Field {
            Objects.requireNonNull(typeName, "typeName");
            Objects.requireNonNull(fieldName, "fieldName");
            occurrences = List.copyOf(occurrences);
        }

        /** Whether it is read at several occurrences, so its fetcher picks one by the execution path. */
        public boolean dispatches() {
            return occurrences.size() > 1;
        }
    }

    private static final NestingFetchers NONE = new NestingFetchers(Map.of());

    private final Map<String, Field> fields;

    private NestingFetchers(Map<String, Field> fields) {
        this.fields = fields;
    }

    /** No unit the store emits: no nesting field's fetcher is the store's. */
    public static NestingFetchers none() {
        return NONE;
    }

    /**
     * The nesting fields of {@code units}, as {@link ProjectionQuery#read} states them, whose unit
     * {@code emitted} says the store emits, at every depth, each by its own coordinate, the type
     * declaring it and its name, with its occurrences; {@code constructs} names the types a construct
     * builds, and every construct field reading its parent's row is reached by one of {@code units}
     * ({@link ConstructEmission#requireEveryRowConstructReached}).
     */
    public static NestingFetchers of(Map<String, ProjectionQuery.Unit> units, Predicate<String> emitted,
                                     ConstructEmission constructs) {
        constructs.requireEveryRowConstructReached(units);
        var occurrences = new TreeMap<String, List<Occurrence>>();
        for (var unit : units.values()) {
            if (emitted.test(unit.type())) {
                collect(unit.type(), unit.type(), unit.arms(), constructs, occurrences);
            }
        }
        var fields = new LinkedHashMap<String, Field>();
        occurrences.forEach((coordinate, found) -> {
            int dot = coordinate.indexOf('.');
            fields.put(coordinate, new Field(coordinate.substring(0, dot), coordinate.substring(dot + 1), found));
        });
        return new NestingFetchers(java.util.Collections.unmodifiableMap(fields));
    }

    /**
     * Each nesting arm among {@code arms} of {@code unitType}'s unit, declared by {@code declaringType},
     * and those it nests, added under its field's coordinate: the type declaring it, the unit's for a
     * field of the unit's own, else the nesting type the arm above it returns.
     */
    private static void collect(String unitType, String declaringType, List<ProjectionQuery.Arm> arms,
                                ConstructEmission constructs, Map<String, List<Occurrence>> occurrences) {
        for (var arm : arms) {
            if (!arm.nesting()) continue;
            String field = arm.chain().getLast();
            occurrences.computeIfAbsent(declaringType + "." + field, k -> new ArrayList<>())
                .add(new Occurrence(unitType + "." + String.join(".", arm.chain()), unitType, arm.chain(),
                    arm.absence() != null, Optional.ofNullable(constructs.types().get(arm.targetType())),
                    arm.slots()));
            collect(unitType, arm.targetType(), arm.nested(), constructs, occurrences);
        }
    }

    /** The nesting field at {@code coordinate}, the type declaring it and its name, where the store emits its fetcher. */
    public Optional<Field> field(String coordinate) {
        return Optional.ofNullable(fields.get(coordinate));
    }

    /** Every nesting field whose fetcher the store emits, by coordinate. */
    public Collection<Field> fields() {
        return fields.values();
    }

    /**
     * {@code field}'s methods: its fetcher, named after it, and where it dispatches each occurrence's,
     * which the fetcher calls through {@link OccurrenceDispatch#helper}, which the class carries once.
     */
    public static List<MethodSpec> render(String outputPackage, Field field) {
        if (!field.dispatches()) {
            return List.of(read(outputPackage, field.fieldName(), field.occurrences().getFirst(), false));
        }
        var methods = new ArrayList<MethodSpec>();
        var arms = new ArrayList<OccurrenceDispatch.Arm>();
        for (var occurrence : field.occurrences()) {
            String name = OccurrenceDispatch.methodName(field.fieldName(), occurrence.coordinate());
            methods.add(read(outputPackage, name, occurrence, true));
            arms.add(new OccurrenceDispatch.Arm(occurrence.coordinate(), name));
        }
        methods.addFirst(OccurrenceDispatch.dispatch(field.typeName(), field.fieldName(), arms));
        return methods;
    }

    /**
     * The read of {@code occurrence}, named {@code name}, taking the environment where {@code env} and
     * else the source: the row it is projected on, or the record of the type a construct builds of the
     * slots its unit selects, or null where its unit projects its absence and the row does not state it
     * present. One the store states no absence for is never absent. A row the unit read states its
     * absence true or false, so one with none stated is a row the unit read nothing for, such as a
     * joined-table participant's where the page row has none.
     */
    static MethodSpec read(String outputPackage, String name, Occurrence occurrence, boolean env) {
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class);
        if (env) {
            method.addParameter(ENV, "env").addStatement("$T source = env.getSource()", Object.class);
        } else {
            method.addParameter(Object.class, "source");
        }
        var unit = ProjectionEmitter.unitClass(outputPackage, occurrence.unitType());
        if (occurrence.builds().isEmpty()) {
            if (!occurrence.absent()) {
                return method.addStatement("return source").build();
            }
            return method.addStatement("return $T.FALSE.equals((($T) source).get($T.$L, $T.class)) ? source : null",
                Boolean.class, RECORD, unit, ProjectionEmitter.absenceConstant(occurrence.chain()),
                Boolean.class).build();
        }
        var type = occurrence.builds().get();
        method.addStatement("$T row = ($T) source", RECORD, RECORD);
        if (occurrence.absent()) {
            method.beginControlFlow("if (!$T.FALSE.equals(row.get($T.$L, $T.class)))", Boolean.class, unit,
                    ProjectionEmitter.absenceConstant(occurrence.chain()), Boolean.class)
                .addStatement("return null")
                .endControlFlow();
        }
        var values = new ArrayList<CodeBlock>();
        for (var component : type.components()) {
            var slot = occurrence.slots().stream().filter(sl -> sl.slot().equals(component.slot())).findFirst()
                .orElseThrow(() -> new IllegalStateException("The store states no column filling the slot "
                    + component.slot() + " of " + type.name() + " under " + occurrence.coordinate()));
            values.add(CodeBlock.of("row.get($T.$L, $T.class)", unit,
                ProjectionEmitter.slotConstant(occurrence.chain(), slot.slot()),
                CatalogRefs.decodeBindingType(component.javaType())));
        }
        return method.addStatement("return new $T($L)",
            ProjectionEmitter.constructRecordClass(outputPackage, type.name()), CodeBlock.join(values, ", ")).build();
    }
}
