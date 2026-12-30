package no.sikt.graphitron.emit;

import com.palantir.javapoet.TypeSpec;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Which table-bound types' projection units the store emits in place of the walk's, and why each
 * nesting type the walk keeps is kept: the one verdict the plan, the generator and the census read.
 *
 * <p>A unit flips together with the nesting types it nests, and a nesting type's fetchers read the row
 * as every unit reaching it writes it, so a type flips where it nests a nesting type and
 * <ul>
 * <li>the store emits its unit ({@link ProjectionEmitter.Result.Emitted});
 * <li>every unit it reads a child inline through has flipped, since it calls that unit's
 * {@code $project};
 * <li>everything handing its rows to its {@code $project} is the store's: a root read the store
 * renders ({@link RootReadEmitter#renders}) or a child read inline by a unit that has flipped; and
 * <li>every unit reaching each nesting type it nests, at any depth, has flipped.
 * </ul>
 * The types meeting all of it are found by striking out, until none is left to strike.
 */
public final class ProjectionFlip {

    /** Why a nesting type's fetchers stay the walk's. */
    public enum Reason {
        /** A unit reaching it is not emitted from the store. */
        UNIT_NOT_EMITTED,
        /** Every unit reaching it is emitted, but one has not flipped: something reading its rows is still the walk's. */
        UNIT_NOT_FLIPPED
    }

    /** Why the store holds a unit back, so the walk renders it. */
    public sealed interface Hold permits NotEmitted, NestsNothing, InlineChildHeld,
            ReachedOutsideStore, NestingTypeHeld {}

    /** The emitter refuses the unit, for these of its occurrences. */
    public record NotEmitted(List<ProjectionEmitter.Refusal> refusals) implements Hold {
        public NotEmitted {
            refusals = List.copyOf(refusals);
        }
    }


    /** The unit nests nothing, so the walk's rendering of it is the same. */
    public record NestsNothing() implements Hold {}

    /** A child the unit reads inline is of a unit the store holds back. */
    public record InlineChildHeld() implements Hold {}

    /** Something hands the unit its rows other than a store root read or a flipped unit. */
    public record ReachedOutsideStore() implements Hold {}

    /** A nesting type the unit nests is reached by a unit the store holds back. */
    public record NestingTypeHeld() implements Hold {}

    /** {@code hold} as the author reads it, completing "the store does not emit the unit, since". */
    public static String describe(Hold hold) {
        return switch (hold) {
            case NotEmitted n -> "the emitter refuses " + String.join(", ", n.refusals().stream()
                .map(r -> r.coordinate() + " (" + r.reason() + ")").toList());
            case NestsNothing n -> "it nests nothing";
            case InlineChildHeld i -> "a child it reads inline is of a unit the store does not emit";
            case ReachedOutsideStore r -> "something other than a store root read or a unit the store emits hands it its rows";
            case NestingTypeHeld n -> "a nesting type it nests is reached by a unit the store does not emit";
        };
    }

    private static final ProjectionFlip NONE = new ProjectionFlip(Map.of(), Map.of(), Map.of(), List.of(),
        Map.of(), Map.of(), ConstructEmission.none());

    private final Map<String, TypeSpec> units;
    private final Map<String, List<String>> calls;
    private final Map<String, List<OrderDispatchQuery.Order>> orders;
    private final List<String> nestingTypes;
    private final Map<String, Reason> held;
    private final Map<String, Hold> heldUnits;
    private final ConstructEmission constructs;

    private ProjectionFlip(Map<String, TypeSpec> units, Map<String, List<String>> calls,
                           Map<String, List<OrderDispatchQuery.Order>> orders,
                           List<String> nestingTypes, Map<String, Reason> held, Map<String, Hold> heldUnits,
                           ConstructEmission constructs) {
        this.units = units;
        this.calls = calls;
        this.orders = orders;
        this.nestingTypes = nestingTypes;
        this.held = held;
        this.heldUnits = heldUnits;
        this.constructs = Objects.requireNonNull(constructs, "constructs");
    }

    /** Nothing flipped: the walk renders every unit, as for a run with no store. */
    public static ProjectionFlip none() {
        return NONE;
    }

    /**
     * The verdict over the graph's {@code units} as {@link ProjectionQuery#read} states them,
     * {@code results} what {@link ProjectionEmitter#emitAll} made of them, {@code roots} the store's
     * root reads, {@code reaches} what hands each type's rows to its
     * {@code $project} ({@link ProjectionQuery#reaches}) and {@code constructs} the graph's construct
     * fields and the types they build ({@link ConstructEmission#read}), and {@code childLoads} the child
     * reads the store loads ({@link ChildLoadQuery}): such a load hands its rows to a unit as a root read
     * does.
     */
    public static ProjectionFlip of(Map<String, ProjectionQuery.Unit> units, Map<String, ProjectionEmitter.Result> results,
                                    Map<String, RootQuery.Result> roots,
                                    Map<String, List<String>> reaches, ConstructEmission constructs,
                                    ChildLoadQuery.Loads childLoads) {
        var loadedBy = new java.util.HashMap<String, PageValues>();
        childLoads.byOccurrence().values().forEach(load -> loadedBy.put(load.coordinate(), load.page()));
        // The units reaching each nesting type, at any depth.
        var reachedBy = new TreeMap<String, Set<String>>();
        // Each child read inline, by its coordinate: the unit reading it.
        var inlineReader = new LinkedHashMap<String, String>();
        for (var unit : units.values()) {
            walk(unit.arms(), arm -> {
                if (arm.nesting()) reachedBy.computeIfAbsent(arm.targetType(), k -> new LinkedHashSet<>()).add(unit.type());
                if (inline(arm)) inlineReader.put(arm.coordinate(), unit.type());
            });
        }

        var flipped = new LinkedHashSet<String>();
        var heldUnits = new TreeMap<String, Hold>();
        for (var unit : units.values()) {
            if (results.get(unit.type()) instanceof ProjectionEmitter.Result.NotYet notYet) {
                heldUnits.put(unit.type(), new NotEmitted(notYet.refusals()));
            } else if (unit.arms().stream().noneMatch(ProjectionQuery.Arm::nesting)) {
                heldUnits.put(unit.type(), new NestsNothing());
            } else {
                flipped.add(unit.type());
            }
        }
        boolean struck = true;
        while (struck) {
            struck = flipped.removeIf(type -> {
                Hold hold = !callsFlipped(units.get(type), flipped) ? new InlineChildHeld()
                    : !reachedByStore(type, reaches.getOrDefault(type, List.of()), roots, loadedBy, inlineReader,
                        flipped)
                        ? new ReachedOutsideStore()
                    : !nestsFlipped(units.get(type), reachedBy, flipped) ? new NestingTypeHeld() : null;
                if (hold != null) heldUnits.put(type, hold);
                return hold != null;
            });
        }

        var emitted = new LinkedHashMap<String, TypeSpec>();
        var calls = new LinkedHashMap<String, List<String>>();
        var orders = new LinkedHashMap<String, List<OrderDispatchQuery.Order>>();
        // The coordinate of each nesting field a flipped unit holds at its top level.
        var nestings = new LinkedHashSet<String>();
        for (String type : flipped) {
            emitted.put(type, ((ProjectionEmitter.Result.Emitted) results.get(type)).unit());
            calls.put(type, callees(units.get(type)));
            orders.put(type, orderMethods(units.get(type)));
            for (var arm : units.get(type).arms()) {
                if (arm.nesting()) nestings.add(type + "." + String.join(".", arm.chain()));
            }
        }
        requireEveryConstructEmitted(units, heldUnits, nestings, constructs);
        var nestingTypes = new ArrayList<String>();
        var held = new TreeMap<String, Reason>();
        reachedBy.forEach((nestingType, reaching) -> {
            if (reaching.stream().anyMatch(t -> !(results.get(t) instanceof ProjectionEmitter.Result.Emitted))) {
                held.put(nestingType, Reason.UNIT_NOT_EMITTED);
            } else if (!flipped.containsAll(reaching)) {
                held.put(nestingType, Reason.UNIT_NOT_FLIPPED);
            } else {
                nestingTypes.add(nestingType);
            }
        });
        return new ProjectionFlip(java.util.Collections.unmodifiableMap(emitted),
            java.util.Collections.unmodifiableMap(calls), java.util.Collections.unmodifiableMap(orders),
            List.copyOf(nestingTypes),
            java.util.Collections.unmodifiableMap(held), java.util.Collections.unmodifiableMap(heldUnits), constructs);
    }

    /**
     * Throws where a nesting field reaching a type a construct builds sits in a unit the store holds back,
     * or a construct field under a table row has no unit for its declaring type where the construct is no
     * constant (a constant reads nothing of its parent, and a construct under a service's object reads its
     * parent's accessors, so neither needs a unit): the record is built from slot columns only a unit
     * the store emits selects, and the model admitting such a construct is a bug in the model, not a
     * refusal the generator owns. Which units the store emits is decided here until it is a stored verdict.
     */
    private static void requireEveryConstructEmitted(Map<String, ProjectionQuery.Unit> units, Map<String, Hold> heldUnits,
                                                     Set<String> nestings, ConstructEmission constructs) {
        var held = new ArrayList<String>();
        heldUnits.forEach((type, hold) -> walk(units.get(type).arms(), arm -> {
            if (arm.nesting() && constructs.types().containsKey(arm.targetType())) {
                held.add(arm.coordinate() + " reaches " + arm.targetType() + " in the unit of " + type + ", held since "
                    + describe(hold));
            }
        }));
        constructs.declaringTypes().forEach((coordinate, type) -> {
            // Only a construct reading its parent's row needs its parent's query to select for it: a
            // constant reads nothing of its parent, and an object construct reads its accessors.
            if (constructs.readsRow(coordinate)
                    && !nestings.contains(coordinate) && !units.containsKey(type)) {
                held.add(coordinate + " reaches " + constructs.constructs().get(coordinate) + " from " + type
                    + ", which has no projection unit");
            }
        });
        if (!held.isEmpty()) {
            throw new IllegalStateException("Graphitron model bug (construct): the store admits a @construct whose "
                + "parent's query it does not emit: " + String.join("; ", held));
        }
    }

    /** The graph's construct fields and the types they build. */
    public ConstructEmission constructs() {
        return constructs;
    }

    /** The record each type a construct builds is, by type, each as {@link ProjectionEmitter#constructRecord} renders it. */
    public Map<String, TypeSpec> constructRecords() {
        var records = new java.util.TreeMap<String, TypeSpec>();
        constructs.types().forEach((name, type) -> records.put(name, ProjectionEmitter.constructRecord(type)));
        return records;
    }

    /** Why the store holds {@code type}'s unit back, or empty where it flips or has no unit. */
    public Optional<Hold> hold(String type) {
        return Optional.ofNullable(heldUnits.get(type));
    }

    /** The flipped types' units, by type, each as {@link ProjectionEmitter} renders it. */
    public Map<String, TypeSpec> units() {
        return units;
    }

    /** The types whose units a flipped {@code type}'s unit calls, each a child it reads inline. */
    public List<String> calls(String type) {
        return calls.getOrDefault(type, List.of());
    }

    /** The orders whose methods a flipped {@code type}'s unit calls, each of a list it reads inline. */
    public List<OrderDispatchQuery.Order> orders(String type) {
        return orders.getOrDefault(type, List.of());
    }

    /** Whether the store emits {@code type}'s unit in place of the walk's. */
    public boolean flips(String type) {
        return units.containsKey(type);
    }

    /** The nesting types every unit reaching which has flipped, by name. */
    public List<String> nestingTypes() {
        return nestingTypes;
    }

    /** Each nesting type the walk keeps, with why, by name. */
    public Map<String, Reason> held() {
        return held;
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

    /** Every child {@code unit} reads inline is of a flipped type. */
    private static boolean callsFlipped(ProjectionQuery.Unit unit, Set<String> flipped) {
        return flipped.containsAll(callees(unit));
    }

    /** The types of the children {@code unit} reads inline, each once. */
    private static List<String> callees(ProjectionQuery.Unit unit) {
        var callees = new LinkedHashSet<String>();
        walk(unit.arms(), arm -> {
            if (inline(arm)) callees.add(arm.targetType());
        });
        return List.copyOf(callees);
    }

    /** The orders of the lists {@code unit} reads inline, each once. */
    private static List<OrderDispatchQuery.Order> orderMethods(ProjectionQuery.Unit unit) {
        var orders = new LinkedHashSet<OrderDispatchQuery.Order>();
        walk(unit.arms(), arm -> {
            if (inline(arm) && arm.listDepth() > 0 && arm.list() != null) {
                orders.addAll(ProjectionEmitter.orders(arm.list()));
            }
        });
        return List.copyOf(orders);
    }

    /**
     * Every occurrence handing {@code type}'s rows to its {@code $project} is the store's: a root read it
     * renders or a child connection it loads whose selection projects {@code type}
     * ({@link PageValues.Selection#projectedTypes}), or a child a flipped unit reads inline.
     */
    private static boolean reachedByStore(String type, List<String> reaching, Map<String, RootQuery.Result> roots,
                                          Map<String, PageValues> loadedBy, Map<String, String> inlineReader,
                                          Set<String> flipped) {
        for (String coordinate : reaching) {
            boolean storeLoad = loadedBy.get(coordinate) instanceof PageValues page
                && page.selection().projectedTypes().contains(type);
            boolean storeRoot = roots.get(coordinate) instanceof RootQuery.Emitted root
                && RootReadEmitter.renders(root) && root.selection().projectedTypes().contains(type);
            boolean flippedReader = inlineReader.containsKey(coordinate) && flipped.contains(inlineReader.get(coordinate));
            if (!storeRoot && !storeLoad && !flippedReader) return false;
        }
        return true;
    }

    /** Every unit reaching each nesting type {@code unit} nests, at any depth, has flipped. */
    private static boolean nestsFlipped(ProjectionQuery.Unit unit, Map<String, Set<String>> reachedBy,
                                        Set<String> flipped) {
        var nested = new LinkedHashSet<String>();
        walk(unit.arms(), arm -> {
            if (arm.nesting()) nested.add(arm.targetType());
        });
        return nested.stream().allMatch(nestingType -> flipped.containsAll(reachedBy.get(nestingType)));
    }
}
