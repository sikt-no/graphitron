package no.sikt.graphitron.lsp.inlay;

import no.sikt.graphitron.lsp.facts.CatalogTable;
import no.sikt.graphitron.lsp.facts.TypeBackingClass;
import no.sikt.graphitron.lsp.facts.TypeMemberScope;
import no.sikt.graphitron.model.read.StoreHandle;
import org.jooq.Condition;
import org.jooq.Field;
import org.jooq.Records;
import org.jooq.TableField;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.CODE_READ_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CODE_REFERENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CODE_REFERENCE_RESOLUTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_OBJECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_BACKING;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHQL_IMPLEMENTS_INTERFACE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_UNION_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ROOT_OPERATION;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.falseCondition;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectDistinct;
import static org.jooq.impl.DSL.selectOne;

/**
 * Everything one inlay-hint request asks the store, in one statement. A projection and not a view: it
 * joins the relations owning each fact to the coordinates one visible region happens to contain, and
 * produces the shape the renderers are about to walk. Nothing here is a rule of its own, each
 * precedence being applied from the reader that owns it rather than restated.
 *
 * <p>The shape is {@code DiagnosticFacts}': a multiset per arm, each subquery over the one relation
 * owning its fact, nothing joined between arms, and the whole driven from no table so no arm is
 * conditional on another's rows. What differs is the grain. A recalculation spans the files a capture
 * touched and unions their questions; an inlay request is one file's window and has no wider unit to
 * belong to, so the statement is the region's.
 *
 * <p>That grain is the reason this surface wanted the recomposition most. An editor reissues the
 * request on every scroll, so a count that tracked the region was paid at the cadence of the cursor
 * rather than of a build, and the arm that grew with it was the overlay of an omitted
 * {@code @field(name:)}: resolving one walked the site's own match, then the type's binding, then its
 * backing class, then that class's slots, each round trip's subject decided by the answer before it.
 * Those four questions are asked of four relations sharing no key, so they were always askable at
 * once, and the chain was in the reading rather than in the facts.
 *
 * <p>Every arm reads a stored relation and none a view: a region is asked about on every scroll, and
 * a view evaluated whole per request would make that cost grow with the graph.
 *
 * <p>Two arms deliberately return rows no renderer will read. The bindings are asked for every type a
 * member site names, and the backings for every member site's type, because narrowing either would
 * mean an arm asserting a precedence its reader owns: whether a binding or a class scopes a name is
 * the decision {@link TypeMemberScope#resolve} makes after every arm has returned. The cost is rows
 * in a payload rather than a round trip.
 */
final class InlayFacts {

    private InlayFacts() {}

    /** A field coordinate, which is what the member-site arms are keyed on. */
    record FieldCoord(String typeName, String fieldName) {}

    /**
     * What the walk of a visible region asks about it. Collected before any read, so the whole
     * region's questions are known before the first of them is answered, and a set throughout so a
     * type named by five declarations is asked about once.
     */
    static final class Questions {

        private final Set<String> declaredTypeNames = new LinkedHashSet<>();
        private final Set<String> backingTypeNames = new LinkedHashSet<>();
        private final Set<String> boundTableTypeNames = new LinkedHashSet<>();
        private final Set<String> memberTypeNames = new LinkedHashSet<>();
        private final Set<FieldCoord> memberSites = new LinkedHashSet<>();

        /** A visible declaration of any kind, which the label and round-trip arms are keyed on. */
        void declaration(String typeName) {
            declaredTypeNames.add(typeName);
        }

        /** A visible type declaration, whose label is what its fields are read from. */
        void typeDeclaration(String typeName) {
            declaredTypeNames.add(typeName);
            backingTypeNames.add(typeName);
        }

        /**
         * A site where a {@code @table} overlay may render: a present directive that omitted the name,
         * or a type carrying no {@code @table} at all. Both want the same certain binding.
         */
        void boundTableSite(String typeName) {
            boundTableTypeNames.add(typeName);
        }

