package no.sikt.graphitron.emit;

import no.sikt.graphitron.render.ColumnValuesRef;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.WildcardTypeName;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Emits how an input object is made into a class, from one of {@link BuildQuery}'s constructions:
 * one helper per class, taking the input object's map as graphql-java hands it over and answering
 * the class's value.
 *
 * <pre>{@code
 * @SuppressWarnings("unchecked")
 * private static FilmBundleDraft buildDrafts(Map<?, ?> in) {
 *     String name1 = (String) in.get("name");
 *     Integer capacity2 = in.get("limits") instanceof Map<?, ?> group3 ? (Integer) group3.get("capacity") : null;
 *     List<Map<String, Object>> films4In = (List<Map<String, Object>>) in.get("films");
 *     List<FilmDraft> films4 = films4In == null ? null
 *         : films4In.stream().map(films4Element -> films4Element == null ? null : buildDrafts_films(films4Element)).toList();
 *     return new FilmBundleDraft(name1, capacity2, films4);
 * }
 * }</pre>
 *
 * <p>A record is made by its canonical constructor, every component in header order and a member no
 * field fills taking its default. Anything else is made empty and filled by its setters, a setter
 * called only for a field the client sent, so a member it did not send keeps the value the class
 * gives it. A field's value is read off its map, through a grouping's map where it is grouped, and is
 * {@code null} wherever a map on the way is absent, and turned into what the member takes by
 * {@link ArgumentConversion}, as the binding's stored extraction and container say: an enum value as
 * its constant, a nested input object through the helper that makes the member's class, each element
 * so where the member gathers a list, a set or an array of them.
 */
public final class BuildEmitter {

    private BuildEmitter() {}

    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName STRING = ClassName.get("java.lang", "String");
    private static final TypeName ANY_MAP = ParameterizedTypeName.get(MAP,
        WildcardTypeName.subtypeOf(Object.class), WildcardTypeName.subtypeOf(Object.class));

    /**
     * The helpers that make {@code build}'s class, the first named {@code name} and taking the input
     * object's map, the rest making the classes of its nested input objects.
     */
    public static List<MethodSpec> helpers(BuildQuery.Build build, String name, NodeIdDecodeEmitter.Runtime runtime) {
        var out = new ArrayList<MethodSpec>();
        helper(build, name, runtime, out);
        return out;
    }

    /**
     * The helper that makes {@code build}'s jOOQ record from an input object's map: each column set
     * from the first of its fields the client sent, a value through the column's own conversion by
     * {@code fromArray}, bounded first by {@code ColumnValues.fromWire}, and an explicit null as null, a column no field was sent for left untouched, so
     * the record's dirty flags are what the client wrote. Every value is loaded before any explicit null
     * is set: each {@code fromArray} clears the dirty flag of a null already on a {@code NOT NULL}
     * column, so a null written first would not survive a later load. Then the node ids decoded
     * into the same record, after every plain write so their agreement check sees it, a conflict
     * naming every input field writing the column; and last a node id sent as an explicit null, which
     * nulls the columns it would have written that no other field wrote.
     *
     * <p>Where no fact of the store says which columns must agree, as for an insert or a service's
     * record, {@code decodeInto}'s own check on the record's dirty flags decides it: every column a
     * decode finds already set must agree. An identifying write's agreement is the store's, and is
     * built by {@link #identifyingRecordHelper}.
     */
    public static MethodSpec recordHelper(BuildQuery.RecordBuild build, String name,
                                          NodeIdDecodeEmitter.Runtime runtime) {
        return recordHelper(build, name, runtime, Optional.empty());
    }

    /**
     * The helper that makes an identifying write's record, as {@link #recordHelper} does, except that
     * which columns must agree is the store's alone: {@code agree} names the columns
     * {@code graphitron_occurrence_identifying_write_overlap} states several input fields bind, by
     * their generated names. Each node id is decoded into a record of its own, so the decode checks
     * nothing; then each of its columns in {@code agree} that another field already set is checked to
     * agree, a disagreement failing the call naming every input field writing it, and every other
     * column taken as decoded. A column the build writes from more than one field that {@code agree}
     * does not name is a generator bug: the store and the build disagree on the input's bindings.
     */
    public static MethodSpec identifyingRecordHelper(BuildQuery.RecordBuild build, String name,
                                                     NodeIdDecodeEmitter.Runtime runtime,
                                                     java.util.Set<String> agree) {
        return recordHelper(build, name, runtime, Optional.of(java.util.Set.copyOf(agree)), Optional.empty());
    }

