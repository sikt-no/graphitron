package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.AccessorProbe;

import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Resolves an SDL field's accessor against its parent's backing Java class. The single home for the
 * SDL-field-to-Java-accessor name rules, the {@code is}-prefix gate, the member filter, and the
 * parameter-shape rule: every consumer shares the {@link #enumerate} candidate model, so
 * a fix to a rule lands once.
 *
 * <p>The rule is the class's form, as the fact store's read slots state it ({@code CodeCapture}'s
 * slot reading): a Java record is read through its components, {@code <camel>()}, and any other
 * class through its getters, {@code get<Camel>} and then {@code is<Camel>} (only when the candidate
 * member's own return type is {@code boolean} / {@code Boolean}). A bare {@code <camel>()} on a class
 * that is no record, a public field, and a method on a record that is no component are not read;
 * each is reported as a near miss naming what would be (Alf, 2026-11-17). On a record the
 * components are what is read in this version; a getter on a record may be admitted later.
 *
 * <p>{@link #probe}, the discovery-direction reduction the binding walk uses, takes the first
 * name+shape match to ground a backing class. The record-source reduction
 * ({@code FieldBuilder.collectAccessorMatches}) consumes {@link #enumerate} directly, asking for
 * zero-argument methods only.
 *
 * <p>Part of the rewrite's reflection roster ({@code ServiceCatalog}, {@code FieldBuilder}'s
 * payload-errors path); see
 * {@code docs/architecture/principles/development-principles.adoc} ("The parse boundary is a
 * containment invariant") for the boundary rule.
 */
public final class ClassAccessorResolver {

    private ClassAccessorResolver() {}

    /**
     * The accessor takes one parameter per SDL argument, in declared order. {@code List.of()}
     * for SDL fields with no arguments — a zero-param method is the per-arg form's empty case.
     */
    public record PerArgument(List<ArgShape> args) {
        public PerArgument { args = List.copyOf(args); }
    }

    /**
     * One SDL argument's projection onto the resolver's parameter-assignability check:
     * {@code name} is the SDL argument name; {@code javaType} is the
     * argument's resolved Java type (used here to check the candidate method's declared parameter
     * is type-compatible). An {@link Object} {@code javaType} marks the argument as unresolvable at
     * the calling phase and degrades that position to an arity-only check (see {@link #paramsMatch}).
     */
    public record ArgShape(String name, Type javaType) {}

    /**
     * One entry in the ordered candidate stream {@link #enumerate} produces. {@link Accepted} is a
     * member that passed the name rule, the {@code is}-gate, the member filter, and the parameter-shape
     * rule. {@link NearMiss} is a member that name-matched (and passed the member filter) but failed
     * a gate; the reason feeds {@link #probe}'s no-match reason ledger. {@link Absent} is a
     * bare/getter name with no member at all.
     */
    public sealed interface Candidate permits Candidate.Accepted, Candidate.NearMiss, Candidate.Absent {
        /**
         * {@code member} is the resolved {@link Method}; {@code memberName} its name;
         * {@code genericReturnType} is the member's generic return type.
         */
        record Accepted(Member member, String memberName, Type genericReturnType) implements Candidate {}
        record NearMiss(String reason) implements Candidate {}
        record Absent(String reason) implements Candidate {}
    }

    /**
     * The shared candidate enumeration: given a backing class, an accessor base name, and the expected argument shape, produces the ordered stream of candidates under the
     * class's rule: a record's component, or another class's {@code get} and {@code is} getters. The
     * name rules, the {@code is}-gate (an {@code is<Name>}
     * member is a candidate only when its own return type is {@code boolean}/{@code Boolean}), the
     * member filter (public, non-static, non-bridge, non-synthetic, not declared by {@code Object}),
     * and the parameter-shape rule are single-sourced here. Return-type assignability is
     * <em>not</em> applied here: the store judges what a member returns.
     *
     * <p>A name has at most one zero-argument candidate accepted returning anything but a boolean: a
     * record has one component of a name, and on any other class {@code is<Name>} is accepted only
     * where it returns a boolean, leaving {@code get<Name>} alone. A reduction collecting every
     * zero-argument match of a non-boolean type, as the record-source reduction does for a table's
     * records, finds one or none.
     */
    public static List<Candidate> enumerate(
            Class<?> backingClass,
            String accessorBaseName,
            PerArgument expectedArgs) {

        // An empty base name (e.g. an empty @field(name:) override) can name no member; there are no
        // candidates and no gated near-miss.
        if (accessorBaseName.isEmpty()) return List.of();

        String camel = accessorBaseName;
        String capitalised = Character.toUpperCase(camel.charAt(0)) + camel.substring(1);
        String getterName = "get" + capitalised;
        String isName = "is" + capitalised;

        // One name slot: the candidate name, and whether it is the is<Name> slot (which the is-gate
        // applies to).
        record Slot(String name, boolean isSlot) {}
        boolean record = backingClass.isRecord();
        List<Slot> slots = record
            ? List.of(new Slot(camel, false))
            : List.of(new Slot(getterName, false), new Slot(isName, true));
        var components = record
            ? java.util.Arrays.stream(backingClass.getRecordComponents()).map(RecordComponent::getName)
                .collect(java.util.stream.Collectors.toSet())
            : Set.<String>of();

        var out = new ArrayList<Candidate>();
        for (Slot slot : slots) {
            boolean anyNameMatch = false;
            for (Method m : backingClass.getMethods()) {
                if (!passesMemberFilter(m)) continue;
                if (!m.getName().equals(slot.name())) continue;
                if (record && !components.contains(m.getName())) {
                    out.add(new Candidate.NearMiss("found `" + describeMethod(m)
                        + "`, but a record is read through its components only"));
                    continue;
                }
                if (slot.isSlot() && !isBooleanType(m.getGenericReturnType())) {
                    // is-gate: a non-boolean is<Name> is a gated near-miss, recorded so a walk
                    // tightening that drops such a grounding surfaces the boolean gate as the reason.
                    out.add(new Candidate.NearMiss("found `" + describeMethod(m)
                        + "`, but an is<Name> accessor must return boolean/Boolean"));
                    continue;
                }
                anyNameMatch = true;
                if (paramsMatch(m, expectedArgs)) {
                    out.add(new Candidate.Accepted(m, m.getName(), m.getGenericReturnType()));
                    continue;
                }
                out.add(new Candidate.NearMiss("found `" + describeMethod(m)
                    + "`, but parameter shape does not match " + describeParamShape(expectedArgs)));
            }
            // Absent line only for the bare / getter slots. graphql-java tries is<Name> only for
            // boolean fields, so a missing is<Name> is not reported as an absence.
            if (!slot.isSlot() && !anyNameMatch) {
                out.add(new Candidate.Absent("no method named `" + slot.name() + "`"));
            }
        }

        // What the class's form does not read, named so the rejection says what to write instead: a
        // getter on a record, a bare accessor on any other class, and a public field anywhere.
        for (Method m : backingClass.getMethods()) {
            if (!passesMemberFilter(m)) continue;
            if (record && (m.getName().equals(getterName) || m.getName().equals(isName))) {
                out.add(new Candidate.NearMiss("found `" + describeMethod(m)
                    + "`, but a record is read through its components only"));
            } else if (!record && m.getName().equals(camel)) {
                out.add(new Candidate.NearMiss("found `" + describeMethod(m)
                    + "`, but a class that is no record is read through its get and is getters only ("
                    + getterName + "())"));
            }
        }
        for (Field f : backingClass.getFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            if (!f.getName().equals(camel)) continue;
            out.add(new Candidate.NearMiss("public field `" + camel + "` is not read; "
                + (record ? "make it a component of the record" : "give the class " + getterName + "()")));
        }
        return out;
    }

    /**
     * The discovery-direction reduction: resolves which member the SDL field reads on
     * {@code backingClass} without an expected return type. First name+shape match in candidate
     * order grounds. Used by the binding walk to ground a child backing class and to name the
     * resolved accessor on {@code ProducerBinding.ParentAccessor}, and as a pure presence probe for
     * the carrier discrimination.
     *
     * @return {@link AccessorProbe.Grounded} carrying the resolved member and its generic return
     *     type, or {@link AccessorProbe.NoMatch} whose reason names the closest gated near-miss
     *     (arity, boolean-{@code is}, a member the class's form does not read) when one exists.
     */
    public static AccessorProbe probe(
            Class<?> backingClass,
            String accessorBaseName,
            PerArgument expectedArgs) {

        var candidates = enumerate(backingClass, accessorBaseName, expectedArgs);

        var nearMisses = new ArrayList<String>();
        for (Candidate c : candidates) {
            switch (c) {
                case Candidate.Accepted a ->
                    { return new AccessorProbe.Grounded(a.member(), a.memberName(), a.genericReturnType()); }
                case Candidate.NearMiss nm -> nearMisses.add(nm.reason());
                case Candidate.Absent ignored -> { /* plain absence is not a gated near-miss */ }
            }
        }
        String reason = nearMisses.isEmpty()
            ? "no accessor named `" + accessorBaseName + "` (or get/is variant) on `"
                + backingClass.getName() + "`"
            : "on `" + backingClass.getName() + "`, " + String.join("; ", nearMisses);
        return new AccessorProbe.NoMatch(reason, !nearMisses.isEmpty());
    }

    /**
     * Public, non-static, non-bridge, non-synthetic, not declared by {@code Object}. {@code
     * getMethods()} already restricts to public members, so this adds the remaining exclusions;
     * skipping bridge/synthetic members keeps a covariant-return bridge method's erased return
     * type from winning the name match.
     */
    private static boolean passesMemberFilter(Method m) {
        if (Modifier.isStatic(m.getModifiers())) return false;
        if (m.isBridge() || m.isSynthetic()) return false;
        return m.getDeclaringClass() != Object.class;
    }

    /**
     * A method's parameter list matches the {@code expected} per-argument shape when it has the same
     * arity as {@code expected.args()} with each declared parameter type assignable from the
     * corresponding {@link ArgShape#javaType()}. An {@link Object} {@code javaType} (an argument the
     * calling phase could not resolve to a concrete Java type) degrades that position to an arity-only
     * check: arity stays authoritative in both phases, while per-argument type assignability is
     * the store's to judge.
     */
    private static boolean paramsMatch(Method m, PerArgument expected) {
        var params = m.getGenericParameterTypes();
        if (params.length != expected.args().size()) return false;
        for (int i = 0; i < params.length; i++) {
            Type argType = expected.args().get(i).javaType();
            if (rawClass(argType) == Object.class) continue; // unresolvable argument: arity-only
            if (!isAssignable(params[i], argType)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isBooleanType(Type t) {
        Class<?> raw = rawClass(t);
        return raw == boolean.class || raw == Boolean.class;
    }

    /**
     * Whether a value of type {@code source}, an SDL argument's expected Java type, can flow into a
     * parameter of type {@code target}: "is the source's raw class assignable to the target's raw
     * class", erased, since the check is nominal and not generic-aware.
     */
    private static boolean isAssignable(Type target, Type source) {
        Class<?> targetRaw = rawClass(target);
        Class<?> sourceRaw = rawClass(source);
        if (targetRaw == null || sourceRaw == null) return true;
        if (targetRaw == Object.class) return true;
        if (targetRaw.isAssignableFrom(sourceRaw)) return true;
        // Primitive-vs-boxed equivalence: graphql-java boxes scalars, but a method may declare
        // a primitive parameter or return type. Treat them as compatible.
        return primitiveBoxedEquivalent(targetRaw, sourceRaw);
    }

    private static boolean primitiveBoxedEquivalent(Class<?> a, Class<?> b) {
        return box(a) == box(b);
    }

    private static Class<?> box(Class<?> c) {
        if (c == boolean.class) return Boolean.class;
        if (c == byte.class) return Byte.class;
        if (c == short.class) return Short.class;
        if (c == int.class) return Integer.class;
        if (c == long.class) return Long.class;
        if (c == float.class) return Float.class;
        if (c == double.class) return Double.class;
        if (c == char.class) return Character.class;
        return c;
    }

    private static Class<?> rawClass(Type t) {
        if (t instanceof Class<?> c) return c;
        if (t instanceof java.lang.reflect.ParameterizedType pt && pt.getRawType() instanceof Class<?> c) return c;
        return null;
    }

    private static String simpleTypeName(Type t) {
        Class<?> raw = rawClass(t);
        return raw != null ? raw.getSimpleName() : t.toString();
    }

    private static String describeMethod(Method m) {
        var sb = new StringBuilder();
        sb.append(m.getName()).append("(");
        var params = m.getGenericParameterTypes();
        for (int i = 0; i < params.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(simpleTypeName(params[i]));
        }
        sb.append("): ").append(simpleTypeName(m.getGenericReturnType()));
        return sb.toString();
    }

    private static String describeParamShape(PerArgument pa) {
        if (pa.args().isEmpty()) return "zero arguments";
        var sb = new StringBuilder("(");
        for (int i = 0; i < pa.args().size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(simpleTypeName(pa.args().get(i).javaType()));
        }
        sb.append(")");
        return sb.toString();
    }
}