        /**
         * A site where a {@code @field} overlay may render. A member name resolves against the column
         * the field reads first, which the type-keyed column arm answers whether or not the field has
         * a path, and against the type's scope second, which is the type's bindings, its backing class
         * and the tables that class is a record of, so asking about the site is asking about all of
         * them.
         */
        void memberSite(String typeName, String fieldName) {
            memberSites.add(new FieldCoord(typeName, fieldName));
            declaredTypeNames.add(typeName);
            memberTypeNames.add(typeName);
            backingTypeNames.add(typeName);
            boundTableTypeNames.add(typeName);
        }

        boolean isEmpty() {
            return declaredTypeNames.isEmpty() && backingTypeNames.isEmpty()
                && boundTableTypeNames.isEmpty() && memberSites.isEmpty();
        }
    }

    // ===== The rows the arms return =====

    /** A table a type's fields are read from; several rows are a type reached from several tables. */
    record SourceTableRow(String typeName, String tableName) {}

    /** A class a type's fields are read from; several rows are producers returning different classes. */
    record SourceClassRow(String typeName, String className) {}

    /** The column a scalar field reads, on the table holding it. */
    record TargetColumnRow(String typeName, String fieldName, String tableName, String columnName) {}

    /** A method a code reference written at a field resolves to. */
    record MethodRow(String typeName, String fieldName, String className, String methodName) {}

    /** A table a field's statement lands on. */
    record TargetTableRow(String typeName, String fieldName, String tableName) {}

    /** One field below a root whose fetcher runs a statement of its own. */
    record ProducerRow(String typeName, String fieldName) {}

    /** One candidate class standing for a type, from either of the two backing populations. */
    record BackingRow(String typeName, String className) {}

    /**
     * The one table a type's {@code @table} resolves to; a spelling two tables answer to binds none,
     * its defect saying so.
     */
    record BoundTableRow(
        String typeName, String tableSourceName, String tableSchema, String tableName
    ) {}

    /** A candidate backing class read back as the table whose rows jOOQ binds to it. */
    record RedirectRow(
        String typeName, String className,
        String tableSourceName, String tableSchema, String tableName
    ) {}

    /** One member slot a backing class offers, keyed by class because a slot is a fact about one. */
    record SlotRow(String className, String slotName) {}