    /**
     * The helper that makes an update's record, as {@link #identifyingRecordHelper} does, except that
     * what a node id sent as an explicit null clears is the store's too: {@code clears} holds, by the
     * coordinate of each nullable reference's input field occurrence, what its null does to each
     * column it carries, by the column's generated name. {@code CLEARED} sets the column null;
     * {@code SHARED} sets it null where no other input set it; {@code KEPT}, or a column {@code clears}
     * does not name, is left to the inputs that name the row or set it.
     */
    public static MethodSpec updateRecordHelper(BuildQuery.RecordBuild build, String name,
                                                NodeIdDecodeEmitter.Runtime runtime, java.util.Set<String> agree,
                                                java.util.Map<String, java.util.Map<String, String>> clears) {
        return recordHelper(build, name, runtime, Optional.of(java.util.Set.copyOf(agree)),
            Optional.of(java.util.Map.copyOf(clears)));
    }

    private static MethodSpec recordHelper(BuildQuery.RecordBuild build, String name,
                                           NodeIdDecodeEmitter.Runtime runtime,
                                           Optional<java.util.Set<String>> agree) {
        return recordHelper(build, name, runtime, agree, Optional.empty());
    }

    private static MethodSpec recordHelper(BuildQuery.RecordBuild build, String name,
                                           NodeIdDecodeEmitter.Runtime runtime,
                                           Optional<java.util.Set<String>> agree,
                                           Optional<java.util.Map<String, java.util.Map<String, String>>> clears) {
        var type = SessionIdentityRows.classOf(build.recordClass());
        var table = SessionIdentityRows.classOf(build.tablesClass());
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(type)
            .addParameter(ANY_MAP, "in")
            .addStatement("$T out = new $T()", type, type);
        // The values first, then the explicit nulls, each column from the first of its fields sent. A
        // field under a grouping is read through it, and an absent or null grouping sends nothing.
        var groups = new int[] {0};
        for (boolean nulls : new boolean[] {false, true}) {
            for (var column : build.columns()) {
                var field = CodeBlock.of("$T.$L.$L", table, build.tableField(), column.columnJavaName());
                boolean first = true;
                for (var path : column.paths()) {
                    var reach = reach(path, groups);
                    var sent = path.getLast();
                    var condition = CodeBlock.of("$L$L.containsKey($S)", reach.condition(), reach.map(), sent);
                    if (first) {
                        method.beginControlFlow("if ($L)", condition);
                        first = false;
                    } else {
                        method.nextControlFlow("else if ($L)", condition);
                    }
                    if (nulls) {
                        method.beginControlFlow("if ($L.get($S) == null)", reach.map(), sent)
                            .addStatement("out.set($L, null)", field)
                            .endControlFlow();
                    } else {
                        method.beginControlFlow("if ($L.get($S) != null)", reach.map(), sent)
                            .addStatement("out.fromArray(new $T[] {$T.fromWire($L.getDataType(), $L.get($S))}, $L)",
                                Object.class, ColumnValuesRef.of(runtime.outputPackage()), field, reach.map(), sent,
                                field)
                            .endControlFlow();
                    }
                }
                method.endControlFlow();
            }
        }
        var counter = new int[] {0};
        for (var member : build.decodes()) {
            var id = "id" + (++counter[0]);
            var reach = reach(member.path(), groups);
            method.beginControlFlow("if ($L$L.get($S) instanceof $T $L)", reach.condition(), reach.map(),
                member.path().getLast(), STRING, id);
            if (agree.isPresent()) {
                var shared = sharedColumns(build, member);
                var unstated = shared.stream().filter(c -> !agree.get().contains(c)).toList();
                if (!unstated.isEmpty()) {
                    throw new IllegalStateException("Graphitron generator bug (identifying write): "
                        + String.join(".", member.path()) + " decodes into " + unstated
                        + ", which another input field writes, and the store states no agreement for it");
                }
                NodeIdDecodeEmitter.agreeing(method, CodeBlock.of("out"), member.decode().orElseThrow(), id,
                    agree.get(), conflictLabel(build, member), runtime);
            } else {
                NodeIdDecodeEmitter.into(method, CodeBlock.of("out"), member.decode().orElseThrow(), id,
                    conflictLabel(build, member), runtime);
            }
            method.endControlFlow();
        }
        for (var member : build.decodes()) {
            var decode = member.decode().orElseThrow();
            var sent = member.path().getLast();
            var reach = reach(member.path(), groups);
            var cleared = clears.map(c -> c.getOrDefault(member.coordinate(), java.util.Map.of()));
            if (cleared.isPresent() && decode.columnJavaNames().stream()
                    .noneMatch(c -> !"KEPT".equals(cleared.get().getOrDefault(c, "KEPT")))) {
                continue;
            }
            method.beginControlFlow("if ($L$L.containsKey($S) && $L.get($S) == null)", reach.condition(), reach.map(),
                sent, reach.map(), sent);
            for (var column : decode.columnJavaNames()) {
                var field = CodeBlock.of("$T.$L.$L", SessionIdentityRows.classOf(decode.tablesClass()),
                    decode.tableField(), column);
                var reading = cleared.map(c -> c.getOrDefault(column, "KEPT")).orElse("SHARED");
                switch (reading) {
                    case "CLEARED" -> method.addStatement("out.set($L, null)", field);
                    case "SHARED" -> method.beginControlFlow("if (!out.touched($L))", field)
                        .addStatement("out.set($L, null)", field)
                        .endControlFlow();
                    default -> { }
                }
            }
            method.endControlFlow();
        }
        return method.addStatement("return out").build();
    }

