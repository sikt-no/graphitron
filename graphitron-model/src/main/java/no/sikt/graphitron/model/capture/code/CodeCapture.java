package no.sikt.graphitron.model.capture.code;

import no.sikt.graphitron.model.sink.AnchorStage;
import no.sikt.graphitron.model.sink.Progress;
import no.sikt.graphitron.model.classpath.ClassfileCensus;
import no.sikt.graphitron.model.classpath.ScalarConstantInput;
import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.sink.BindBatch;
import org.jooq.DSLContext;
import org.jooq.Record3;
import org.jooq.Rows;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static no.sikt.graphitron.model.Tables.CODE_CLASS;
import static no.sikt.graphitron.model.Tables.CODE_CLASS_DECLARED_SUPERTYPE;
import static no.sikt.graphitron.model.Tables.CODE_CONDITION_METHOD;
import static no.sikt.graphitron.model.Tables.CODE_EXTERNAL_FIELD_METHOD;
import static no.sikt.graphitron.model.Tables.CODE_CLASS;
import static no.sikt.graphitron.model.Tables.CODE_METHOD;
import static no.sikt.graphitron.model.Tables.STORE_CLASS_FILE;
import static no.sikt.graphitron.model.Tables.CODE_METHOD_EXCEPTION;
import static no.sikt.graphitron.model.Tables.CODE_METHOD_PARAMETER;
import static no.sikt.graphitron.model.Tables.CODE_CONSTRUCTION;
import static no.sikt.graphitron.model.Tables.CODE_CONSTRUCTOR;
import static no.sikt.graphitron.model.Tables.CODE_CONSTRUCTOR_PARAMETER;
import static no.sikt.graphitron.model.Tables.CODE_TYPE;
import static no.sikt.graphitron.model.Tables.CODE_TYPE_ELEMENT;
import static no.sikt.graphitron.model.Tables.CODE_TYPE_ELEMENT_ARGUMENT;
import static no.sikt.graphitron.model.Tables.CODE_READ_SLOT;
import static no.sikt.graphitron.model.Tables.CODE_WRITE_SLOT;
import static no.sikt.graphitron.model.Tables.CODE_ENUM_CONSTANT;
import static no.sikt.graphitron.model.Tables.CODE_SCALAR_CONSTANT;
import static no.sikt.graphitron.model.Tables.CODE_SERVICE_METHOD;
import static no.sikt.graphitron.model.Tables.CODE_THROWABLE;
import static no.sikt.graphitron.model.Tables.CODE_THROWABLE_SUPERTYPE;
import static no.sikt.graphitron.model.Tables.CODE_DELIVERY_CONTAINER;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SESSION_HANDLE;
import static no.sikt.graphitron.model.Tables.STORE_SOURCE;
import static org.jooq.impl.DSL.excluded;
import static org.jooq.impl.DSL.val;

/**
 * Writes what a schema may name in Java: one arm per directive that takes a Java reference, each
 * admitting the members that directive can take.
 *
 * <p>This is not a census with a filter on top. A census answers what the classpath holds, so its
 * one scope rule has to serve every reader and serves none of them exactly; the classfile census
 * this replaces was read by nobody for that reason, the generator resolving its own names
 * reflectively instead. An arm answers what may be written at one coordinate, and the predicate
 * that decides it is the arm's own.
 *
 * <p>Four arms so far, and they divide by corpus rather than by kind. Two read the whole declared
 * classpath, because what they admit is a library's to declare: the constants
 * {@code @scalarType(scalar:)} names, and the throwables an {@code @error} handler names. Declared
 * rather than whole, a dependency the module did not declare being nameable at no coordinate at
 * all; the classpath reading, {@link ClasspathSourceCapture}, is where that bound is stated, opening
 * no entry the build classified {@link ClasspathEntry.Origin#TRANSITIVE}. Two read the
 * reactor, a condition and a lifter both being consumer code by construction, and the three
 * still to come join them, for what a consumer writes at {@code @service}, {@code @enum} and a
 * reference's condition. Arguments, return types and declared exceptions get no arm of their own,
 * being facts about a method, and a method has exactly one arm.
 *
 * <p>The arms are deliberately specific rather than one method model with a discriminator on it.
 * A relation per arm is what lets each drop the facts its own admission fixes, which is why the
 * condition arm carries no return type and the lifter arm carries neither that nor a static flag:
 * each is one value on every row the arm could ever hold. The supertype over them is a thing to write once several arms exist and their shared
 * payload is a measured fact rather than a prediction.
 *
 * <p>Keyed and swept on the classpath entry, because an entry is shared: several graphs may read
 * one, and a reading replaces the rows of the entries it read and no others.
 */
public final class CodeCapture {

    /** The declared type a constant must have to be nameable in {@code @scalarType(scalar:)}. */
    private static final String SCALAR_TYPE = "graphql.schema.GraphQLScalarType";

    /** The return type a method must have to be nameable in {@code @condition(condition:)}. */
    private static final String JOOQ_CONDITION = "org.jooq.Condition";

    /** The type argument a {@code Field} return carries when it stands in for a condition. */
    private static final String JAVA_BOOLEAN = "java.lang.Boolean";

    /** The return type a lifter must have to be nameable in {@code @externalField(reference:)}. */
    private static final String JOOQ_FIELD = "org.jooq.Field";

    /** The return type of a routine's aggregate form. */
    private static final String JOOQ_AGGREGATE_FUNCTION = "org.jooq.AggregateFunction";

    /** The type that lifter's sole parameter must be, which is the table it lifts from. */
    private static final String JOOQ_TABLE = "org.jooq.Table";
    private static final String JOOQ_TABLE_LIKE = "org.jooq.TableLike";

    /** The class a schema jOOQ generated extends; its package is the schema's. */
    private static final String JOOQ_SCHEMA_IMPL = "org.jooq.impl.SchemaImpl";

    /** The type a {@code @service} parameter has when the run's own jOOQ context is passed to it. */
    private static final String JOOQ_DSL_CONTEXT = "org.jooq.DSLContext";
    private static final String JOOQ_CONFIGURATION = "org.jooq.Configuration";

    /** The role a condition's parameter plays when its declaration names one generated table. */
    private static final String TABLE_CONCRETE = "TABLE_CONCRETE";

    /**
     * The entry origins the reactor built: this module's own output and its siblings'. A declared
     * or transitive dependency is somebody else's code, which is what the arms over consumer code
     * are scoped away from.
     */
    private static final Set<String> REACTOR_ORIGINS =
        Set.of(ClasspathEntry.Origin.PROJECT.name(), ClasspathEntry.Origin.REACTOR.name(),
            ClasspathEntry.Origin.SIBLING.name());

    private CodeCapture() {}

    /**
     * Makes the code rows of the classpath be what its classfiles now declare.
     *
     * @param reading the classpath as the corpus reader read it, which is where the entries and
     *                their provenance are recorded; this gatherer writes its own family and none
     *                of that
     * @param loader  the loader over the run's classpath, for the one fact a classfile cannot
     *                answer, a scalar constant's coercing; null falls back to the thread's
     */
    public static void capture(DSLContext dsl, ClasspathSourceCapture.Reading reading,
                               ClassLoader loader, LocalDateTime touchedAt) {
        Progress.started(dsl, reading.graph(), GATHERER);
        dsl.transaction(tx -> {
            gather(tx.dsl(), reading, loader, touchedAt);
            // Each stage asks the store whether what it derived from has moved: an entry is the
            // store's, read by whichever graph's capture found it changed, and the order is the
            // graph's.
            AnchorStage.runAll(tx.dsl(), reading.graph(), touchedAt, STAGES);
        });
        Progress.completed(dsl, reading.graph(), GATHERER);
    }

    /** This gatherer's row in {@code store_graph_progress}, under the graph the reading was for. */
    public static final String GATHERER = "code";

    /**
     * The anchor phase's stages, in the order they run, which is {@code meta_stage}'s order for this
     * gatherer: after the reading, so a name resolves among the rows the reading has just written.
     */
    public static final List<AnchorStage> STAGES = List.of(
        new AnchorStage("class-exits", ClassExits.class, ClassExits::write),
        new AnchorStage("graph-classes", GraphClasses.class, GraphClasses::write));

    private static void gather(DSLContext dsl, ClasspathSourceCapture.Reading reading,
                               ClassLoader loader, LocalDateTime touchedAt) {
        var census = reading.census();
        // Before the empty-census return: a warm round that re-read nothing still has to read the
        // handle class when the configuration only just named it.
        handleSlots(dsl, reading, touchedAt);
        if (census.entries().isEmpty()) {
            return;
        }
        // The entry rows are the corpus reader's, not this gatherer's: one reading of the
        // classpath records where its rows came from, and two writers of that would be two
        // answers to the same question.
        classes(dsl, census.classes(), touchedAt);
        scalarConstants(dsl, census.classes(), loader, touchedAt);
        enumConstants(dsl, census.classes(), touchedAt);
        var catalog = catalogClasses(census);
        var reactor = memberClasses(census, catalog);
        var nested = nestedClasses(reactor, deliveryContainers(dsl));
        admitted(dsl, nested, touchedAt);
        try (var headers = new ClassHeaders(headerEntries(reading.sources()))) {
            var ancestry = new ClassAncestry(census.classes(), headers);
            throwables(dsl, census.classes(), ancestry, touchedAt);
            methods(dsl, reactor, nested, catalog, ancestry, touchedAt);
            throwableSlots(dsl, census, lookup(census), ancestry, touchedAt);
        }
        // Every entry read, not only the ones that declared something, so an entry that stopped
        // declaring a member loses its row.
        sweep(dsl, reading.read(), touchedAt);
    }

    /**
     * The entries a class header is read from: the reading's files, never the platform's source.
     * {@link ClassHeaders} reads the platform through its own file system, and the platform's
     * source name is a URI, which is no path on Windows.
     */
    static List<java.nio.file.Path> headerEntries(List<ClasspathSourceCapture.ClasspathSource> sources) {
        return sources.stream()
            .map(ClasspathSourceCapture.ClasspathSource::sourceName)
            .filter(name -> !PlatformClasses.SOURCE.equals(name))
            .map(java.nio.file.Path::of)
            .toList();
    }