    /** Every question the region asked, answered. */
    record Answers(
        List<SourceTableRow> sourceTables,
        List<SourceClassRow> sourceClasses,
        List<TargetColumnRow> targetColumns,
        List<MethodRow> methods,
        List<TargetTableRow> targetTables,
        List<ProducerRow> producers,
        List<BackingRow> backingSeeds,
        List<BackingRow> backingReached,
        List<BoundTableRow> boundTables,
        List<RedirectRow> redirects,
        List<SlotRow> slots
    ) {

        /**
         * What a type is read from, as one word: the table whose rows its fields read, else the simple
         * name of the class whose instances they read, and nothing where they read several or none.
         */
        Optional<String> typeLabel(String typeName) {
            var tables = sourceTables.stream().filter(row -> row.typeName().equals(typeName))
                .map(SourceTableRow::tableName).distinct().toList();
            if (tables.size() == 1) return Optional.of(tables.getFirst());
            if (!tables.isEmpty()) return Optional.empty();
            var classes = sourceClasses.stream().filter(row -> row.typeName().equals(typeName))
                .map(SourceClassRow::className).distinct().toList();
            // The store keeps the binary name; an author writes a nested class Outer.Inner.
            return classes.size() == 1
                ? Optional.of(simpleName(classes.getFirst()).replace('$', '.'))
                : Optional.empty();
        }

        /**
         * What a field reads, as one phrase: the column, else the method it calls, else the table its
         * statement lands on. Several columns, one per table the read departs from, are listed.
         */
        Optional<String> fieldLabel(String typeName, String fieldName) {
            var columns = targetColumns.stream()
                .filter(row -> row.typeName().equals(typeName) && row.fieldName().equals(fieldName))
                .map(row -> row.tableName() + "." + row.columnName()).toList();
            if (!columns.isEmpty()) return Optional.of(String.join(", ", columns));
            var called = methods.stream()
                .filter(row -> row.typeName().equals(typeName) && row.fieldName().equals(fieldName))
                .map(row -> simpleName(row.className()) + "." + row.methodName()).distinct().toList();
            if (!called.isEmpty()) return Optional.of(String.join(", ", called));
            var landed = targetTables.stream()
                .filter(row -> row.typeName().equals(typeName) && row.fieldName().equals(fieldName))
                .map(TargetTableRow::tableName).distinct().toList();
            if (!landed.isEmpty()) return Optional.of("\u2192 " + String.join(", ", landed));
            return Optional.empty();
        }

        /**
         * Whether the field runs a statement of its own, which is a round trip worth marking. A root
         * field is no producer here: every one of its siblings is one too, so a marker on each would
         * say nothing.
         */
        boolean marksSeparateFetch(String typeName, String fieldName) {
            return producers.stream()
                .anyMatch(row -> row.typeName().equals(typeName) && row.fieldName().equals(fieldName));
        }

        /** The class standing for a type, by the grounding rule the backing reader owns. */
        Optional<String> backingClass(String typeName) {
            return TypeBackingClass.resolve(
                classNamesOf(backingSeeds, typeName), classNamesOf(backingReached, typeName));
        }

        /** The one table a type is bound to, absent where its {@code @table} resolved to none. */
        Optional<CatalogTable> certainBoundTable(String typeName) {
            return boundTables.stream()
                .filter(row -> row.typeName().equals(typeName))
                .findFirst()
                .map(row -> new CatalogTable(
                    row.tableSourceName(), row.tableSchema(), row.tableName()));
        }

        /**
         * The member a field's own name reaches, spelled as an author would write it into
         * {@code @field(name:)}. Over rows already in hand: the column the field reads, on the table
         * its read departs from or the one its path arrives at, then the type's scope, which answers
         * only where that scope is a class's.
         */
        Optional<String> memberName(String typeName, String fieldName) {
            var column = targetColumns.stream()
                .filter(row -> row.typeName().equals(typeName) && row.fieldName().equals(fieldName))
                .map(TargetColumnRow::columnName)
                .distinct()
                .toList();
            if (column.size() == 1) return Optional.of(column.getFirst());
            var scope = TypeMemberScope.resolve(
                boundTablesOf(typeName),
                () -> backingClass(typeName),
                className -> redirectTablesOf(typeName, className)).orElse(null);
            if (!(scope instanceof TypeMemberScope.Scope.Members members)) return Optional.empty();
            // Exact spelling, never case-insensitive, which is the slot relation's own rule: a member
            // name is a Java identifier the author is naming rather than a coordinate resolved for them.
            return slots.stream()
                .filter(row -> row.className().equals(members.className())
                    && row.slotName().equals(fieldName))
                .findFirst()
                .map(SlotRow::slotName);
        }

        private List<CatalogTable> boundTablesOf(String typeName) {
            return boundTables.stream()
                .filter(row -> row.typeName().equals(typeName))
                .map(row -> new CatalogTable(
                    row.tableSourceName(), row.tableSchema(), row.tableName()))
                .distinct()
                .toList();
        }

        private List<CatalogTable> redirectTablesOf(String typeName, String className) {
            return redirects.stream()
                .filter(row -> row.typeName().equals(typeName) && row.className().equals(className))
                .map(row -> new CatalogTable(
                    row.tableSourceName(), row.tableSchema(), row.tableName()))
                .distinct()
                .toList();
        }

        private static List<String> classNamesOf(List<BackingRow> rows, String typeName) {
            return rows.stream()
                .filter(row -> row.typeName().equals(typeName))
                .map(BackingRow::className)
                .distinct()
                .toList();
        }
    }

    /**
     * What a session with no store answers, which is that every relation is empty. Not a statement,
     * and deliberately the same value an empty question set produces: an overlay with nothing to
     * render is silent, and that is one policy rather than a branch per renderer.
     */
    static Answers none() {
        return new Answers(List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of(), List.of(), List.of(), List.of(), List.of());
    }