    /** Where a path's last name is read: the map it is in, and what must hold to reach that map. */
    private record Reach(CodeBlock condition, String map) {}

    /**
     * Reaches the map a path's last name is in, through each grouping before it: {@code in} at the
     * top, else a fresh pattern variable bound by an {@code instanceof} chain the condition ends
     * ready for {@code &&}.
     */
    private static Reach reach(List<String> path, int[] groups) {
        var condition = CodeBlock.builder();
        var map = "in";
        for (var group : path.subList(0, path.size() - 1)) {
            var next = "group" + (++groups[0]);
            condition.add("$L.get($S) instanceof $T $L && ", map, group, ANY_MAP, next);
            map = next;
        }
        return new Reach(condition.build(), map);
    }

    /** The columns {@code member}'s decode writes that another input field of {@code build} writes too. */
    private static List<String> sharedColumns(BuildQuery.RecordBuild build, BuildQuery.Member member) {
        var columns = member.decode().orElseThrow().columnJavaNames();
        var others = new java.util.HashSet<String>();
        build.columns().forEach(c -> others.add(c.columnJavaName()));
        for (var other : build.decodes()) {
            if (other != member) {
                others.addAll(other.decode().orElseThrow().columnJavaNames());
            }
        }
        return columns.stream().filter(others::contains).toList();
    }

    /**
     * How a decode's disagreement with another writer of a column names them: every input field
     * writing a column the decode writes, the plain ones first, then the node ids in order, as
     * {@code input fields 'binIdText', 'binId'}.
     */
    private static String conflictLabel(BuildQuery.RecordBuild build, BuildQuery.Member member) {
        var columns = member.decode().orElseThrow().columnJavaNames();
        var writers = new java.util.LinkedHashSet<String>();
        for (var column : build.columns()) {
            if (columns.contains(column.columnJavaName())) {
                column.paths().forEach(path -> writers.add(String.join(".", path)));
            }
        }
        for (var other : build.decodes()) {
            if (other.decode().orElseThrow().columnJavaNames().stream().anyMatch(columns::contains)) {
                writers.add(String.join(".", other.path()));
            }
        }
        return "input fields " + writers.stream().map(w -> "'" + w + "'")
            .collect(java.util.stream.Collectors.joining(", "));
    }