    /**
     * The members the graph's session handle class offers, which are the slots of the class the
     * build named in {@code <sessionState><handle>}. The reactor gate keeps jar classes out of the
     * member arms, and a handle is routinely a class of a jar, so this class is read whole on purpose,
     * from the entries the build declared, and only its slots are written: it is not a method an
     * author may name, so none of the directive arms gain it. A transitive entry is not one of
     * them: a handle there writes nothing, as a class no entry holds does.
     *
     * <p>Only the class itself is read, so the slots are the members it declares, which is the
     * rule a handle's members follow: a jOOQ record handle offers {@code principal} and
     * {@code sessionNo}, not the {@code Record} API it inherits. A class no entry holds, or a
     * non-public one, writes nothing, and the derivation that reads these rows says so.
     */
    private static void handleSlots(DSLContext dsl, ClasspathSourceCapture.Reading reading,
                                    LocalDateTime touchedAt) {
        var handle = dsl.select(STORE_GRAPH_SESSION_HANDLE.HANDLE_CLASS)
            .from(STORE_GRAPH_SESSION_HANDLE)
            .where(STORE_GRAPH_SESSION_HANDLE.GRAPH_NAME.eq(reading.graph()))
            .fetchOptional(STORE_GRAPH_SESSION_HANDLE.HANDLE_CLASS);
        if (handle.isEmpty()) {
            return;
        }
        // The entries this run reads, never one it skipped: a skipped entry is not this run's to
        // read and has no source row for the class it holds to hang on.
        var entries = reading.sources().stream()
            .filter(source -> !(source instanceof ClasspathSourceCapture.ClasspathSource.Skipped))
            .map(source -> java.nio.file.Path.of(source.sourceName()))
            .toList();
        readWhole(dsl, entries, handle.get(), touchedAt);
    }

    /**
     * The nested classes this reading's reactor classes name, read whole by name, and the nested
     * classes those name in turn. The census leaves a nested class out by its name, its methods being
     * reached through the class declaring it; what it offers and how it is made are not, and a
     * service may return one or take one. So a nested class a method's result or parameter, or a
     * constructor's parameter, names is read here and joins the reactor's classes for the slots and
     * the construction walk alike: one reading of the class feeds both sides.
     *
     * <p>Per entry, and only the entries this reading opened: a name is resolved in the entry of the
     * class that names it, and recorded under that entry. What the store holds for an entry is shared
     * by every graph whose classpath carries it, so it cannot depend on which other entries were read
     * beside it, nor on what some other graph's methods happen to name. A nested class one entry
     * names and another declares is therefore read only where the declaring entry's own classes name
     * it too, and an entry left unopened keeps the rows its own reading wrote.
     *
     * <p>A non-static inner class is read like any other and is still not built: its constructors
     * take the enclosing instance first, so it has no no-argument constructor the walk can use, and
     * it is no record, so it has no canonical one either.
     */
    private static List<ClassfileCensus.ClassAt> nestedClasses(List<ClassfileCensus.ClassAt> reactor,
                                                              Map<String, Container> containers) {
        var found = new ArrayList<ClassfileCensus.ClassAt>();
        var seen = new java.util.HashSet<String>();
        var queue = new java.util.ArrayDeque<ClassfileCensus.ClassAt>(reactor);
        while (!queue.isEmpty()) {
            ClassfileCensus.ClassAt at = queue.poll();
            for (String name : nestedNames(at, containers)) {
                if (!seen.add(at.source() + '\u0000' + name)) {
                    continue;
                }
                ClassfileCensus.readNamed(List.of(java.nio.file.Path.of(at.source())), name)
                    .ifPresent(nested -> {
                        found.add(nested);
                        queue.add(nested);
                    });
            }
        }
        return found;
    }

    /**
     * The nested classes {@code at}'s signatures name: each method's result, erased and as the
     * element it delivers, and each method's and constructor's parameters as the element they take.
     */
    private static java.util.Set<String> nestedNames(ClassfileCensus.ClassAt at,
                                                    Map<String, Container> containers) {
        var names = new java.util.TreeSet<String>();
        for (ClassfileCensus.MethodAt method : at.methods()) {
            names.add(String.valueOf(rootOf(method.returnTypeRefs())));
            names.add(String.valueOf(elementOf(deliveryOf(method.returnTypeRefs(), containers))));
        }
        java.util.stream.Stream.concat(at.methods().stream(), at.constructors().stream())
            .flatMap(method -> method.parameters().stream())
            .forEach(parameter -> names.add(
                String.valueOf(elementOf(deliveryOf(parameter.typeRefs(), containers)))));
        names.removeIf(name -> name.indexOf('$') < 0);
        return names;
    }

    /**
     * {@code className} read whole from {@code entries}, its class and its slots written; nothing
     * where no entry holds it. The session handle's reading: the handle is read on its own, its
     * slots the members it declares.
     */
    private static void readWhole(DSLContext dsl, List<java.nio.file.Path> entries, String className,
                                  LocalDateTime touchedAt) {
        var at = ClassfileCensus.readNamed(entries, className);
        if (at.isEmpty()) {
            return;
        }
        admitted(dsl, List.of(at.get()), touchedAt);
        var containers = deliveryContainers(dsl);
        // The spellings its members declare, so a slot's type is in the dictionary as a method's is.
        types(dsl, at.get().methods().stream()
            .map(method -> new Member(at.get().source(), at.get().className(), method))
            .toList(), containers, touchedAt);
        slots(dsl, List.of(at.get()), List.of(at.get()), containers, touchedAt);
    }

    /**
     * The classes read by name rather than by the census, written as the census writes its own: a
     * class read by name is no census class, so the reading left it no file row, and the rows its
     * slots and its construction key to hang on one. The census's own write of the same keys is an
     * idempotent upsert, and a file row left alone where it exists is the corpus reader's.
     */
    private static void admitted(DSLContext dsl, List<ClassfileCensus.ClassAt> classes,
                                 LocalDateTime touchedAt) {
        if (classes.isEmpty()) {
            return;
        }
        var file = STORE_CLASS_FILE;
        for (ClassfileCensus.ClassAt at : classes) {
            dsl.insertInto(file, file.SOURCE_NAME, file.FILE_PATH, file.BYTE_SIZE, file.MTIME, file.TOUCHED_AT)
                .values(at.source(), at.filePath(),
                    at.byteSize() < 0 ? null : at.byteSize(),
                    at.mtimeMillis() < 0 ? null : LocalDateTime.ofInstant(
                        java.time.Instant.ofEpochMilli(at.mtimeMillis()), java.time.ZoneId.systemDefault()),
                    touchedAt)
                .onDuplicateKeyIgnore()
                .execute();
        }
        classes(dsl, classes, touchedAt);
    }