    /** Every question the region asked, answered in one statement. */
    static Answers of(StoreHandle store, Questions questions) {
        if (questions.isEmpty()) return none();
        String graph = store.graphName();
        return store.dsl()
            .select(
                sourceTableArm(store, questions.declaredTypeNames),
                sourceClassArm(store, questions.declaredTypeNames),
                targetColumnArm(store, questions.declaredTypeNames),
                methodArm(store, questions.declaredTypeNames),
                targetTableArm(store, questions.declaredTypeNames),
                multiset(selectDistinct(GRAPHITRON_PRODUCER.TYPE_NAME, GRAPHITRON_PRODUCER.FIELD_NAME)
                    .from(GRAPHITRON_PRODUCER)
                    .where(GRAPHITRON_PRODUCER.GRAPH_NAME.eq(graph))
                    .and(GRAPHITRON_PRODUCER.TYPE_NAME.in(questions.declaredTypeNames))
                    .andNotExists(selectOne().from(GRAPHQL_ROOT_OPERATION)
                        .where(GRAPHQL_ROOT_OPERATION.GRAPH_NAME.eq(GRAPHITRON_PRODUCER.GRAPH_NAME))
                        .and(GRAPHQL_ROOT_OPERATION.TYPE_NAME.eq(GRAPHITRON_PRODUCER.TYPE_NAME)))
                    .orderBy(GRAPHITRON_PRODUCER.TYPE_NAME, GRAPHITRON_PRODUCER.FIELD_NAME))
                    .convertFrom(rows -> rows.map(Records.mapping(ProducerRow::new))),
                backingArm(store, questions.backingTypeNames, TypeBackingClass.GROUNDED),
                backingArm(store, questions.backingTypeNames, TypeBackingClass.REACHED),
                boundTableArm(store, questions.boundTableTypeNames),
                redirectArm(store, questions.memberTypeNames),
                slotArm(store, questions.memberTypeNames))
            .fetchOne(Records.mapping(Answers::new));
    }

    /**
     * One backing population, either of the two the grounding rule chooses between, as
     * {@link TypeBackingClass#GROUNDED} or {@link TypeBackingClass#REACHED} names it. Both are rows of
     * one relation, which is why this is one method called twice: what separates them is which rows
     * count, and that is the parameter.
     */
    private static Field<List<BackingRow>> backingArm(
        StoreHandle store, Collection<String> typeNames, Condition population
    ) {
        return multiset(selectDistinct(GRAPHITRON_TYPE_BACKING.TYPE_NAME, GRAPHITRON_TYPE_BACKING.CLASS_NAME)
            .from(GRAPHITRON_TYPE_BACKING)
            .where(GRAPHITRON_TYPE_BACKING.GRAPH_NAME.eq(store.graphName()))
            .and(GRAPHITRON_TYPE_BACKING.TYPE_NAME.in(typeNames))
            .and(population)
            .orderBy(GRAPHITRON_TYPE_BACKING.TYPE_NAME, GRAPHITRON_TYPE_BACKING.CLASS_NAME))
            .convertFrom(rows -> rows.map(Records.mapping(BackingRow::new)));
    }

    /** The table each of the region's types is bound to, for the overlay and the member scope alike. */
    private static Field<List<BoundTableRow>> boundTableArm(
        StoreHandle store, Collection<String> typeNames
    ) {
        var b = GRAPHITRON_TABLETYPE;
        return multiset(selectDistinct(b.TYPE_NAME,
                b.TABLE_SOURCE_NAME, b.TABLE_SCHEMA, b.TABLE_NAME)
            .from(b)
            .where(b.GRAPH_NAME.eq(store.graphName()))
            .and(b.TYPE_NAME.in(typeNames))
            .orderBy(b.TYPE_NAME, b.TABLE_SCHEMA, b.TABLE_NAME))
            .convertFrom(rows -> rows.map(Records.mapping(BoundTableRow::new)));
    }

