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

    /**
     * A nesting field of a flipped unit, whose fetcher the store emits: its coordinate, the type whose
     * unit projects it and the field names down to it, whether the unit projects its absence, and the
     * selection paths beneath it that keep the object where it is absent ({@link #keepsOf}).
     */
    public record Nesting(String coordinate, String unitType, List<String> chain, boolean absent, List<String> keeps) {
        public Nesting {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(unitType, "unitType");
            chain = List.copyOf(chain);
            keeps = List.copyOf(keeps);
        }

        /** The nesting field {@code arm} of {@code unitType}'s unit, as the store states it. */
        public static Nesting of(String unitType, ProjectionQuery.Arm arm) {
            return new Nesting(arm.coordinate(), unitType, arm.chain(), arm.absence() != null, keepsOf(arm));
        }

        /** The field's name, the last of its chain. */
        public String field() {
            return chain.get(chain.size() - 1);
        }

        /** Whether its fetcher reads the selection: it can be absent and a field asked for can keep it. */
        public boolean readsSelection() {
            return absent && !keeps.isEmpty();
        }
    }

    /**
     * The selection paths beneath the nesting field {@code nesting}, each a field name or names apart
     * by {@code /} as graphql-java's selection set spells them, that keep the object where the store
     * states it absent: each field taking no part in its absence, one with no absence columns that is
     * no nesting field stated absent of its own, an {@code @externalField} or a {@code @service}
     * among them. Beneath an inner nesting field that takes part, its own such fields, since asking
     * for one keeps the inner object and so the object holding it. Empty where the nesting field is
     * never absent.
     */
    public static List<String> keepsOf(ProjectionQuery.Arm nesting) {
        if (nesting.absence() == null) return List.of();
        var keeps = new ArrayList<String>();
        keepsOf(nesting, "", keeps);
        return List.copyOf(keeps);
    }

    private static void keepsOf(ProjectionQuery.Arm nesting, String prefix, List<String> keeps) {
        for (var field : nesting.nested()) {
            if (nesting.absence().columns().containsKey(field.coordinate())) continue;
            if (field.nesting() && field.absence() != null) {
                keepsOf(field, prefix + field.field() + "/", keeps);
            } else {
                keeps.add(prefix + field.field());
            }
        }
    }

    private static final ProjectionFlip NONE = new ProjectionFlip(Map.of(), Map.of(), Map.of(), Map.of(), List.of(),
        Map.of());

    private final Map<String, TypeSpec> units;
    private final Map<String, List<String>> calls;
    private final Map<String, List<ProjectionQuery.Order>> orders;
    private final Map<String, Nesting> nestings;
    private final List<String> nestingTypes;
    private final Map<String, Reason> held;

    private ProjectionFlip(Map<String, TypeSpec> units, Map<String, List<String>> calls,
                           Map<String, List<ProjectionQuery.Order>> orders, Map<String, Nesting> nestings,
                           List<String> nestingTypes, Map<String, Reason> held) {
        this.units = units;
        this.calls = calls;
        this.orders = orders;
        this.nestings = nestings;
        this.nestingTypes = nestingTypes;
        this.held = held;
    }

    /** Nothing flipped: the walk renders every unit, as for a run with no store. */
    public static ProjectionFlip none() {
        return NONE;
    }

    /**
     * The verdict over the graph's {@code units} as {@link ProjectionQuery#read} states them,
     * {@code results} what {@link ProjectionEmitter#emitAll} made of them, {@code roots} the store's
     * root reads, {@code sessionTypes} the types whose projection reads the session
     * ({@link ProjectionSessionQuery}) and {@code reaches} what hands each type's rows to its
     * {@code $project} ({@link ProjectionQuery#reaches}).
     */
    public static ProjectionFlip of(Map<String, ProjectionQuery.Unit> units, Map<String, ProjectionEmitter.Result> results,
                                    Map<String, RootQuery.Result> roots, Set<String> sessionTypes,
                                    Map<String, List<String>> reaches) {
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
        for (var unit : units.values()) {
            if (results.get(unit.type()) instanceof ProjectionEmitter.Result.Emitted
                    && !sessionTypes.contains(unit.type())
                    && unit.arms().stream().anyMatch(ProjectionQuery.Arm::nesting)
                    && !nestsInner(unit.arms())) {
                flipped.add(unit.type());
            }
        }
        boolean struck = true;
        while (struck) {
            struck = flipped.removeIf(type -> !callsFlipped(units.get(type), flipped)
                || !reachedByStore(type, reaches.getOrDefault(type, List.of()), roots, inlineReader, flipped)
                || !nestsFlipped(units.get(type), reachedBy, inner, flipped));
        }

        var emitted = new LinkedHashMap<String, TypeSpec>();
        var calls = new LinkedHashMap<String, List<String>>();
        var orders = new LinkedHashMap<String, List<ProjectionQuery.Order>>();
        var nestings = new LinkedHashMap<String, Nesting>();
        for (String type : flipped) {
            emitted.put(type, ((ProjectionEmitter.Result.Emitted) results.get(type)).unit());
            calls.put(type, callees(units.get(type)));
            orders.put(type, orderMethods(units.get(type)));
            for (var arm : units.get(type).arms()) {
                if (arm.nesting()) {
                    nestings.put(arm.coordinate(), Nesting.of(type, arm));
                }
            }
        }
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
            java.util.Collections.unmodifiableMap(held));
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
    public List<ProjectionQuery.Order> orders(String type) {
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
    private static List<ProjectionQuery.Order> orderMethods(ProjectionQuery.Unit unit) {
        var orders = new LinkedHashSet<ProjectionQuery.Order>();
        walk(unit.arms(), arm -> {
            if (inline(arm) && arm.listDepth() > 0 && arm.list() != null) {
                orders.addAll(ProjectionEmitter.orders(arm.list()));
            }
        });
        return List.copyOf(orders);
    }

    /**
     * Every occurrence handing {@code type}'s rows to its {@code $project} is the store's: a root read it
     * renders whole on the request's connection for this type, or a child a flipped unit reads inline.
     */
    private static boolean reachedByStore(String type, List<String> reaching, Map<String, RootQuery.Result> roots,
                                          Map<String, String> inlineReader, Set<String> flipped) {
        for (String coordinate : reaching) {
            boolean storeRoot = roots.get(coordinate) instanceof RootQuery.Emitted root
                && RootReadEmitter.renders(root) && root.returnType().equals(type) && !root.projectionTakesSession();
            boolean flippedReader = inlineReader.containsKey(coordinate) && flipped.contains(inlineReader.get(coordinate));
            if (!storeRoot && !flippedReader) return false;
        }
        return true;
    }

    /** Every unit reaching each nesting type {@code unit} nests has flipped, and none reaches it nested. */
    private static boolean nestsFlipped(ProjectionQuery.Unit unit, Map<String, Set<String>> reachedBy,
                                        Set<String> inner, Set<String> flipped) {
        return unit.arms().stream().filter(ProjectionQuery.Arm::nesting).map(ProjectionQuery.Arm::targetType)
            .allMatch(nestingType -> !inner.contains(nestingType) && flipped.containsAll(reachedBy.get(nestingType)));
    }
}