    private static void helper(BuildQuery.Build build, String name, NodeIdDecodeEmitter.Runtime runtime,
                               List<MethodSpec> out) {
        var type = SessionIdentityRows.classOf(build.className());
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addAnnotation(com.palantir.javapoet.AnnotationSpec.builder(SuppressWarnings.class)
                .addMember("value", "$S", "unchecked").build())
            .returns(type)
            .addParameter(ANY_MAP, "in");
        out.add(null);
        int index = out.size() - 1;
        var counter = new int[] {0};
        // The node ids, one record per member however many fields decode into it: declared and
        // filled first at POSITIONAL, where they are constructor arguments, and after every plain
        // setter at SETTERS, so the decode's agreement check sees each plain write. A list of node ids
        // is a value of its own, each id decoded into a record of its own.
        var decoded = new java.util.LinkedHashMap<String, List<BuildQuery.Member>>();
        for (var member : build.members()) {
            if (member.decode().isPresent() && !member.list()) {
                decoded.computeIfAbsent(member.slot().slotName(), k -> new ArrayList<>()).add(member);
            }
        }
        if ("POSITIONAL".equals(build.shape())) {
            var records = decodes(method, decoded, runtime, counter);
            var arguments = new ArrayList<CodeBlock>();
            for (var slot : build.slots()) {
                var member = build.members().stream()
                    .filter(m -> m.slot().position() == slot.position()).findFirst();
                // A component no field fills is MEMBER_UNFILLED, refused before emission.
                if (member.isEmpty()) {
                    throw new IllegalStateException("record component " + slot.slotName() + " of "
                        + type + " is filled by no member; MEMBER_UNFILLED refuses that before emission");
                }
                arguments.add(member.get().decode().isPresent() && !member.get().list()
                        ? CodeBlock.of("$L", records.get(slot.slotName()))
                    : value(method, member.get(), name, runtime, counter, out));
            }
            method.addStatement("return new $T($L)", type, CodeBlock.join(arguments, ", "));
        } else {
            method.addStatement("$T out = new $T()", type, type);
            for (var member : build.members()) {
                if (member.decode().isPresent() && !member.list()) {
                    continue;
                }
                var sent = sent(member.path(), counter);
                method.beginControlFlow("if ($L)", sent);
                method.addStatement("out.$L($L)", member.slot().methodName(), value(method, member, name, runtime, counter, out))
                    .endControlFlow();
            }
            var records = decodes(method, decoded, runtime, counter);
            for (var group : decoded.values()) {
                var anySent = CodeBlock.join(group.stream().map(m -> sent(m.path(), counter)).toList(), " || ");
                method.beginControlFlow("if ($L)", anySent)
                    .addStatement("out.$L($L)", group.getFirst().slot().methodName(),
                        records.get(group.getFirst().slot().slotName()))
                    .endControlFlow();
            }
            method.addStatement("return out");
        }
        out.set(index, method.build());
    }

    /**
     * Each node id member's record, decoded from every field naming the member into one instance: a
     * record made only when an id arrives, so a member no id fills stays null, and an id
     * {@code decodeInto} refuses refused for the input field it came from. Answers each member's local.
     */
    private static java.util.Map<String, String> decodes(MethodSpec.Builder method,
                                                         java.util.Map<String, List<BuildQuery.Member>> decoded,
                                                         NodeIdDecodeEmitter.Runtime runtime, int[] counter) {
        var locals = new java.util.HashMap<String, String>();
        for (var entry : decoded.entrySet()) {
            var local = "decoded" + (++counter[0]);
            var recordType = SessionIdentityRows.classOf(entry.getValue().getFirst().decode().orElseThrow().recordClass());
            method.addStatement("$T $L = null", recordType, local);
            for (var member : entry.getValue()) {
                var maps = maps(member.path(), counter);
                var read = CodeBlock.of("$L.get($S)", maps.last(), member.path().getLast());
                var id = "id" + (++counter[0]);
                method.beginControlFlow(maps.guard().isEmpty() ? "if ($L instanceof $T $L)" : "if ($L && $L instanceof $T $L)",
                        maps.guard().isEmpty() ? new Object[] {read, STRING, id} : new Object[] {maps.guard(), read, STRING, id})
                    .addStatement("if ($L == null) $L = new $T()", local, local, recordType);
                NodeIdDecodeEmitter.into(method, CodeBlock.of("$L", local), member.decode().orElseThrow(), id,
                    String.join(".", member.path()), runtime);
                method.endControlFlow();
            }
            locals.put(entry.getKey(), local);
        }
        return locals;
    }

    /** Whether the client sent the field: every map on the way is there, and the last holds its name. */
    private static CodeBlock sent(List<String> path, int[] counter) {
        var maps = maps(path, counter);
        var contains = CodeBlock.of("$L.containsKey($S)", maps.last(), path.getLast());
        return maps.guard().isEmpty() ? contains : CodeBlock.of("$L && $L", maps.guard(), contains);
    }