    /**
     * A candidate backing class read back as the table whose rows jOOQ binds to it, which is the join
     * {@code CatalogTables.ofRecordClass} performs, composed here rather than run per class. A type
     * whose own {@code @table} answers is in here too, its binding reaching a record class on the
     * backing relation's table arm; the rows are redundant for it, and the scope rule takes the
     * binding first regardless.
     */
    private static Field<List<RedirectRow>> redirectArm(
        StoreHandle store, Collection<String> typeNames
    ) {
        return multiset(selectDistinct(GRAPHITRON_TYPE_BACKING.TYPE_NAME, GRAPHITRON_TYPE_BACKING.CLASS_NAME,
                SQL_TABLE.SOURCE_NAME, SQL_TABLE.TABLE_SCHEMA, SQL_TABLE.TABLE_NAME)
            .from(GRAPHITRON_TYPE_BACKING)
            .join(SQL_TABLE).on(SQL_TABLE.RECORD_CLASS_FQN.eq(GRAPHITRON_TYPE_BACKING.CLASS_NAME))
            .where(GRAPHITRON_TYPE_BACKING.GRAPH_NAME.eq(store.graphName()))
            .and(GRAPHITRON_TYPE_BACKING.TYPE_NAME.in(typeNames))
            .and(store.reads(SQL_TABLE.SOURCE_NAME))
            .orderBy(GRAPHITRON_TYPE_BACKING.TYPE_NAME, SQL_TABLE.TABLE_SCHEMA, SQL_TABLE.TABLE_NAME))
            .convertFrom(rows -> rows.map(Records.mapping(RedirectRow::new)));
    }

    /**
     * The slots every candidate backing class of the region's member-site types offers, keyed by class
     * rather than by type: which class a type resolves to is the grounding rule's answer, applied after
     * this arm has returned, and a slot is a fact about a class either way.
     */
    private static Field<List<SlotRow>> slotArm(StoreHandle store, Collection<String> typeNames) {
        return multiset(selectDistinct(CODE_READ_SLOT.CLASS_NAME, CODE_READ_SLOT.SLOT_NAME)
            .from(CODE_READ_SLOT)
            .join(GRAPHITRON_TYPE_BACKING)
            .on(GRAPHITRON_TYPE_BACKING.CLASS_NAME.eq(CODE_READ_SLOT.CLASS_NAME))
            .where(store.resolves(CODE_READ_SLOT.SOURCE_NAME, CODE_READ_SLOT.CLASS_NAME))
            .and(GRAPHITRON_TYPE_BACKING.GRAPH_NAME.eq(store.graphName()))
            .and(GRAPHITRON_TYPE_BACKING.TYPE_NAME.in(typeNames))
            .orderBy(CODE_READ_SLOT.CLASS_NAME, CODE_READ_SLOT.SLOT_NAME))
            .convertFrom(rows -> rows.map(Records.mapping(SlotRow::new)));
    }

    /**
     * The tables the region's types' fields are read from, over every occurrence of each. A source an
     * occurrence's own producer claims, a child's own service record or a root's routine, is what that
     * field produces and not what its type is read from.
     */
    private static Field<List<SourceTableRow>> sourceTableArm(StoreHandle store, Collection<String> typeNames) {
        var f = GRAPHITRON_FIELD;
        var o = GRAPHITRON_OCCURRENCE;
        var s = GRAPHITRON_OCCURRENCE_SOURCE;
        var t = GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
        return multiset(selectDistinct(f.TYPE_NAME, t.TABLE_NAME).from(f)
            .join(o).on(o.GRAPH_NAME.eq(f.GRAPH_NAME), o.ELEMENT_COORDINATE.eq(f.COORDINATE), o.KIND.eq("FIELD"))
            .join(s).on(s.GRAPH_NAME.eq(o.GRAPH_NAME), s.COORDINATE.eq(o.COORDINATE),
                s.RULE.notIn("ownServiceRecord", "rootRoutine"))
            .join(t).on(t.GRAPH_NAME.eq(s.GRAPH_NAME), t.COORDINATE.eq(s.COORDINATE))
            .where(f.GRAPH_NAME.eq(store.graphName()), f.TYPE_NAME.in(typeNames))
            .orderBy(f.TYPE_NAME, t.TABLE_NAME))
            .convertFrom(rows -> rows.map(Records.mapping(SourceTableRow::new)));
    }

