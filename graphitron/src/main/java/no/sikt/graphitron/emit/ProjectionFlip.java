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
 * <li>the store emits its unit ({@link ProjectionEmitter.Result.Emitted}) and its projection reads no
 * session, so its {@code $project} takes no {@code dsl};
 * <li>no nesting field in it nests another, which the walk reads off a shared nesting type's
 * fetchers;
 * <li>every unit it reads a child inline through has flipped, since it calls that unit's
 * {@code $project};
 * <li>everything handing its rows to its {@code $project} is the store's: a root read the store
 * renders ({@link RootReadEmitter#renders}) or a child read inline by a unit that has flipped; and
 * <li>every unit reaching each nesting type it nests has flipped.
 * </ul>
 * The types meeting all of it are found by striking out, until none is left to strike.
 */
public final class ProjectionFlip {

    /** Why a nesting type's fetchers stay the walk's. */
    public enum Reason {
        /** A unit reaching it is not emitted from the store. */
        UNIT_NOT_EMITTED,
        /** Every unit reaching it is emitted, but one has not flipped: something reading its rows is still the walk's. */
        UNIT_NOT_FLIPPED,
        /** It is reached by a nesting field nested in another. */
        INNER_NESTING
    }

    /** Why the store holds a unit back, so the walk renders it. */
    public sealed interface Hold permits NotEmitted, ReadsSession, NestsNothing, NestsInner, InlineChildHeld,
            ReachedOutsideStore, NestingTypeHeld {}

    /** The emitter refuses the unit, for these of its occurrences. */
    public record NotEmitted(List<ProjectionEmitter.Refusal> refusals) implements Hold {
        public NotEmitted {
            refusals = List.copyOf(refusals);
        }
    }

    /** The unit's projection reads the session. */
    public record ReadsSession() implements Hold {}

    /** The unit nests nothing, so the walk's rendering of it is the same. */
    public record NestsNothing() implements Hold {}

    /** A nesting field of the unit nests another. */
    public record NestsInner() implements Hold {}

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
            case ReadsSession r -> "its projection reads the session";
            case NestsNothing n -> "it nests nothing";
            case NestsInner n -> "a nesting field of it nests another";
            case InlineChildHeld i -> "a child it reads inline is of a unit the store does not emit";
            case ReachedOutsideStore r -> "something other than a store root read or a unit the store emits hands it its rows";
            case NestingTypeHeld n -> "a nesting type it nests is reached by a unit the store does not emit";
        };
    }

    /**
     * A nesting field of a flipped unit, whose fetcher the store emits: its coordinate, the type whose
     * unit projects it and the field names down to it, whether the unit projects its absence, and for a
     * {@code @construct} the slots the unit selects for its record, empty for every other.
     */
    public record Nesting(String coordinate, String unitType, List<String> chain, boolean absent,
                          List<ProjectionQuery.Slot> slots) {
        public Nesting {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(unitType, "unitType");
            chain = List.copyOf(chain);
            slots = List.copyOf(slots);
        }

        /** A nesting field that is no construct. */
        public Nesting(String coordinate, String unitType, List<String> chain, boolean absent) {
            this(coordinate, unitType, chain, absent, List.of());
        }

        /** The field's name, the last of its chain. */
        public String field() {
            return chain.get(chain.size() - 1);
        }
    }

    private static final ProjectionFlip NONE = new ProjectionFlip(Map.of(), Map.of(), Map.of(), Map.of(), List.of(),
        Map.of(), Map.of(), ConstructEmission.none(), Map.of());

    private final Map<String, TypeSpec> units;
    private final Map<String, List<String>> calls;
    private final Map<String, List<OrderDispatchQuery.Order>> orders;
    private final Map<String, Nesting> nestings;
    private final List<String> nestingTypes;
    private final Map<String, Reason> held;
    private final Map<String, Hold> heldUnits;
    private final ConstructEmission constructs;
    private final Map<String, String> built;

    private ProjectionFlip(Map<String, TypeSpec> units, Map<String, List<String>> calls,
                           Map<String, List<OrderDispatchQuery.Order>> orders, Map<String, Nesting> nestings,
                           List<String> nestingTypes, Map<String, Reason> held, Map<String, Hold> heldUnits,
                           ConstructEmission constructs, Map<String, String> built) {
        this.units = units;
        this.calls = calls;
        this.orders = orders;
        this.nestings = nestings;
        this.nestingTypes = nestingTypes;
        this.held = held;
        this.heldUnits = heldUnits;
        this.constructs = Objects.requireNonNull(constructs, "constructs");
        this.built = built;
    }

    /** Nothing flipped: the walk renders every unit, as for a run with no store. */
    public static ProjectionFlip none() {
        return NONE;
    }

    /**
     * The verdict over the graph's {@code units} as {@link ProjectionQuery#read} states them,
     * {@code results} what {@link ProjectionEmitter#emitAll} made of them, {@code roots} the store's
     * root reads, {@code sessionTypes} the types whose projection reads the session
     * ({@link ProjectionSessionQuery}), {@code reaches} what hands each type's rows to its
     * {@code $project} ({@link ProjectionQuery#reaches}) and {@code constructs} the graph's construct
     * fields and the types they build ({@link ConstructEmission#read}).
     */
    public static ProjectionFlip of(Map<String, ProjectionQuery.Unit> units, Map<String, ProjectionEmitter.Result> results,
                                    Map<String, RootQuery.Result> roots, Set<String> sessionTypes,
                                    Map<String, List<String>> reaches, ConstructEmission constructs) {
        return of(units, results, roots, sessionTypes, reaches, constructs, ChildLoadQuery.Loads.none());
    }

    /**
     * {@link #of(Map, Map, Map, Set, Map, ConstructEmission)}, where {@code childLoads} are the child
     * connections the store loads ({@link ChildLoadQuery}): such a connection's keyed page reads its
     * participants' rows as a discriminated root's page does.
     */
    public static ProjectionFlip of(Map<String, ProjectionQuery.Unit> units, Map<String, ProjectionEmitter.Result> results,
                                    Map<String, RootQuery.Result> roots, Set<String> sessionTypes,
                                    Map<String, List<String>> reaches, ConstructEmission constructs,
                                    ChildLoadQuery.Loads childLoads) {
        var loadedBy = new java.util.HashMap<String, PageValues>();
        childLoads.byOccurrence().values().forEach(load -> loadedBy.put(load.coordinate(), load.page()));
        // The units reaching each nesting type, and whether any reaches it nested in another.
        var reachedBy = new TreeMap<String, Set<String>>();
        var inner = new LinkedHashSet<String>();
        // Each child read inline, by its coordinate: the unit reading it.
        var inlineReader = new LinkedHashMap<String, String>();
        for (var unit : units.values()) {
            for (var arm : unit.arms()) {
                if (arm.nesting()) reachedBy.computeIfAbsent(arm.targetType(), k -> new LinkedHashSet<>()).add(unit.type());
            }
            walk(unit.arms(), arm -> {
                if (arm.nesting() && arm.chain().size() > 1) {
                    inner.add(arm.targetType());
                    reachedBy.computeIfAbsent(arm.targetType(), k -> new LinkedHashSet<>()).add(unit.type());
                }
                if (inline(arm)) inlineReader.put(arm.coordinate(), unit.type());
            });
        }

        var flipped = new LinkedHashSet<String>();
        var heldUnits = new TreeMap<String, Hold>();
        for (var unit : units.values()) {
            if (results.get(unit.type()) instanceof ProjectionEmitter.Result.NotYet notYet) {
                heldUnits.put(unit.type(), new NotEmitted(notYet.refusals()));
            } else if (sessionTypes.contains(unit.type())) {
                heldUnits.put(unit.type(), new ReadsSession());
            } else if (unit.arms().stream().noneMatch(ProjectionQuery.Arm::nesting)) {
                heldUnits.put(unit.type(), new NestsNothing());
            } else if (nestsInner(unit.arms())) {
                heldUnits.put(unit.type(), new NestsInner());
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
                    : !nestsFlipped(units.get(type), reachedBy, inner, flipped) ? new NestingTypeHeld() : null;
                if (hold != null) heldUnits.put(type, hold);
                return hold != null;
            });
        }

        var emitted = new LinkedHashMap<String, TypeSpec>();
        var calls = new LinkedHashMap<String, List<String>>();
        var orders = new LinkedHashMap<String, List<OrderDispatchQuery.Order>>();
        var nestings = new LinkedHashMap<String, Nesting>();
        var built = new LinkedHashMap<String, String>();
        for (String type : flipped) {
            emitted.put(type, ((ProjectionEmitter.Result.Emitted) results.get(type)).unit());
            calls.put(type, callees(units.get(type)));
            orders.put(type, orderMethods(units.get(type)));
            for (var arm : units.get(type).arms()) {
                if (arm.nesting()) {
                    nestings.put(arm.coordinate(), new Nesting(arm.coordinate(), type, arm.chain(), arm.absence() != null,
                        arm.slots()));
                    if (constructs.types().containsKey(arm.targetType())) {
                        built.put(arm.coordinate(), arm.targetType());
                    }
                }
            }
        }
        requireEveryConstructEmitted(units, heldUnits, nestings, constructs);
        var nestingTypes = new ArrayList<String>();
        var held = new TreeMap<String, Reason>();
        reachedBy.forEach((nestingType, reaching) -> {
            // An inner nesting field holds its type back whatever the units reaching it, so it is named first.
            if (inner.contains(nestingType)) {
                held.put(nestingType, Reason.INNER_NESTING);
            } else if (reaching.stream().anyMatch(t -> !(results.get(t) instanceof ProjectionEmitter.Result.Emitted))) {
                held.put(nestingType, Reason.UNIT_NOT_EMITTED);
            } else if (!flipped.containsAll(reaching)) {
                held.put(nestingType, Reason.UNIT_NOT_FLIPPED);
            } else {
                nestingTypes.add(nestingType);
            }
        });
        return new ProjectionFlip(java.util.Collections.unmodifiableMap(emitted),
            java.util.Collections.unmodifiableMap(calls), java.util.Collections.unmodifiableMap(orders),
            java.util.Collections.unmodifiableMap(nestings), List.copyOf(nestingTypes),
            java.util.Collections.unmodifiableMap(held), java.util.Collections.unmodifiableMap(heldUnits), constructs,
            java.util.Collections.unmodifiableMap(built));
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
                                                     Map<String, Nesting> nestings, ConstructEmission constructs) {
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
                    && !nestings.containsKey(coordinate) && !units.containsKey(type)) {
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

    /**
     * The type a construct builds that the nesting field at {@code coordinate} of a flipped unit reaches,
     * a construct's own or a plain nesting field's, so its fetcher builds the type's record; empty for
     * any other field.
     */
    public Optional<ConstructEmission.Type> builds(String coordinate) {
        return Optional.ofNullable(built.get(coordinate)).map(constructs.types()::get);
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

    /** The nesting field at {@code coordinate} where its unit has flipped, so the store emits its fetcher. */
    public Optional<Nesting> nesting(String coordinate) {
        return Optional.ofNullable(nestings.get(coordinate));
    }

    /** Every nesting field of a flipped unit, whose fetcher the store emits. */
    public java.util.Collection<Nesting> nestings() {
        return nestings.values();
    }

    /** The nesting types every unit reaching which has flipped, by name. */
    public List<String> nestingTypes() {
        return nestingTypes;
    }

    /** Each nesting type the walk keeps, with why, by name. */
    public Map<String, Reason> held() {
        return held;
    }

    /** A child read inline down a path, through its type's own unit. */
    private static boolean inline(ProjectionQuery.Arm arm) {
        return "NESTED".equals(arm.reads()) && !arm.nesting();
    }

    /** Each arm among {@code arms} and, beneath a nesting field, its nested arms, each before those it nests. */
    private static void walk(List<ProjectionQuery.Arm> arms, java.util.function.Consumer<ProjectionQuery.Arm> visit) {
        for (var arm : arms) {
            visit.accept(arm);
            if (arm.nesting()) walk(arm.nested(), visit);
        }
    }

    /** A nesting field among {@code arms} nests another. */
    private static boolean nestsInner(List<ProjectionQuery.Arm> arms) {
        return arms.stream().filter(ProjectionQuery.Arm::nesting)
            .anyMatch(arm -> arm.nested().stream().anyMatch(ProjectionQuery.Arm::nesting));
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
     * ({@link PageValues.Selection#projectedTypes}), or a child a flipped unit reads inline. A
     * connection's node level ({@code edges.node}, {@code nodes}) is handed its rows by the read of the
     * connection itself, so it is the store's where that read is.
     */
    private static boolean reachedByStore(String type, List<String> reaching, Map<String, RootQuery.Result> roots,
                                          Map<String, PageValues> loadedBy, Map<String, String> inlineReader,
                                          Set<String> flipped) {
        for (String reached : reaching) {
            String coordinate = connectionOf(reached);
            boolean storeLoad = loadedBy.get(coordinate) instanceof PageValues page
                && page.selection().projectedTypes().contains(type);
            boolean storeRoot = roots.get(coordinate) instanceof RootQuery.Emitted root
                && RootReadEmitter.renders(root) && root.selection().projectedTypes().contains(type);
            boolean flippedReader = inlineReader.containsKey(coordinate) && flipped.contains(inlineReader.get(coordinate));
            if (!storeRoot && !storeLoad && !flippedReader) return false;
        }
        return true;
    }

    /** The connection {@code coordinate} is a node level of, or {@code coordinate} where it is none. */
    private static String connectionOf(String coordinate) {
        for (String level : List.of(".edges.node", ".nodes")) {
            if (coordinate.endsWith(level)) return coordinate.substring(0, coordinate.length() - level.length());
        }
        return coordinate;
    }

    /** Every unit reaching each nesting type {@code unit} nests has flipped, and none reaches it nested. */
    private static boolean nestsFlipped(ProjectionQuery.Unit unit, Map<String, Set<String>> reachedBy,
                                        Set<String> inner, Set<String> flipped) {
        return unit.arms().stream().filter(ProjectionQuery.Arm::nesting).map(ProjectionQuery.Arm::targetType)
            .allMatch(nestingType -> !inner.contains(nestingType) && flipped.containsAll(reachedBy.get(nestingType)));
    }
}