    /**
     * A member's value, read off its map and made into what the member takes by
     * {@link ArgumentConversion}, as the binding's stored extraction and container say: the statements
     * declaring it are added to {@code method}, and the value is answered. A primitive member taking
     * the value as sent and left out takes its type's default.
     */
    private static CodeBlock value(MethodSpec.Builder method, BuildQuery.Member member, String name,
                                   NodeIdDecodeEmitter.Runtime runtime, int[] counter, List<MethodSpec> out) {
        var slotType = SessionIdentityRows.typeOf(member.slot().slotType());
        java.util.function.Function<String, IllegalStateException> bug = what -> new IllegalStateException(
            "Graphitron generator bug (build): member " + member.slot().slotName() + " of " + name + " " + what);
        if (member.extraction() == null) {
            throw bug.apply("has no extraction the store states");
        }
        var container = ArgumentConversion.container(member.container(), bug);
        if ("AS_SENT".equals(member.extraction()) && container == ArgumentConversion.Container.SINGLE
                && slotType.isPrimitive()) {
            var maps = maps(member.path(), counter);
            var read = CodeBlock.of("$L.get($S)", maps.last(), member.path().getLast());
            var made = CodeBlock.of("$L instanceof $T number$L ? number$L : $L", read, slotType.box(), ++counter[0],
                counter[0], defaultOf(slotType));
            return maps.guard().isEmpty() ? made : CodeBlock.of("($L ? $L : $L)", maps.guard(), made, defaultOf(slotType));
        }
        ArgumentConversion.Element element = switch (member.extraction()) {
            case "NODE_ID_RECORD" -> {
                // Decoded as a parameter is: a list of node ids each into a record of its own.
                var helperName = name + "_" + member.slot().slotName();
                out.add(NodeIdDecodeEmitter.parameterHelper(helperName, slotType, member.decoded().orElseThrow(
                    () -> bug.apply("takes a node id the build states no decode for")), runtime));
                yield new ArgumentConversion.Element.NodeIdRecord(helperName);
            }
            case "BUILT" -> {
                var helperName = name + "_" + member.slot().slotName();
                switch (member.nested().orElseThrow(() -> bug.apply("takes an input object the build states no class for"))) {
                    case BuildQuery.Build build -> helper(build, helperName, runtime, out);
                    case BuildQuery.RecordBuild record -> out.add(recordHelper(record, helperName, runtime));
                }
                yield new ArgumentConversion.Element.Built(helperName);
            }
            case "ENUM_VALUE_OF" -> new ArgumentConversion.Element.EnumValueOf();
            case "AS_SENT" -> new ArgumentConversion.Element.AsSent();
            default -> throw bug.apply("is read " + member.extraction() + ", which no member is");
        };
        var local = member.slot().slotName() + ++counter[0];
        ArgumentConversion.declare(element, container, slotType, local, (declared, into) -> {
            var maps = maps(member.path(), counter);
            var read = ArgumentReads.typed(declared, CodeBlock.of("$L.get($S)", maps.last(), member.path().getLast()));
            return ArgumentReads.declare(declared, into,
                maps.guard().isEmpty() ? read : CodeBlock.of("$L ? $L : null", maps.guard(), read));
        }, bug).forEach(method::addStatement);
        return CodeBlock.of("$L", local);
    }

    /**
     * The maps a grouped field is read through: a condition binding each grouping's map, empty where
     * the field is not grouped, and the name of the map the field itself is in.
     */
    private record Maps(CodeBlock guard, String last) {}

    private static Maps maps(List<String> path, int[] counter) {
        var conditions = new ArrayList<CodeBlock>();
        String at = "in";
        for (int i = 0; i < path.size() - 1; i++) {
            var group = "group" + (++counter[0]);
            conditions.add(CodeBlock.of("$L.get($S) instanceof $T $L", at, path.get(i), ANY_MAP, group));
            at = group;
        }
        return new Maps(CodeBlock.join(conditions, " && "), at);
    }

    /** What a member no field fills is made with: zero or false for a primitive, else null. */
    private static CodeBlock defaultOf(TypeName type) {
        if (TypeName.BOOLEAN.equals(type)) return CodeBlock.of("false");
        if (TypeName.CHAR.equals(type)) return CodeBlock.of("'\\0'");
        if (TypeName.INT.equals(type)) return CodeBlock.of("0");
        if (TypeName.LONG.equals(type)) return CodeBlock.of("0L");
        if (TypeName.FLOAT.equals(type)) return CodeBlock.of("0F");
        if (TypeName.DOUBLE.equals(type)) return CodeBlock.of("0D");
        if (type.isPrimitive()) return CodeBlock.of("($T) 0", type);
        return CodeBlock.of("null");
    }

}