    /** The classes the region's types' fields are read from, over every occurrence of each. */
    private static Field<List<SourceClassRow>> sourceClassArm(StoreHandle store, Collection<String> typeNames) {
        var f = GRAPHITRON_FIELD;
        var o = GRAPHITRON_OCCURRENCE;
        var c = GRAPHITRON_OCCURRENCE_SOURCE_OBJECT;
        return multiset(selectDistinct(f.TYPE_NAME, c.CLASS_NAME).from(f)
            .join(o).on(o.GRAPH_NAME.eq(f.GRAPH_NAME), o.ELEMENT_COORDINATE.eq(f.COORDINATE), o.KIND.eq("FIELD"))
            .join(c).on(c.GRAPH_NAME.eq(o.GRAPH_NAME), c.COORDINATE.eq(o.COORDINATE))
            .where(f.GRAPH_NAME.eq(store.graphName()), f.TYPE_NAME.in(typeNames))
            .orderBy(f.TYPE_NAME, c.CLASS_NAME))
            .convertFrom(rows -> rows.map(Records.mapping(SourceClassRow::new)));
    }

    /** The columns the region's scalar fields read, on the tables holding them. */
    private static Field<List<TargetColumnRow>> targetColumnArm(StoreHandle store, Collection<String> typeNames) {
        // Each field's column at each of its occurrences, read through the field it is an occurrence of.
        var f = GRAPHITRON_FIELD;
        var o = GRAPHITRON_OCCURRENCE;
        var c = GRAPHITRON_OCCURRENCE_COLUMN;
        return multiset(selectDistinct(f.TYPE_NAME, f.FIELD_NAME, c.TABLE_NAME, c.COLUMN_NAME).from(f)
            .join(o).on(o.GRAPH_NAME.eq(f.GRAPH_NAME), o.ELEMENT_COORDINATE.eq(f.COORDINATE), o.KIND.eq("FIELD"))
            .join(c).on(c.GRAPH_NAME.eq(o.GRAPH_NAME), c.COORDINATE.eq(o.COORDINATE))
            .where(f.GRAPH_NAME.eq(store.graphName()), f.TYPE_NAME.in(typeNames))
            .orderBy(f.TYPE_NAME, f.FIELD_NAME, c.TABLE_NAME))
            .convertFrom(rows -> rows.map(Records.mapping(TargetColumnRow::new)));
    }

    /**
     * The methods the code references written at the region's fields resolve to: the references on
     * each application itself, named by it.
     */
    private static Field<List<MethodRow>> methodArm(StoreHandle store, Collection<String> typeNames) {
        var f = GRAPHITRON_FIELD;
        var d = GRAPHITRON_DIRECTIVE_APPLICATION;
        var r = GRAPHITRON_CODE_REFERENCE;
        var rs = GRAPHITRON_CODE_REFERENCE_RESOLUTION;
        return multiset(selectDistinct(f.TYPE_NAME, f.FIELD_NAME, rs.CLASS_NAME, rs.METHOD_NAME).from(f)
            .join(d).on(d.GRAPH_NAME.eq(f.GRAPH_NAME), d.COORDINATE.eq(f.COORDINATE), d.ORIGIN.eq("AUTHORED"))
            .join(r).on(r.GRAPH_NAME.eq(d.GRAPH_NAME), r.COORDINATE.eq(d.COORDINATE),
                r.DIRECTIVE_NAME.eq(d.DIRECTIVE_NAME), r.ORDINAL.eq(d.ORDINAL), r.KIND.eq("ROOT"))
            .join(rs).on(rs.GRAPH_NAME.eq(r.GRAPH_NAME), rs.COORDINATE.eq(r.COORDINATE),
                rs.DIRECTIVE_NAME.eq(r.DIRECTIVE_NAME), rs.ORDINAL.eq(r.ORDINAL), rs.OWNER.eq(r.OWNER))
            .where(f.GRAPH_NAME.eq(store.graphName()), f.TYPE_NAME.in(typeNames))
            .orderBy(f.TYPE_NAME, f.FIELD_NAME, rs.CLASS_NAME, rs.METHOD_NAME))
            .convertFrom(rows -> rows.map(Records.mapping(MethodRow::new)));
    }