    /**
     * The constants {@code @scalarType(scalar:)} may name: a public static field whose declared
     * type is exactly {@code GraphQLScalarType}.
     *
     * <p>Exactly, rather than assignable to it: the reference an author writes is resolved by
     * reading the field, and a field declared as a supertype would admit a value that is not one.
     * The admission is read from the classfile; the input type beside it cannot be, the coercing
     * being a live object rather than a signature, so that column alone costs a class load and is
     * null wherever the load or the read does not reach one.
     */
    private static void scalarConstants(DSLContext dsl, List<ClassfileCensus.ClassAt> classes,
                                        ClassLoader loader, LocalDateTime touchedAt) {
        record Constant(String source, String className, String fieldName) {}
        var found = new ArrayList<Constant>();
        for (ClassfileCensus.ClassAt at : classes) {
            for (ClassfileCensus.FieldAt field : at.fields()) {
                if (field.isStatic() && SCALAR_TYPE.equals(field.type())) {
                    found.add(new Constant(at.source(), at.className(), field.name()));
                }
            }
        }
        if (found.isEmpty()) {
            return;
        }
        var t = CODE_SCALAR_CONSTANT;
        var rows = found.stream().collect(Rows.toRowList(
            c -> val(c.source(), t.SOURCE_NAME),
            c -> val(c.className(), t.CLASS_NAME),
            c -> val(c.fieldName(), t.FIELD_NAME),
            c -> val(ScalarConstantInput.of(c.className(), c.fieldName(), loader), t.INPUT_TYPE),
            c -> val(touchedAt, t.TOUCHED_AT)));
        BindBatch.execute(dsl, rows, markers ->
            dsl.insertInto(t, t.SOURCE_NAME, t.CLASS_NAME, t.FIELD_NAME, t.INPUT_TYPE, t.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(t.INPUT_TYPE, excluded(t.INPUT_TYPE))
                .set(t.TOUCHED_AT, excluded(t.TOUCHED_AT)));
    }

    /**
     * The constants each enum class declares: what a GraphQL enum value taken as a Java constant is
     * handed {@code Enum.valueOf} of, by its name or its {@code @field(name:)}. Read off the
     * classfile's enum flag, so a class the census did not read has no rows rather than an empty set.
     */
    private static void enumConstants(DSLContext dsl, List<ClassfileCensus.ClassAt> classes,
                                      LocalDateTime touchedAt) {
        record Constant(String source, String className, String constantName) {}
        var found = new ArrayList<Constant>();
        for (ClassfileCensus.ClassAt at : classes) {
            for (ClassfileCensus.FieldAt field : at.fields()) {
                if (field.isEnumConstant()) {
                    found.add(new Constant(at.source(), at.className(), field.name()));
                }
            }
        }
        if (found.isEmpty()) {
            return;
        }
        var t = CODE_ENUM_CONSTANT;
        var rows = found.stream().collect(Rows.toRowList(
            c -> val(c.source(), t.SOURCE_NAME),
            c -> val(c.className(), t.CLASS_NAME),
            c -> val(c.constantName(), t.CONSTANT_NAME),
            c -> val(touchedAt, t.TOUCHED_AT)));
        BindBatch.execute(dsl, rows, markers ->
            dsl.insertInto(t, t.SOURCE_NAME, t.CLASS_NAME, t.CONSTANT_NAME, t.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(t.TOUCHED_AT, excluded(t.TOUCHED_AT)));
    }

    /**
     * The throwables an {@code @error} handler may name: a class that extends its way to
     * {@code java.lang.Throwable}, and every type it is beside it.
     *
     * <p>The whole classpath and not the reactor, because the exceptions an author maps are the
     * ones no reactor signature names. An unchecked exception is thrown past the method that
     * caused it, so no {@code throws} clause carries it and no arm that reads a signature arrives
     * at one; the jOOQ integrity-constraint exception an {@code @error} handler names is exactly
     * that case.
     *
     * <p>Ancestry is written for the same reason it is followed: it is what tells a checked
     * throwable from an unchecked one and what sorts a specific exception under the family a
     * handler matches on, and none of it can be recomputed here later, the chain running through
     * classes that are on no classpath entry and have no rows.
     */
    private static void throwables(DSLContext dsl, List<ClassfileCensus.ClassAt> classes,
                                   ClassAncestry ancestry, LocalDateTime touchedAt) {
        record Ancestor(String source, String className, String supertypeName) {}
        var found = new ArrayList<ClassfileCensus.ClassAt>();
        var ancestors = new ArrayList<Ancestor>();
        for (ClassfileCensus.ClassAt at : classes) {
            if (!ancestry.isThrowable(at.className())) {
                continue;
            }
            found.add(at);
            for (String supertype : ancestry.ancestorsOf(at.className())) {
                ancestors.add(new Ancestor(at.source(), at.className(), supertype));
            }
        }
        if (found.isEmpty()) {
            return;
        }
        var t = CODE_THROWABLE;
        var rows = found.stream().collect(Rows.toRowList(
            at -> val(at.source(), t.SOURCE_NAME),
            at -> val(at.className(), t.CLASS_NAME),
            at -> val(touchedAt, t.TOUCHED_AT)));
        BindBatch.execute(dsl, rows, markers ->
            dsl.insertInto(t, t.SOURCE_NAME, t.CLASS_NAME, t.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(t.TOUCHED_AT, excluded(t.TOUCHED_AT)));
        if (ancestors.isEmpty()) {
            return;
        }
        var s = CODE_THROWABLE_SUPERTYPE;
        var ancestorRows = ancestors.stream().collect(Rows.toRowList(
            a -> val(a.source(), s.SOURCE_NAME),
            a -> val(a.className(), s.CLASS_NAME),
            a -> val(a.supertypeName(), s.SUPERTYPE_NAME),
            a -> val(touchedAt, s.TOUCHED_AT)));
        BindBatch.execute(dsl, ancestorRows, markers ->
            dsl.insertInto(s, s.SOURCE_NAME, s.CLASS_NAME, s.SUPERTYPE_NAME, s.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(s.TOUCHED_AT, excluded(s.TOUCHED_AT)));
    }

    /**
     * The reactor's public methods, what each declares, and which directive may name each.
     *
     * <p>One pass because the facts divide that way. What a method returns, takes and throws is a
     * property of the declaration and does not vary by the coordinate somebody reached it through,
     * so it is written once; which directive may name it is three different questions and three
     * membership relations. Holding the declaration's facts per arm held one fact as many times as
     * there were arms pointing at the method, and let the copies disagree.
     *
     * <p>The arms partition these methods today and the code does not rely on that. A condition is
     * a method returning exactly {@code org.jooq.Condition}; a lifter is the whole of that
     * directive's contract; and a service is what is left, because {@code @service} resolution
     * applies no filter of its own and a candidate for it is anything that is not already an
     * answer to something else.
     */
    private static void methods(DSLContext dsl, List<ClassfileCensus.ClassAt> classes,
                                List<ClassfileCensus.ClassAt> nested, Set<String> catalog,
                                ClassAncestry ancestry, LocalDateTime touchedAt) {
        record Declared(String source, String className, ClassfileCensus.MethodAt at) {}
        var found = new ArrayList<Declared>();
        for (ClassfileCensus.ClassAt at : classes) {
            for (ClassfileCensus.MethodAt method : at.methods()) {
                found.add(new Declared(at.source(), at.className(), method));
            }
        }
        if (found.isEmpty()) {
            return;
        }
        var containers = deliveryContainers(dsl);
        types(dsl, found.stream()
            .map(d -> new Member(d.source(), d.className(), d.at()))
            .toList(), containers, touchedAt);

        var m = CODE_METHOD;
        var methodRows = found.stream().collect(Rows.toRowList(
            d -> val(d.source(), m.SOURCE_NAME),
            d -> val(d.className(), m.CLASS_NAME),
            d -> val(d.at().name(), m.METHOD_NAME),
            d -> val(d.at().descriptor(), m.DESCRIPTOR),
            d -> val(d.at().isStatic(), m.IS_STATIC),
            d -> val(d.at().qualifiedReturnType(), m.RESULT_TYPE),
            // The parse, at the position that wrote it. The same three values go into the type
            // dictionary beside this, keyed by the spelling; they are a fact about this position
            // and the dictionary is what cannot be swept per class.
            d -> val(rootOf(d.at().returnTypeRefs()), m.RESULT_ERASED_CLASS),
            d -> val(elementOf(deliveryOf(d.at().returnTypeRefs(), containers)),
                m.RESULT_ELEMENT_CLASS),
            d -> val(deliveryNameOf(deliveryOf(d.at().returnTypeRefs(), containers)),
                m.RESULT_DELIVERY),
            d -> val(firstArgumentOf(d.at().returnTypeRefs()), m.RESULT_FIRST_ARGUMENT_CLASS),
            d -> val(formOf(d.at(), ancestry), m.FORM),
            d -> val(touchedAt, m.TOUCHED_AT)));
        BindBatch.execute(dsl, methodRows, markers ->
            dsl.insertInto(m, m.SOURCE_NAME, m.CLASS_NAME, m.METHOD_NAME, m.DESCRIPTOR, m.IS_STATIC,
                    m.RESULT_TYPE, m.RESULT_ERASED_CLASS, m.RESULT_ELEMENT_CLASS, m.RESULT_DELIVERY,
                    m.RESULT_FIRST_ARGUMENT_CLASS, m.FORM, m.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(m.IS_STATIC, excluded(m.IS_STATIC))
                .set(m.RESULT_TYPE, excluded(m.RESULT_TYPE))
                .set(m.RESULT_ERASED_CLASS, excluded(m.RESULT_ERASED_CLASS))
                .set(m.RESULT_ELEMENT_CLASS, excluded(m.RESULT_ELEMENT_CLASS))
                .set(m.RESULT_DELIVERY, excluded(m.RESULT_DELIVERY))
                .set(m.RESULT_FIRST_ARGUMENT_CLASS, excluded(m.RESULT_FIRST_ARGUMENT_CLASS))
                .set(m.FORM, excluded(m.FORM))
                .set(m.TOUCHED_AT, excluded(m.TOUCHED_AT)));
        exceptions(dsl, found.stream()
            .map(d -> new Member(d.source(), d.className(), d.at()))
            .toList(), touchedAt);
        parameters(dsl, found.stream()
            .map(d -> new Member(d.source(), d.className(), d.at()))
            .toList(), ancestry, containers, touchedAt);

        // The nested classes these name offer slots and are made like any other class, a
        // reactor base's accessors inherited among them; their methods name no candidate.
        var all = new ArrayList<ClassfileCensus.ClassAt>(classes);
        all.addAll(nested);
        slots(dsl, all, all, containers, touchedAt);
        construction(dsl, classes, all, containers, touchedAt);

        // The arms are what an author is offered at a directive, and the generated catalog is no
        // code an author names there: its methods are facts above and candidates nowhere.
        var named = found.stream()
            .filter(d -> !catalog.contains(d.source() + '\u0000' + d.className()))
            .toList();
        arm(dsl, CODE_CONDITION_METHOD, named.stream()
            .filter(d -> isConditionMethod(d.at()))
            .map(d -> new Member(d.source(), d.className(), d.at())).toList(), touchedAt);
        arm(dsl, CODE_EXTERNAL_FIELD_METHOD, named.stream()
            .filter(d -> isLifterMethod(d.at(), ancestry))
            .map(d -> new Member(d.source(), d.className(), d.at())).toList(), touchedAt);
        arm(dsl, CODE_SERVICE_METHOD, named.stream()
            .filter(d -> !isConditionMethod(d.at()) && !isLifterMethod(d.at(), ancestry))
            .map(d -> new Member(d.source(), d.className(), d.at())).toList(), touchedAt);

        // The classes an instance service method was found on, whose constructors make its holder.
        var holders = named.stream()
            .filter(d -> !d.at().isStatic())
            .filter(d -> !isConditionMethod(d.at()) && !isLifterMethod(d.at(), ancestry))
            .map(d -> d.source() + '\u0000' + d.className())
            .collect(java.util.stream.Collectors.toSet());
        constructors(dsl, classes.stream()
            .filter(at -> holders.contains(at.source() + '\u0000' + at.className()))
            .toList(), ancestry, containers, touchedAt);
    }

    /**
     * The public constructors of the classes an instance service method was found on, and their
     * parameters, on the method parameters' terms and by their role rule.
     *
     * <p>Read for these classes only: a constructor is named by nothing an author writes, and what
     * reads these rows is the choice of the object an instance service method runs on, so a class no
     * such method is declared on has no holder to choose. An abstract class is passed over for the
     * same reason: its constructors make no object of it, so none of them is a holder.
     */
    private static void constructors(DSLContext dsl, List<ClassfileCensus.ClassAt> classes,
                                     ClassAncestry ancestry, Map<String, Container> containers,
                                     LocalDateTime touchedAt) {
        var found = new ArrayList<Member>();
        for (ClassfileCensus.ClassAt at : classes) {
            if (at.isAbstract()) {
                continue;
            }
            for (ClassfileCensus.MethodAt constructor : at.constructors()) {
                found.add(new Member(at.source(), at.className(), constructor));
            }
        }
        if (found.isEmpty()) {
            return;
        }
        types(dsl, found, containers, touchedAt);

        var c = CODE_CONSTRUCTOR;
        var constructorRows = found.stream().collect(Rows.toRowList(
            member -> val(member.source(), c.SOURCE_NAME),
            member -> val(member.className(), c.CLASS_NAME),
            member -> val(member.at().descriptor(), c.DESCRIPTOR),
            member -> val(member.at().parameters().size(), c.WIDTH),
            member -> val(isBuildable(member.at(), ancestry), c.IS_BUILDABLE),
            member -> val(touchedAt, c.TOUCHED_AT)));
        BindBatch.execute(dsl, constructorRows, markers ->
            dsl.insertInto(c, c.SOURCE_NAME, c.CLASS_NAME, c.DESCRIPTOR, c.WIDTH, c.IS_BUILDABLE,
                    c.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(c.WIDTH, excluded(c.WIDTH))
                .set(c.IS_BUILDABLE, excluded(c.IS_BUILDABLE))
                .set(c.TOUCHED_AT, excluded(c.TOUCHED_AT)));

        record At(Member member, ClassfileCensus.ParameterAt at) {}
        var positions = new ArrayList<At>();
        for (Member member : found) {
            for (ClassfileCensus.ParameterAt parameter : member.at().parameters()) {
                positions.add(new At(member, parameter));
            }
        }
        if (positions.isEmpty()) {
            return;
        }
        var p = CODE_CONSTRUCTOR_PARAMETER;
        var parameterRows = positions.stream().collect(Rows.toRowList(
            row -> val(row.member().source(), p.SOURCE_NAME),
            row -> val(row.member().className(), p.CLASS_NAME),
            row -> val(row.member().at().descriptor(), p.DESCRIPTOR),
            row -> val(row.at().position(), p.POSITION),
            row -> val(row.at().name(), p.PARAMETER_NAME),
            row -> val(row.at().qualifiedType(), p.PARAMETER_TYPE),
            row -> val(rootOf(row.at().typeRefs()), p.ERASED_CLASS),
            row -> val(roleOf(row.at(), ancestry), p.ROLE),
            row -> val(touchedAt, p.TOUCHED_AT)));
        BindBatch.execute(dsl, parameterRows, markers ->
            dsl.insertInto(p, p.SOURCE_NAME, p.CLASS_NAME, p.DESCRIPTOR, p.POSITION,
                    p.PARAMETER_NAME, p.PARAMETER_TYPE, p.ERASED_CLASS, p.ROLE, p.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(p.PARAMETER_NAME, excluded(p.PARAMETER_NAME))
                .set(p.PARAMETER_TYPE, excluded(p.PARAMETER_TYPE))
                .set(p.ERASED_CLASS, excluded(p.ERASED_CLASS))
                .set(p.ROLE, excluded(p.ROLE))
                .set(p.TOUCHED_AT, excluded(p.TOUCHED_AT)));
    }

    /**
     * Whether the run can call this constructor to make a holder: every position is the jOOQ
     * context by the role {@link #roleOf} writes on its parameter row, at most once, so it takes
     * nothing or one {@code DSLContext}. A position anything else fills, a context key included, is
     * one the run cannot supply.
     */
    private static boolean isBuildable(ClassfileCensus.MethodAt constructor, ClassAncestry ancestry) {
        return constructor.parameters().stream()
            .allMatch(at -> at.position() == 0 && "DSL_CONTEXT".equals(roleOf(at, ancestry)));
    }

    /**
     * The types the entry's signatures mention, and what each resolves to.
     *
     * <p>Written before anything that names one, and written once however many positions carry it:
     * a type is a fact about itself, so a parameter and a result that spell it alike are two
     * references to one row rather than two statements of the same thing. Over this module's main
     * sources that is thirteen hundred positions over two hundred types.
     */
    private static void types(DSLContext dsl, List<Member> members,
                              Map<String, Container> containers, LocalDateTime touchedAt) {
        record Written(String source, String typeName, String displayName, String rootClass,
                       Delivery delivery) {}
        var byKey = new java.util.LinkedHashMap<String, Written>();
        for (Member member : members) {
            byKey.putIfAbsent(member.source() + '\u0000' + member.at().qualifiedReturnType(),
                new Written(member.source(), member.at().qualifiedReturnType(),
                    member.at().declaredReturnType(), rootOf(member.at().returnTypeRefs()),
                    deliveryOf(member.at().returnTypeRefs(), containers)));
            for (ClassfileCensus.ParameterAt parameter : member.at().parameters()) {
                byKey.putIfAbsent(member.source() + '\u0000' + parameter.qualifiedType(),
                    new Written(member.source(), parameter.qualifiedType(),
                        parameter.declaredType(), rootOf(parameter.typeRefs()),
                        deliveryOf(parameter.typeRefs(), containers)));
            }
        }
        // Every class a peel lands on is a type too, and gets a row of its own so the relations
        // that hang facts on a class have something to key to. A landing class is named at a
        // position inside some declared type rather than being one, so without this the store
        // could say what a type delivers and could say nothing further about what it delivered.
        for (Written written : List.copyOf(byKey.values())) {
            if (written.delivery() == null) {
                continue;
            }
            String element = written.delivery().elementClass();
            byKey.putIfAbsent(written.source() + '\u0000' + element,
                new Written(written.source(), element, simpleName(element), element, null));
        }
        if (byKey.isEmpty()) {
            return;
        }
        writeTypes(dsl, byKey.values().stream()
            .map(row -> new Named(row.source(), row.typeName(), row.displayName(),
                row.rootClass()))
            .toList(), touchedAt);

        var resolved = byKey.values().stream().filter(row -> row.delivery() != null).toList();
        if (resolved.isEmpty()) {
            return;
        }
        var e = CODE_TYPE_ELEMENT;
        var elementRows = resolved.stream().collect(Rows.toRowList(
            row -> val(row.source(), e.SOURCE_NAME),
            row -> val(row.typeName(), e.TYPE_NAME),
            row -> val(row.delivery().elementClass(), e.ELEMENT_CLASS),
            row -> val(row.delivery().delivery(), e.DELIVERY),
            row -> val(touchedAt, e.TOUCHED_AT)));
        BindBatch.execute(dsl, elementRows, markers ->
            dsl.insertInto(e, e.SOURCE_NAME, e.TYPE_NAME, e.ELEMENT_CLASS, e.DELIVERY, e.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(e.ELEMENT_CLASS, excluded(e.ELEMENT_CLASS))
                .set(e.DELIVERY, excluded(e.DELIVERY))
                .set(e.TOUCHED_AT, excluded(e.TOUCHED_AT)));

        record Argument(String source, String typeName, int position, String argumentClass) {}
        var arguments = resolved.stream()
            .flatMap(row -> row.delivery().arguments().entrySet().stream()
                .map(a -> new Argument(row.source(), row.typeName(), a.getKey(), a.getValue())))
            .toList();
        if (arguments.isEmpty()) {
            return;
        }
        var a = CODE_TYPE_ELEMENT_ARGUMENT;
        var argumentRows = arguments.stream().collect(Rows.toRowList(
            row -> val(row.source(), a.SOURCE_NAME),
            row -> val(row.typeName(), a.TYPE_NAME),
            row -> val(row.position(), a.POSITION),
            row -> val(row.argumentClass(), a.ARGUMENT_CLASS),
            row -> val(touchedAt, a.TOUCHED_AT)));
        BindBatch.execute(dsl, argumentRows, markers ->
            dsl.insertInto(a, a.SOURCE_NAME, a.TYPE_NAME, a.POSITION, a.ARGUMENT_CLASS, a.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(a.ARGUMENT_CLASS, excluded(a.ARGUMENT_CLASS))
                .set(a.TOUCHED_AT, excluded(a.TOUCHED_AT)));
    }

    /**
     * The member names each class offers an author, and the method that reads each.
     *
     * <p>A class takes exactly one arm, chosen by its declared form: a record answers with its
     * components and anything else with its getters. The discriminator is the class's and not the
     * member's, which is what keeps a slot name unambiguous about where it came from.
     *
     * <p>The record arm reads the components rather than the methods, and the difference is not
     * pedantry. A record's accessors are ordinary public methods, and so are the {@code toString},
     * {@code hashCode} and {@code equals} it generates beside them: none is synthetic and none
     * takes an argument, so a rule that admitted every no-argument public method would offer an
     * author {@code toString} as a member. The {@code Record} attribute names the components, and
     * matching them to their accessors is what tells the two apart.
     *
     * <p>The bean rule is the other arm's: {@code get} followed by an upper-case letter offers the
     * remainder with its first letter lowered, and so does {@code is} where the method returns a
     * {@code boolean} or {@code Boolean}. An {@code isTitle} returning a String offers nothing, the
     * {@code is} prefix being a boolean's (Alf, 2026-11-17), so the slots read as the walk does.
     */
    private static void slots(DSLContext dsl, List<ClassfileCensus.ClassAt> classes,
                              List<ClassfileCensus.ClassAt> lookup,
                              Map<String, Container> containers, LocalDateTime touchedAt) {
        record Slot(String source, String className, String declaringClass,
                    ClassfileCensus.MethodAt at, String slotName, String origin) {}
        var byName = byName(lookup);
        var found = new ArrayList<Slot>();
        for (ClassfileCensus.ClassAt at : classes) {
            if ("RECORD".equals(at.kind())) {
                var components = at.components().stream()
                    .map(ClassfileCensus.ComponentAt::name)
                    .collect(java.util.stream.Collectors.toSet());
                for (ClassfileCensus.MethodAt method : at.methods()) {
                    if (method.parameters().isEmpty() && components.contains(method.name())) {
                        found.add(new Slot(at.source(), at.className(), at.className(), method,
                            method.name(), "RECORD_COMPONENT"));
                    }
                }
                continue;
            }
            for (Offered offered : offeredBy(at, byName, CodeCapture::accessorProperty)) {
                found.add(new Slot(at.source(), at.className(), offered.declaringClass(),
                    offered.at(), accessorProperty(offered.at()), "BEAN_ACCESSOR"));
            }
        }
        if (found.isEmpty()) {
            return;
        }
        // The types these slots are about to key to, under the offering class's own entry. An
        // inherited accessor was read from the base class's entry, so its result type was written
        // down under that one, and a slot is partitioned by where the class an author names was
        // found rather than by where the method behind it was.
        types(dsl, found.stream()
            .map(row -> new Member(row.source(), row.className(), row.at()))
            .toList(), containers, touchedAt);
        var t = CODE_READ_SLOT;
        var rows = found.stream().collect(Rows.toRowList(
            row -> val(row.source(), t.SOURCE_NAME),
            row -> val(row.className(), t.CLASS_NAME),
            row -> val(row.at().name(), t.METHOD_NAME),
            row -> val(row.at().descriptor(), t.DESCRIPTOR),
            row -> val(row.declaringClass(), t.DECLARING_CLASS),
            row -> val(row.slotName(), t.SLOT_NAME),
            row -> val(row.at().qualifiedReturnType(), t.SLOT_TYPE),
            // The parse, at the slot, on code_method's result terms. What the offering class yields
            // is the slot's fact, so it is stated here even where the accessor's row states it too.
            row -> val(rootOf(row.at().returnTypeRefs()), t.ERASED_CLASS),
            row -> val(elementOf(deliveryOf(row.at().returnTypeRefs(), containers)),
                t.ELEMENT_CLASS),
            row -> val(deliveryNameOf(deliveryOf(row.at().returnTypeRefs(), containers)),
                t.DELIVERY),
            row -> val(row.origin(), t.ORIGIN),
            row -> val(touchedAt, t.TOUCHED_AT)));
        BindBatch.execute(dsl, rows, markers ->
            dsl.insertInto(t, t.SOURCE_NAME, t.CLASS_NAME, t.METHOD_NAME, t.DESCRIPTOR,
                    t.DECLARING_CLASS, t.SLOT_NAME, t.SLOT_TYPE, t.ERASED_CLASS, t.ELEMENT_CLASS,
                    t.DELIVERY, t.ORIGIN, t.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(t.DECLARING_CLASS, excluded(t.DECLARING_CLASS))
                .set(t.SLOT_NAME, excluded(t.SLOT_NAME))
                .set(t.SLOT_TYPE, excluded(t.SLOT_TYPE))
                .set(t.ERASED_CLASS, excluded(t.ERASED_CLASS))
                .set(t.ELEMENT_CLASS, excluded(t.ELEMENT_CLASS))
                .set(t.DELIVERY, excluded(t.DELIVERY))
                .set(t.ORIGIN, excluded(t.ORIGIN))
                .set(t.TOUCHED_AT, excluded(t.TOUCHED_AT)));
    }

    /**
     * What an inherited member is looked up among: every class this reading holds, and the
     * platform's throwables where the reading did not read the platform itself, so an accessor a
     * class inherits from a base on another entry, or from {@code java.lang.Throwable}, is offered
     * by the class. An entry's rows then depend on the platform it was read under, never on which
     * sibling entries were read beside it, the cost {@code code_throwable_supertype} already
     * accepts.
     */
    private static List<ClassfileCensus.ClassAt> lookup(ClassfileCensus.Census census) {
        boolean platformRead = census.entries().stream()
            .anyMatch(entry -> PlatformClasses.SOURCE.equals(entry.source()));
        if (platformRead) {
            return census.classes();
        }
        var out = new ArrayList<>(census.classes());
        out.addAll(PlatformClasses.throwables());
        return out;
    }

    /**
     * The members each throwable the reading holds offers, inherited ones included: a jar's, the
     * platform's where the reading read it, and the reactor's, whose own slots stop at the reactor's
     * edge. An {@code @error} field is read off the throwable its handler matches, and what it reads
     * is mostly what {@code java.lang.Throwable} declares, so a throwable's members are looked up past
     * its entry. Only a throwable's: what any other class inherits from a base on another entry stays
     * outside its slots, as it always has.
     */
    private static void throwableSlots(DSLContext dsl, ClassfileCensus.Census census,
                                       List<ClassfileCensus.ClassAt> lookup, ClassAncestry ancestry,
                                       LocalDateTime touchedAt) {
        var throwing = census.classes().stream()
            .filter(at -> ancestry.isThrowable(at.className()))
            .toList();
        if (throwing.isEmpty()) {
            return;
        }
        var containers = deliveryContainers(dsl);
        types(dsl, throwing.stream()
            .flatMap(at -> at.methods().stream().map(method -> new Member(at.source(), at.className(), method)))
            .toList(), containers, touchedAt);
        slots(dsl, throwing, lookup, containers, touchedAt);
    }

    /**
     * The classes read, by name, each name's copies in classpath order. One name on two entries is
     * two classes, so a name keeps every copy rather than the first.
     */
    private static Map<String, List<ClassfileCensus.ClassAt>> byName(
        List<ClassfileCensus.ClassAt> classes) {
        var byName = new java.util.LinkedHashMap<String, List<ClassfileCensus.ClassAt>>();
        for (ClassfileCensus.ClassAt at : classes) {
            byName.computeIfAbsent(at.className(), ignored -> new ArrayList<>()).add(at);
        }
        return byName;
    }

    /**
     * The copy of {@code className} a class on {@code source} reaches: its own entry's where that
     * entry declares one, so what an entry offers is read off the entry, and otherwise the first
     * copy read; null where none was.
     */
    private static ClassfileCensus.ClassAt copyOf(
        Map<String, List<ClassfileCensus.ClassAt>> byName, String className, String source) {
        var copies = byName.get(className);
        if (copies == null) {
            return null;
        }
        return copies.stream()
            .filter(copy -> copy.source().equals(source))
            .findFirst()
            .orElse(copies.getFirst());
    }

    /** One method a class offers, and the class it is written on. */
    private record Offered(ClassfileCensus.MethodAt at, String declaringClass) {}

    /**
     * Every method of one shape a class offers, its superclasses' included, nearest declaration
     * winning.
     *
     * <p>What an author may name is what the class offers rather than what its own file declares,
     * so a member a base class declares is one the subclass offers and both sides of the model owe
     * it: the emitter reaches an inherited accessor and an inherited setter alike, through the
     * subclass, without caring which file either came from.
     *
     * <p>The walk is the extends chain and stops where the classpath does, which is the same best
     * effort every walk past a classfile makes: a base class no entry declares contributes what it
     * can be read for, which is nothing. Overriding is by name and descriptor, which is what
     * overriding is, and the nearest class wins because that is the method the call reaches.
     */
    private static List<Offered> offeredBy(
        ClassfileCensus.ClassAt at, Map<String, List<ClassfileCensus.ClassAt>> byName,
        java.util.function.Function<ClassfileCensus.MethodAt, String> shape) {
        var offered = new ArrayList<Offered>();
        var overridden = new java.util.HashSet<String>();
        var walked = new java.util.LinkedHashSet<String>();
        ClassfileCensus.ClassAt walking = at;
        while (walking != null && walked.add(walking.className())) {
            for (ClassfileCensus.MethodAt method : walking.methods()) {
                if (shape.apply(method) != null
                    && overridden.add(method.name() + method.descriptor())) {
                    offered.add(new Offered(method, walking.className()));
                }
            }
            String source = walking.source();
            walking = walking.supertypes().stream()
                .filter(supertype -> "EXTENDS".equals(supertype.declaredVia()))
                .map(supertype -> copyOf(byName, supertype.name(), source))
                .filter(java.util.Objects::nonNull)
                .findFirst()
                .orElse(null);
        }
        return offered;
    }

    /**
     * The property a no-argument getter offers, or null where the method is not one: a {@code get}
     * getter of any type, an {@code is} getter of a {@code boolean} or {@code Boolean} only.
     */
    private static String accessorProperty(ClassfileCensus.MethodAt method) {
        if (!method.parameters().isEmpty() || method.isStatic()) {
            return null;
        }
        String get = propertyAfter(method.name(), "get");
        if (get != null) {
            return get;
        }
        return returnsBoolean(method) ? propertyAfter(method.name(), "is") : null;
    }

    private static boolean returnsBoolean(ClassfileCensus.MethodAt method) {
        return method.descriptor().endsWith(")Z") || method.descriptor().endsWith(")Ljava/lang/Boolean;");
    }

    private static String propertyAfter(String methodName, String prefix) {
        if (!methodName.startsWith(prefix) || methodName.length() <= prefix.length()) {
            return null;
        }
        char first = methodName.charAt(prefix.length());
        if (first == Character.toLowerCase(first)) {
            return null;
        }
        return Character.toLowerCase(first) + methodName.substring(prefix.length() + 1);
    }

    /**
     * How a value of each class a generator has to make is made, and what goes into it.
     *
     * <p>Reached rather than enumerated, which is what keeps the relation about the generator's
     * problem instead of about the classpath. A type at a result position is only read, so it owes
     * accessors and nothing here. A type at a parameter position has to exist before it can be
     * passed, so what it delivers is constructed, and whatever that constructor takes is
     * constructed in turn. The walk starts at the parameter positions of {@code classes} and closes
     * over the constructors it finds among {@code lookup}, the nested classes those signatures name
     * among them, so a class nothing is ever passed has no row however constructible it looks.
     *
     * <p>A class the walk reaches and cannot make is silence rather than a row saying so. An
     * interface, an enum and a class whose constructors all take arguments it cannot supply are the
     * same answer to a consumer, which is that this is not a class a generator can hand over, and
     * the walk stops there rather than recording a shape nobody can emit.
     */
    private static void construction(DSLContext dsl, List<ClassfileCensus.ClassAt> classes,
                                     List<ClassfileCensus.ClassAt> lookup,
                                     Map<String, Container> containers, LocalDateTime touchedAt) {
        var byName = byName(lookup);
        var queue = new java.util.ArrayDeque<ClassfileCensus.ClassAt>();
        var reached = java.util.Collections.newSetFromMap(
            new java.util.IdentityHashMap<ClassfileCensus.ClassAt, Boolean>());
        for (ClassfileCensus.ClassAt at : classes) {
            for (ClassfileCensus.MethodAt method : at.methods()) {
                for (ClassfileCensus.ParameterAt parameter : method.parameters()) {
                    delivered(parameter.typeRefs(), at.source(), containers, byName, reached, queue);
                }
            }
        }

        record Made(ClassfileCensus.ClassAt at, ClassfileCensus.MethodAt constructor, String shape) {}
        var made = new ArrayList<Made>();
        while (!queue.isEmpty()) {
            // A copy and not a name: one name on two entries is two classes, and a position reaches
            // the one on its own entry where that entry declares it.
            ClassfileCensus.ClassAt at = queue.poll();
            boolean positional = "RECORD".equals(at.kind());
            ClassfileCensus.MethodAt constructor = positional
                ? canonicalConstructor(at) : noArgumentConstructor(at);
            if (constructor == null) {
                continue;
            }
            made.add(new Made(at, constructor, positional ? "POSITIONAL" : "SETTERS"));
            // What goes in has to be made too, on the same terms the parameter positions above
            // reached this class by.
            if (positional) {
                for (ClassfileCensus.ParameterAt parameter : constructor.parameters()) {
                    delivered(parameter.typeRefs(), at.source(), containers, byName, reached,
                        queue);
                }
            } else {
                for (ClassfileCensus.MethodAt setter : settersOf(at, byName)) {
                    delivered(setter.parameters().getFirst().typeRefs(), at.source(),
                        containers, byName, reached, queue);
                }
            }
        }
        if (made.isEmpty()) {
            return;
        }
        // The types the write slots are about to key to, before they key to them. A member filled
        // through a constructor is a position no method walk named, so the signature pass cannot
        // have written its type. The class being made needs none: it keys into code_class, which
        // the reading wrote before any of this ran.
        var named = new java.util.LinkedHashMap<String, Named>();
        for (Made row : made) {
            var carried = "POSITIONAL".equals(row.shape())
                ? row.constructor().parameters()
                : settersOf(row.at(), byName).stream()
                    .map(method -> method.parameters().getFirst())
                    .toList();
            for (ClassfileCensus.ParameterAt parameter : carried) {
                named.putIfAbsent(row.at().source() + '\u0000' + parameter.qualifiedType(),
                    new Named(row.at().source(), parameter.qualifiedType(),
                        parameter.declaredType(), rootOf(parameter.typeRefs())));
            }
        }
        writeTypes(dsl, List.copyOf(named.values()), touchedAt);

        var c = CODE_CONSTRUCTION;
        var constructionRows = made.stream().collect(Rows.toRowList(
            row -> val(row.at().source(), c.SOURCE_NAME),
            row -> val(row.at().className(), c.CLASS_NAME),
            row -> val(row.shape(), c.SHAPE),
            row -> val(row.constructor().descriptor(), c.DESCRIPTOR),
            row -> val(touchedAt, c.TOUCHED_AT)));
        BindBatch.execute(dsl, constructionRows, markers ->
            dsl.insertInto(c, c.SOURCE_NAME, c.CLASS_NAME, c.SHAPE, c.DESCRIPTOR, c.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(c.SHAPE, excluded(c.SHAPE))
                .set(c.DESCRIPTOR, excluded(c.DESCRIPTOR))
                .set(c.TOUCHED_AT, excluded(c.TOUCHED_AT)));

        record Slot(String source, String className, String methodName, String descriptor,
                    int position, String slotName, ClassfileCensus.ParameterAt parameter) {}
        var slots = new ArrayList<Slot>();
        for (Made row : made) {
            if ("POSITIONAL".equals(row.shape())) {
                var components = row.at().components();
                var parameters = row.constructor().parameters();
                for (int i = 0; i < parameters.size() && i < components.size(); i++) {
                    slots.add(new Slot(row.at().source(), row.at().className(), "<init>",
                        row.constructor().descriptor(), i, components.get(i).name(),
                        parameters.get(i)));
                }
                continue;
            }
            for (ClassfileCensus.MethodAt setter : settersOf(row.at(), byName)) {
                slots.add(new Slot(row.at().source(), row.at().className(), setter.name(),
                    setter.descriptor(), 0, setterProperty(setter),
                    setter.parameters().getFirst()));
            }
        }
        if (slots.isEmpty()) {
            return;
        }
        var w = CODE_WRITE_SLOT;
        var slotRows = slots.stream().collect(Rows.toRowList(
            row -> val(row.source(), w.SOURCE_NAME),
            row -> val(row.className(), w.CLASS_NAME),
            row -> val(row.methodName(), w.METHOD_NAME),
            row -> val(row.descriptor(), w.DESCRIPTOR),
            row -> val(row.position(), w.POSITION),
            row -> val(row.slotName(), w.SLOT_NAME),
            row -> val(row.parameter().qualifiedType(), w.SLOT_TYPE),
            // The parse, at the argument that carries the member, on code_method_parameter's terms.
            row -> val(rootOf(row.parameter().typeRefs()), w.ERASED_CLASS),
            row -> val(elementOf(deliveryOf(row.parameter().typeRefs(), containers)),
                w.ELEMENT_CLASS),
            row -> val(deliveryNameOf(deliveryOf(row.parameter().typeRefs(), containers)),
                w.DELIVERY),
            row -> val(touchedAt, w.TOUCHED_AT)));
        BindBatch.execute(dsl, slotRows, markers ->
            dsl.insertInto(w, w.SOURCE_NAME, w.CLASS_NAME, w.METHOD_NAME, w.DESCRIPTOR, w.POSITION,
                    w.SLOT_NAME, w.SLOT_TYPE, w.ERASED_CLASS, w.ELEMENT_CLASS, w.DELIVERY,
                    w.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(w.SLOT_NAME, excluded(w.SLOT_NAME))
                .set(w.SLOT_TYPE, excluded(w.SLOT_TYPE))
                .set(w.ERASED_CLASS, excluded(w.ERASED_CLASS))
                .set(w.ELEMENT_CLASS, excluded(w.ELEMENT_CLASS))
                .set(w.DELIVERY, excluded(w.DELIVERY))
                .set(w.TOUCHED_AT, excluded(w.TOUCHED_AT)));
    }

    /** Queues what a declared type delivers, where that is a class this reading read. */
    private static void delivered(List<ClassfileCensus.TypeRefAt> refs, String source,
                                  Map<String, Container> containers,
                                  Map<String, List<ClassfileCensus.ClassAt>> byName,
                                  java.util.Set<ClassfileCensus.ClassAt> reached,
                                  java.util.Deque<ClassfileCensus.ClassAt> queue) {
        Delivery delivery = deliveryOf(refs, containers);
        var copy = delivery == null ? null : copyOf(byName, delivery.elementClass(), source);
        if (copy != null && reached.add(copy)) {
            queue.add(copy);
        }
    }

    /**
     * The constructor whose parameters are the record's components, which is the one that makes a
     * record in one call. Matched on the erased parameter types in header order, so a second
     * constructor a record declares for convenience is not mistaken for it.
     */
    private static ClassfileCensus.MethodAt canonicalConstructor(ClassfileCensus.ClassAt at) {
        var components = at.components();
        for (ClassfileCensus.MethodAt constructor : at.constructors()) {
            var parameters = constructor.parameters();
            if (parameters.size() != components.size()) {
                continue;
            }
            boolean matches = true;
            for (int i = 0; i < parameters.size(); i++) {
                if (!parameters.get(i).type().equals(components.get(i).type())) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                return constructor;
            }
        }
        return null;
    }

    /**
     * The no-argument constructor, which is what a class filled one member at a time starts from.
     *
     * <p>An abstract class has none for this purpose however many it declares. A public constructor
     * on an abstract class is there for its subclasses to chain to and calling it is not a thing any
     * emitter can do, so a rule reading constructors alone would admit a class nothing can make.
     */
    private static ClassfileCensus.MethodAt noArgumentConstructor(ClassfileCensus.ClassAt at) {
        if (at.isAbstract() || "INTERFACE".equals(at.kind()) || "ANNOTATION".equals(at.kind())) {
            return null;
        }
        return at.constructors().stream()
            .filter(constructor -> constructor.parameters().isEmpty())
            .findFirst()
            .orElse(null);
    }

    /**
     * Every setter a class offers, its superclasses' included, nearest declaration winning.
     *
     * <p>What an author may fill is what the class offers rather than what its own file declares,
     * so a member a base class declares is one the emitter reaches through the subclass and has to
     * be offered here too. The walk is the extends chain and stops where the classpath does, which
     * is the same best effort every walk past a classfile makes: a base class no entry declares
     * contributes what it cannot be read for, which is nothing.
     *
     * <p>Overriding is by name and descriptor, which is what overriding is, and the nearest class
     * wins because that is the method the call actually reaches.
     */
    private static List<ClassfileCensus.MethodAt> settersOf(
        ClassfileCensus.ClassAt at, Map<String, List<ClassfileCensus.ClassAt>> byName) {
        return offeredBy(at, byName, CodeCapture::setterProperty).stream()
            .map(Offered::at)
            .toList();
    }

    /**
     * The property a setter fills, or null where the method is not one: {@code set} followed by an
     * upper-case letter, taking exactly one argument. The read side's rule in the other direction,
     * and it reads no type for the same reason that one does not.
     */
    private static String setterProperty(ClassfileCensus.MethodAt method) {
        if (method.parameters().size() != 1 || method.isStatic()) {
            return null;
        }
        return propertyAfter(method.name(), "set");
    }

    /**
     * Every class the reading read, which is the row everything class-keyed below references, and
     * the supertypes its own header names.
     *
     * <p>Not reactor-scoped the way the arms above it are: a class an author can name may come
     * from any entry, a jOOQ interface on a declared jar included.
     *
     * <p>The supertypes are the clauses the classfile writes and nothing above them, so every
     * writer of a class row states its edges and no edge is read from a class the reading did not
     * read. What a class is through them depends on which copy of each name a graph sees, so it is
     * decided per graph, by {@link GraphClasses}, and never here.
     */
    private static void classes(DSLContext dsl, List<ClassfileCensus.ClassAt> classes,
                                LocalDateTime touchedAt) {
        if (classes.isEmpty()) {
            return;
        }
        var c = CODE_CLASS;
        var rows = classes.stream().collect(Rows.toRowList(
            at -> val(at.source(), c.SOURCE_NAME),
            at -> val(at.className(), c.CLASS_NAME),
            at -> val(at.filePath(), c.FILE_PATH),
            at -> val(touchedAt, c.TOUCHED_AT)));
        BindBatch.execute(dsl, rows, markers ->
            dsl.insertInto(c, c.SOURCE_NAME, c.CLASS_NAME, c.FILE_PATH, c.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(c.FILE_PATH, excluded(c.FILE_PATH))
                .set(c.TOUCHED_AT, excluded(c.TOUCHED_AT)));
        record Edge(String source, String className, String supertypeName, String declaredVia) {}
        var edges = classes.stream()
            .flatMap(at -> at.supertypes().stream()
                .map(supertype -> new Edge(at.source(), at.className(), supertype.name(),
                    supertype.declaredVia())))
            .toList();
        if (edges.isEmpty()) {
            return;
        }
        var s = CODE_CLASS_DECLARED_SUPERTYPE;
        var edgeRows = edges.stream().collect(Rows.toRowList(
            e -> val(e.source(), s.SOURCE_NAME),
            e -> val(e.className(), s.CLASS_NAME),
            e -> val(e.supertypeName(), s.SUPERTYPE_NAME),
            e -> val(e.declaredVia(), s.DECLARED_VIA),
            e -> val(touchedAt, s.TOUCHED_AT)));
        BindBatch.execute(dsl, edgeRows, markers ->
            dsl.insertInto(s, s.SOURCE_NAME, s.CLASS_NAME, s.SUPERTYPE_NAME, s.DECLARED_VIA,
                    s.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(s.DECLARED_VIA, excluded(s.DECLARED_VIA))
                .set(s.TOUCHED_AT, excluded(s.TOUCHED_AT)));
    }

    /** One type as this gatherer names it: where it was read, its key, and how it renders. */
    private record Named(String source, String typeName, String displayName,
                         String rootClass) {}

    /**
     * The type rows, idempotently.
     *
     * <p>Two passes write them, and neither is the other's subset. The signature pass reaches a
     * type by reading a method, and the construction pass reaches one by following what a
     * constructor takes, which is a signature no method walk visits. So the relation is filled
     * where a type is first needed rather than in one place that would have to anticipate both.
     */
    private static void writeTypes(DSLContext dsl, List<Named> types, LocalDateTime touchedAt) {
        if (types.isEmpty()) {
            return;
        }
        var t = CODE_TYPE;
        var rows = types.stream().collect(Rows.toRowList(
            row -> val(row.source(), t.SOURCE_NAME),
            row -> val(row.typeName(), t.TYPE_NAME),
            row -> val(row.displayName(), t.DISPLAY_NAME),
            row -> val(row.rootClass(), t.ROOT_CLASS),
            row -> val(touchedAt, t.TOUCHED_AT)));
        BindBatch.execute(dsl, rows, markers ->
            dsl.insertInto(t, t.SOURCE_NAME, t.TYPE_NAME, t.DISPLAY_NAME, t.ROOT_CLASS,
                    t.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(t.DISPLAY_NAME, excluded(t.DISPLAY_NAME))
                .set(t.ROOT_CLASS, excluded(t.ROOT_CLASS))
                .set(t.TOUCHED_AT, excluded(t.TOUCHED_AT)));
    }

    /**
     * The class a declared type names at its root, or null where it names none.
     *
     * <p>Not a step of the peel and not derivable from one: the peel descends and answers what the
     * type delivers, and this stays where the declaration starts and answers what the type is. They
     * agree only on a type that is a class already, which is exactly the population where the
     * distinction does not arise.
     */
    private static String rootOf(List<ClassfileCensus.TypeRefAt> refs) {
        for (ClassfileCensus.TypeRefAt ref : refs) {
            if (ref.path().isEmpty()) {
                return ref.referencedClass();
            }
        }
        return null;
    }

    /** A binary class name as a surface renders it, which for a bare class is its last segment. */
    private static String simpleName(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }

    /** One method as this gatherer passes it around: where it was read, and what it declares. */
    private record Member(String source, String className, ClassfileCensus.MethodAt at) {}

    /**
     * One arm's membership. Every arm has the same four columns because membership is the whole of
     * what an arm says once the declaration's facts are held once, so they take one writer rather
     * than three that would have to agree.
     */
    private static void arm(DSLContext dsl, org.jooq.impl.TableImpl<?> table,
                            List<Member> members, LocalDateTime touchedAt) {
        if (members.isEmpty()) {
            return;
        }
        var t = CODE_SERVICE_METHOD;
        var rows = members.stream().collect(Rows.toRowList(
            member -> val(member.source(), t.SOURCE_NAME),
            member -> val(member.className(), t.CLASS_NAME),
            member -> val(member.at().name(), t.METHOD_NAME),
            member -> val(member.at().descriptor(), t.DESCRIPTOR),
            member -> val(touchedAt, t.TOUCHED_AT)));
        BindBatch.execute(dsl, rows, markers ->
            dsl.insertInto(table, table.field(t.SOURCE_NAME), table.field(t.CLASS_NAME),
                    table.field(t.METHOD_NAME), table.field(t.DESCRIPTOR), table.field(t.TOUCHED_AT))
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(table.field(t.TOUCHED_AT), excluded(table.field(t.TOUCHED_AT))));
    }


    /**
     * The {@code throws} clause, one row per class named. Read by the {@code @error} channel
     * check and by {@code @condition}'s admission, which refuses a set of same-named declarations
     * that disagree on it.
     */
    private static void exceptions(DSLContext dsl, List<Member> members, LocalDateTime touchedAt) {
        record Thrown(Member member, String exceptionClass) {}
        var rows = new ArrayList<Thrown>();
        for (Member member : members) {
            for (String thrown : member.at().declaredExceptions()) {
                rows.add(new Thrown(member, thrown));
            }
        }
        if (rows.isEmpty()) {
            return;
        }
        var e = CODE_METHOD_EXCEPTION;
        var bound = rows.stream().collect(Rows.toRowList(
            row -> val(row.member().source(), e.SOURCE_NAME),
            row -> val(row.member().className(), e.CLASS_NAME),
            row -> val(row.member().at().name(), e.METHOD_NAME),
            row -> val(row.member().at().descriptor(), e.DESCRIPTOR),
            row -> val(row.exceptionClass(), e.EXCEPTION_CLASS),
            row -> val(touchedAt, e.TOUCHED_AT)));
        BindBatch.execute(dsl, bound, markers ->
            dsl.insertInto(e, e.SOURCE_NAME, e.CLASS_NAME, e.METHOD_NAME, e.DESCRIPTOR,
                    e.EXCEPTION_CLASS, e.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(e.TOUCHED_AT, excluded(e.TOUCHED_AT)));
    }

    /**
     * Whether the condition arm admits this method, which is its return type and nothing else.
     *
     * <p>A {@code Condition}, or a {@code Field<Boolean>}, which jOOQ accepts wherever the generator
     * places the call. The manual documents the first; the generator checks neither, and admitting
     * the second is what keeps a method it generates for from reading here as one nobody wrote. The
     * type argument is read off the signature rather than assumed, so a raw or wildcarded
     * {@code Field} stays out.
     */
    private static boolean isConditionMethod(ClassfileCensus.MethodAt method) {
        return JOOQ_CONDITION.equals(method.returnType())
            || JOOQ_FIELD.equals(method.returnType())
                && firstArgument(method.returnTypeRefs())
                    .filter(ref -> JAVA_BOOLEAN.equals(ref.referencedClass())
                        && "NONE".equals(ref.variance()))
                    .isPresent();
    }

    /**
     * The jOOQ call form a method's signature offers, on {@code code_method.form}'s terms. Read off the
     * signature alone, whoever wrote the method: a generated {@code Routines} holder offers the forms
     * because its methods have these shapes, and a hand-written method of the same shape offers them
     * too. Only a static method offers one, every form being a call graphitron makes without a holder.
     */
    private static String formOf(ClassfileCensus.MethodAt method, ClassAncestry ancestry) {
        if (!method.isStatic()) {
            return "NONE";
        }
        if (!method.parameters().isEmpty()
                && JOOQ_CONFIGURATION.equals(method.parameters().getFirst().type())) {
            return "EXECUTE";
        }
        if (JOOQ_FIELD.equals(method.returnType())) {
            return "VALUE";
        }
        if (JOOQ_AGGREGATE_FUNCTION.equals(method.returnType())) {
            return "AGGREGATE";
        }
        if (ancestry.isA(method.returnType(), JOOQ_TABLE)) {
            return "TABLE";
        }
        return "NONE";
    }

    /** Whether the lifter arm admits this method, which is every clause of its contract. */
    private static boolean isLifterMethod(ClassfileCensus.MethodAt method, ClassAncestry ancestry) {
        return method.isStatic() && JOOQ_FIELD.equals(method.returnType())
            && method.parameters().size() == 1
            && ancestry.isA(method.parameters().getFirst().type(), JOOQ_TABLE);
    }

    /**
     * The classes whose members are read: the reactor's, and the generated catalog's wherever its
     * entry sits. The catalog's classes are read for their facts and kept out of the directive arms,
     * which {@link #methods} decides by the same set.
     *
     * <p>A graph's catalog is consumer code whatever entry carries it. A reactor build's generated
     * classes are the reactor's already, and a catalog built elsewhere and declared as a jar is the
     * same code reached another way, so its schema packages are read with their members too: a
     * holder method's form and a record's accessors are code facts like any others. Which classes
     * are a catalog's is read off the entry too, never off a graph's choice of catalog, so an
     * entry's rows are the same whichever graphs share the store; a graph that configures no
     * catalog still sees the one its classpath carries (Alf, 2026-11-27). What a class's rows say
     * is still read from its classfile alone.
     */
    private static List<ClassfileCensus.ClassAt> memberClasses(ClassfileCensus.Census census,
                                                               Set<String> catalog) {
        var admitted = new java.util.LinkedHashSet<>(reactorClasses(census));
        census.classes().stream()
            .filter(at -> catalog.contains(at.source() + '\u0000' + at.className()))
            .forEach(admitted::add);
        return List.copyOf(admitted);
    }

    /**
     * The census classes of the generated catalogs the entries carry, each as its entry and its name
     * joined by a NUL: the classes under the package of a schema class jOOQ generated, a concrete
     * class extending {@code org.jooq.impl.SchemaImpl}, in the entry that declares it. Read off the
     * entry's own classfiles, so every reading of an entry admits the same classes.
     */
    private static Set<String> catalogClasses(ClassfileCensus.Census census) {
        var schemaPackages = new java.util.HashSet<String>();
        for (ClassfileCensus.ClassAt at : census.classes()) {
            if (!at.isAbstract() && at.supertypes().stream().anyMatch(supertype ->
                    supertype.name().equals(JOOQ_SCHEMA_IMPL) && supertype.declaredVia().equals("EXTENDS"))) {
                int dot = at.className().lastIndexOf('.');
                if (dot > 0) {
                    schemaPackages.add(at.source() + '\u0000' + at.className().substring(0, dot));
                }
            }
        }
        if (schemaPackages.isEmpty()) {
            return Set.of();
        }
        var found = new java.util.HashSet<String>();
        for (ClassfileCensus.ClassAt at : census.classes()) {
            for (int dot = at.className().lastIndexOf('.'); dot > 0; dot = at.className().lastIndexOf('.', dot - 1)) {
                if (schemaPackages.contains(at.source() + '\u0000' + at.className().substring(0, dot))) {
                    found.add(at.source() + '\u0000' + at.className());
                    break;
                }
            }
        }
        return Set.copyOf(found);
    }

    /**
     * The classes of the entries the reactor built, which is the corpus the arms over consumer code
     * read.
     *
     * <p>A predicate over what the producer already classified rather than a second classpath: an
     * entry is the reactor's exactly when its origin is this module's own output or a sibling
     * module's, and a declared or transitive dependency is somebody else's code no matter what it
     * declares. Scoping here and not in the census, because the classpath arms beside these read
     * the whole of it and the two must go on reading one reading of the bytes.
     */
    private static List<ClassfileCensus.ClassAt> reactorClasses(ClassfileCensus.Census census) {
        var reactor = census.entries().stream()
            .filter(at -> REACTOR_ORIGINS.contains(at.origin()))
            .map(ClassfileCensus.EntryAt::source)
            .collect(Collectors.toSet());
        return census.classes().stream()
            .filter(at -> reactor.contains(at.source()))
            .toList();
    }


    private record Exception(String source, String className, ClassfileCensus.MethodAt at) {}



    /**
     * The parameters, their roles and what each contains, plus the catalog table a concrete table
     * position names.
     *
     * <p>The role is one column over five exclusive values rather than one vocabulary per arm,
     * because a position typed as a jOOQ table is typed that way whoever is asking. What that
     * means at a coordinate is the arm's reading of it.
     */
    private static void parameters(DSLContext dsl, List<Member> members, ClassAncestry ancestry,
                                   Map<String, Container> containers, LocalDateTime touchedAt) {
        record At(Member member, ClassfileCensus.ParameterAt at, String role, String extraction) {}
        var found = new ArrayList<At>();
        for (Member member : members) {
            for (ClassfileCensus.ParameterAt parameter : member.at().parameters()) {
                String root = rootClass(parameter);
                found.add(new At(member, parameter, roleOf(parameter, ancestry),
                    root != null && ancestry.isEnum(root) ? "ENUM_VALUE_OF" : "DIRECT"));
            }
        }
        if (found.isEmpty()) {
            return;
        }
        var p = CODE_METHOD_PARAMETER;
        var rows = found.stream().collect(Rows.toRowList(
            row -> val(row.member().source(), p.SOURCE_NAME),
            row -> val(row.member().className(), p.CLASS_NAME),
            row -> val(row.member().at().name(), p.METHOD_NAME),
            row -> val(row.member().at().descriptor(), p.DESCRIPTOR),
            row -> val(row.at().position(), p.POSITION),
            row -> val(row.at().name(), p.PARAMETER_NAME),
            row -> val(row.at().qualifiedType(), p.PARAMETER_TYPE),
            // The parse, at the position, on code_method's result terms.
            row -> val(rootOf(row.at().typeRefs()), p.ERASED_CLASS),
            row -> val(elementOf(deliveryOf(row.at().typeRefs(), containers)), p.ELEMENT_CLASS),
            row -> val(deliveryNameOf(deliveryOf(row.at().typeRefs(), containers)), p.DELIVERY),
            row -> val(firstArgumentOf(row.at().typeRefs()), p.FIRST_ARGUMENT_CLASS),
            row -> val(elementOf(deliveryOf(row.at().typeRefs(), LIST_ONLY)), p.LIST_ELEMENT_CLASS),
            row -> val(row.role(), p.ROLE),
            row -> val(row.extraction(), p.EXTRACTION),
            row -> val(touchedAt, p.TOUCHED_AT)));
        BindBatch.execute(dsl, rows, markers ->
            dsl.insertInto(p, p.SOURCE_NAME, p.CLASS_NAME, p.METHOD_NAME, p.DESCRIPTOR, p.POSITION,
                    p.PARAMETER_NAME, p.PARAMETER_TYPE, p.ERASED_CLASS, p.ELEMENT_CLASS, p.DELIVERY,
                    p.FIRST_ARGUMENT_CLASS, p.LIST_ELEMENT_CLASS, p.ROLE, p.EXTRACTION, p.TOUCHED_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(p.PARAMETER_NAME, excluded(p.PARAMETER_NAME))
                .set(p.PARAMETER_TYPE, excluded(p.PARAMETER_TYPE))
                .set(p.ERASED_CLASS, excluded(p.ERASED_CLASS))
                .set(p.ELEMENT_CLASS, excluded(p.ELEMENT_CLASS))
                .set(p.DELIVERY, excluded(p.DELIVERY))
                .set(p.FIRST_ARGUMENT_CLASS, excluded(p.FIRST_ARGUMENT_CLASS))
                .set(p.LIST_ELEMENT_CLASS, excluded(p.LIST_ELEMENT_CLASS))
                .set(p.ROLE, excluded(p.ROLE))
                .set(p.EXTRACTION, excluded(p.EXTRACTION))
                .set(p.TOUCHED_AT, excluded(p.TOUCHED_AT)));
    }

    /**
     * What one parameter position is for, decided here rather than by a reader.
     *
     * <p>The table test is assignability asked of the erasure, which is the question the generator
     * asks and the one a generated table class answers through a chain the census does not hold.
     * Concrete or not is then the declaration's own answer: a position written as
     * {@code org.jooq.Table} itself, raw or wildcarded, names no table, and neither does one written
     * as a type variable, whose erasure is a bound the source never wrote. A position written as
     * {@code org.jooq.TableLike}, which every table is, takes any table too and is the same role;
     * {@code Object} takes a table as well but is no table type, and stays {@code OTHER}.
     *
     * <p>The jOOQ context is matched by exact type, not by assignability: a position declared as a
     * class implementing {@code DSLContext} asks for a value of that class, which the run does not
     * have, while {@code DSLContext} and {@code Configuration} are the two forms jOOQ hands a caller
     * the context it runs in.
     */
    private static String roleOf(ClassfileCensus.ParameterAt at, ClassAncestry ancestry) {
        if (JOOQ_DSL_CONTEXT.equals(at.type())) {
            return "DSL_CONTEXT";
        }
        if (JOOQ_CONFIGURATION.equals(at.type())) {
            return "CONFIGURATION";
        }
        if (JOOQ_TABLE_LIKE.equals(at.type())) {
            return "TABLE_ANY";
        }
        if (!ancestry.isA(at.type(), JOOQ_TABLE)) {
            return "OTHER";
        }
        String root = rootClass(at);
        return root == null || JOOQ_TABLE.equals(root) ? "TABLE_ANY" : TABLE_CONCRETE;
    }

    /**
     * The class the declaration names as its first type argument, or null where it names none: a
     * raw or non-generic type, or a first argument that is a type variable or an unbounded wildcard.
     * Read off the census's own reference at path {@code 0}, so {@code Set<FilmRecord>} answers
     * {@code FilmRecord} and {@code Set<List<FilmRecord>>} answers {@code List}.
     */
    private static String firstArgumentOf(List<ClassfileCensus.TypeRefAt> refs) {
        return firstArgument(refs).map(ClassfileCensus.TypeRefAt::referencedClass).orElse(null);
    }

    /** The census's reference at the first type argument, path {@code 0}, where it names a class. */
    private static Optional<ClassfileCensus.TypeRefAt> firstArgument(
            List<ClassfileCensus.TypeRefAt> refs) {
        return refs.stream().filter(ref -> ref.path().equals("0")).findFirst();
    }

    /** The class the declaration names at the root of the type, or null where it names none. */
    private static String rootClass(ClassfileCensus.ParameterAt at) {
        return at.typeRefs().stream()
            .filter(ref -> ref.path().isEmpty())
            .map(ClassfileCensus.TypeRefAt::referencedClass)
            .findFirst()
            .orElse(null);
    }

    /**
     * What a declared type hands over, and how a caller receives it.
     *
     * <p>{@code delivery} is the decision rather than the containers behind it: DIRECT where the
     * type is the class and nothing was peeled, WRAPPED where something was and none of it
     * multiplies, MANY where something does. A reader asking whether one value can be handed to a
     * position asks for DIRECT and never has to know that java.util.List is a container.
     * {@code arguments} are the element's own type arguments by position, those naming a class
     * exactly.
     */
    private record Delivery(String elementClass, String delivery, java.util.SortedMap<Integer, String> arguments) {}

    /** The delivered class, or null where the type peels to none; the two columns are null together. */
    private static String elementOf(Delivery delivery) {
        return delivery == null ? null : delivery.elementClass();
    }

    /** How it delivers, on the same terms. */
    private static String deliveryNameOf(Delivery delivery) {
        return delivery == null ? null : delivery.delivery();
    }

    /** One container the delivery walk peels: which position carries the payload, and whether
     *  arriving through it means many rather than one. */
    private record Container(String elementIndex, boolean multiplies) {}

    /**
     * The one container a value read through lists arrives in, each list as a {@code java.util.List}:
     * peeling this alone says what a parameter takes once those lists are read through.
     */
    private static final Map<String, Container> LIST_ONLY = Map.of("java.util.List", new Container("0", true));

    /**
     * The container vocabulary, read from the code family's stated relation rather than spelled
     * again, so the list of containers exists once.
     */
    private static Map<String, Container> deliveryContainers(DSLContext dsl) {
        var c = CODE_DELIVERY_CONTAINER;
        return dsl.select(c.CONTAINER_CLASS, c.ELEMENT_INDEX, c.MULTIPLIES)
            .from(c)
            .fetchMap(Record3::value1, row -> new Container(row.value2(), row.value3()));
    }

    /**
     * The class a declared type arrives at once every delivery container is peeled off it, or null
     * where it names no class at all.
     *
     * <p>A loop rather than a fixed number of steps, which is the whole of what moving this to
     * capture buys beyond the cost: the rule stated in SQL has to be unrolled, so it answers to a
     * depth and stops. Peeling ends where the type is not a container, and also where a container's
     * payload position names nothing, which is what an unbounded wildcard is: a reader of
     * {@code List<?>} is given the list, because that is as far as the declaration goes.
     */
    private static Delivery deliveryOf(List<ClassfileCensus.TypeRefAt> refs,
                                       Map<String, Container> containers) {
        var byPath = new HashMap<String, String>();
        for (ClassfileCensus.TypeRefAt ref : refs) {
            byPath.put(ref.path(), ref.referencedClass());
        }
        String element = byPath.get("");
        if (element == null) {
            return null;
        }
        String path = "";
        boolean descended = false;
        boolean many = false;
        var walked = new HashSet<String>();
        while (walked.add(path)) {
            var container = containers.get(element);
            if (container == null) {
                break;
            }
            String next = path.isEmpty() ? container.elementIndex()
                : path + "." + container.elementIndex();
            String at = byPath.get(next);
            if (at == null) {
                break;
            }
            descended = true;
            many |= container.multiplies();
            path = next;
            element = at;
        }
        // The element's own arguments: the positions one step below where the peel stopped.
        var arguments = new java.util.TreeMap<Integer, String>();
        String prefix = path.isEmpty() ? "" : path + ".";
        for (ClassfileCensus.TypeRefAt ref : refs) {
            String rest = ref.path().startsWith(prefix) ? ref.path().substring(prefix.length()) : null;
            if (rest != null && rest.matches("\\d+") && "NONE".equals(ref.variance())) {
                arguments.put(Integer.parseInt(rest), ref.referencedClass());
            }
        }
        return new Delivery(element, many ? "MANY" : descended ? "WRAPPED" : "DIRECT", arguments);
    }

    /**
     * Deletes the rows of the entries this reading read that it did not touch, which are the
     * members those entries no longer declare.
     *
     * <p>The ancestry rows, a throwable's and any class's declared supertypes, are swept before
     * their parents and on their own instant rather than by cascade: a class that kept its row and
     * lost a supertype is a live case, the class having been recompiled against a shallower
     * hierarchy, and a cascade from the parent would never fire for it.
     */
    private static void sweep(DSLContext dsl, List<String> sources, LocalDateTime touchedAt) {
        for (org.jooq.Table<?> table : List.of(
                CODE_METHOD_PARAMETER, CODE_METHOD_EXCEPTION, CODE_WRITE_SLOT, CODE_CONSTRUCTION,
                CODE_CONSTRUCTOR_PARAMETER, CODE_CONSTRUCTOR, CODE_READ_SLOT,
                CODE_SERVICE_METHOD, CODE_CONDITION_METHOD, CODE_EXTERNAL_FIELD_METHOD,
                CODE_METHOD, CODE_TYPE_ELEMENT_ARGUMENT, CODE_TYPE_ELEMENT, CODE_TYPE,
                CODE_THROWABLE_SUPERTYPE, CODE_THROWABLE, CODE_SCALAR_CONSTANT, CODE_ENUM_CONSTANT,
                CODE_CLASS_DECLARED_SUPERTYPE, CODE_CLASS)) {
            dsl.deleteFrom(table)
                .where(table.field(CODE_METHOD.SOURCE_NAME).in(sources))
                .and(table.field(CODE_METHOD.TOUCHED_AT).ne(touchedAt))
                .execute();
        }
    }
}