    /**
     * The tables the region's fields' statements land on: where each occurrence lands for each object
     * type it reaches, its join path's table where one was walked and the need's own landing
     * otherwise; and for a root, where its producer lifts its records.
     */
    private static Field<List<TargetTableRow>> targetTableArm(StoreHandle store, Collection<String> typeNames) {
        var f = GRAPHITRON_FIELD;
        var o = GRAPHITRON_OCCURRENCE;
        var n = GRAPHITRON_PATH_NEED_TABLE;
        var jp = GRAPHITRON_JOIN_PATH;
        var t = GRAPHITRON_TYPE;
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var r = GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
        var ft = GRAPHITRON_FIELD_TARGET;
        var xf = GRAPHITRON_FIELD.as("target_field");
        var xo = GRAPHITRON_OCCURRENCE.as("target_occurrence");
        var xs = GRAPHITRON_OCCURRENCE_SOURCE.as("target_source");
        var xt = GRAPHITRON_OCCURRENCE_SOURCE_TABLE.as("target_source_table");
        var um = GRAPHQL_UNION_MEMBER;
        var ii = GRAPHQL_IMPLEMENTS_INTERFACE;
        var mt = GRAPHITRON_TABLETYPE.as("member_table");
        var ct = GRAPHITRON_TABLETYPE.as("container_table");
        Field<String> landed = coalesce(jp.TARGET_TABLE, n.LANDING_TABLE);
        return multiset(selectDistinct(f.TYPE_NAME, f.FIELD_NAME, landed).from(f)
            .join(o).on(o.GRAPH_NAME.eq(f.GRAPH_NAME), o.ELEMENT_COORDINATE.eq(f.COORDINATE), o.KIND.eq("FIELD"))
            .join(n).on(n.GRAPH_NAME.eq(o.GRAPH_NAME), n.COORDINATE.eq(o.COORDINATE))
            .leftJoin(jp).on(jp.GRAPH_NAME.eq(n.GRAPH_NAME), jp.COORDINATE.eq(n.COORDINATE),
                jp.TARGET_TYPE.eq(n.TARGET_TYPE))
            .join(t).on(t.GRAPH_NAME.eq(n.GRAPH_NAME), t.TYPE_NAME.eq(n.TARGET_TYPE), t.KIND.notIn("SCALAR", "ENUM"))
            .where(f.GRAPH_NAME.eq(store.graphName()), f.TYPE_NAME.in(typeNames), landed.isNotNull())
            .union(selectDistinct(f.TYPE_NAME, f.FIELD_NAME, r.TABLE_NAME).from(f)
                .join(o).on(o.GRAPH_NAME.eq(f.GRAPH_NAME), o.ELEMENT_COORDINATE.eq(f.COORDINATE), o.KIND.eq("FIELD"))
                .join(p).on(p.GRAPH_NAME.eq(o.GRAPH_NAME), p.COORDINATE.eq(o.COORDINATE), p.START.eq("ROOT"))
                .join(r).on(r.GRAPH_NAME.eq(p.GRAPH_NAME), r.COORDINATE.eq(p.COORDINATE), r.TABLE_NAME.isNotNull())
                .where(f.GRAPH_NAME.eq(store.graphName()), f.TYPE_NAME.in(typeNames)))
            // A root producing a connection or records of no one table: the tables its target's fields
            // are read from, at the occurrences below this one or, for a target starting chains of its
            // own, at depth 0. A source a field's own producer claims is what that field produces.
            .union(selectDistinct(f.TYPE_NAME, f.FIELD_NAME, xt.TABLE_NAME).from(f)
                .join(o).on(o.GRAPH_NAME.eq(f.GRAPH_NAME), o.ELEMENT_COORDINATE.eq(f.COORDINATE), o.KIND.eq("FIELD"))
                .join(p).on(p.GRAPH_NAME.eq(o.GRAPH_NAME), p.COORDINATE.eq(o.COORDINATE), p.START.eq("ROOT"))
                .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME), ft.FIELD_NAME.eq(f.FIELD_NAME))
                .join(xf).on(xf.GRAPH_NAME.eq(ft.GRAPH_NAME), xf.TYPE_NAME.eq(ft.TARGET_TYPE_NAME))
                .join(xo).on(xo.GRAPH_NAME.eq(xf.GRAPH_NAME), xo.ELEMENT_COORDINATE.eq(xf.COORDINATE),
                    xo.KIND.eq("FIELD"), xo.DEPTH.eq(0).or(xo.COORDINATE.startsWith(o.COORDINATE.concat("."))))
                .join(xs).on(xs.GRAPH_NAME.eq(xo.GRAPH_NAME), xs.COORDINATE.eq(xo.COORDINATE),
                    xs.RULE.notIn("ownServiceRecord", "rootRoutine"))
                .join(xt).on(xt.GRAPH_NAME.eq(xs.GRAPH_NAME), xt.COORDINATE.eq(xs.COORDINATE))
                .where(f.GRAPH_NAME.eq(store.graphName()), f.TYPE_NAME.in(typeNames)))
            // A root returning a union or an interface that binds no table: each member that binds one.
            .union(selectDistinct(f.TYPE_NAME, f.FIELD_NAME, mt.TABLE_NAME).from(f)
                .join(o).on(o.GRAPH_NAME.eq(f.GRAPH_NAME), o.ELEMENT_COORDINATE.eq(f.COORDINATE), o.KIND.eq("FIELD"))
                .join(p).on(p.GRAPH_NAME.eq(o.GRAPH_NAME), p.COORDINATE.eq(o.COORDINATE), p.START.eq("ROOT"))
                .join(r).on(r.GRAPH_NAME.eq(p.GRAPH_NAME), r.COORDINATE.eq(p.COORDINATE), r.TABLE_NAME.isNull())
                .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME), ft.FIELD_NAME.eq(f.FIELD_NAME))
                .join(mt).on(mt.GRAPH_NAME.eq(ft.GRAPH_NAME),
                    exists(selectOne().from(um).where(um.GRAPH_NAME.eq(mt.GRAPH_NAME),
                            um.UNION_NAME.eq(ft.TARGET_TYPE_NAME), um.MEMBER_TYPE_NAME.eq(mt.TYPE_NAME)))
                        .or(exists(selectOne().from(ii).where(ii.GRAPH_NAME.eq(mt.GRAPH_NAME),
                            ii.INTERFACE_NAME.eq(ft.TARGET_TYPE_NAME), ii.TYPE_NAME.eq(mt.TYPE_NAME)))))
                .where(f.GRAPH_NAME.eq(store.graphName()), f.TYPE_NAME.in(typeNames))
                .and(notExists(selectOne().from(ct).where(ct.GRAPH_NAME.eq(ft.GRAPH_NAME),
                    ct.TYPE_NAME.eq(ft.TARGET_TYPE_NAME))))))
            .convertFrom(rows -> rows.map(Records.mapping(TargetTableRow::new)).stream()
                .sorted(Comparator.comparing(TargetTableRow::typeName).thenComparing(TargetTableRow::fieldName)
                    .thenComparing(TargetTableRow::tableName))
                .toList());
    }

    private static String simpleName(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }

    /** A disjunction over whole coordinates, which is what keys the arm a site's own match comes from. */
    private static Condition coordinateIn(
        TableField<?, String> typeColumn, TableField<?, String> fieldColumn,
        Collection<FieldCoord> sites
    ) {
        Condition any = falseCondition();
        for (var site : sites) {
            any = any.or(typeColumn.eq(site.typeName()).and(fieldColumn.eq(site.fieldName())));
        }
        return any;
    }
}
