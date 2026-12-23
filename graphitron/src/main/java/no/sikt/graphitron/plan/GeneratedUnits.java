package no.sikt.graphitron.plan;

import no.sikt.graphitron.command.UnitMethodRef;
import no.sikt.graphitron.command.UnitRef;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.schema.ZeroRowsMatchedExceptionClassGenerator;

import java.nio.file.Path;

/**
 * The plan's naming vocabulary: single source of truth for the names of graphitron's generated
 * compilation units, given the consumer's {@code outputPackage}. Every naming scheme here mirrors
 * what the generators actually emit; the incremental harness ({@code IncrementalCompileHarnessTest})
 * pins the compile graph's nodes, minted here, against the real emitted unit set, so a scheme drift
 * is a test failure, not a silent graph gap.
 *
 * <p>The scheme methods mint {@link UnitRef}s, and are meant to be the only minting site (the
 * import-direction guard pins this), so a command naming a unit outside these schemes is
 * unrepresentable in practice rather than merely discouraged.
 *
 * <p>An FQCN maps deterministically to the {@code .java} path the writer lands it at
 * ({@link #toRelativeJavaPath}); the incremental compile engine uses that to bridge the writer's
 * {@code Set<Path>} delta and the compile graph's node space.
 */
public final class GeneratedUnits {

    // Sub-packages the generators emit into (mirrors GraphQLRewriteGenerator.OWNED_SUBPACKAGES).
    public static final String SUB_UTIL = "util";
    public static final String SUB_SCHEMA = "schema";
    public static final String SUB_TYPES = no.sikt.graphitron.emit.ProjectionEmitter.PACKAGE;
    public static final String SUB_CONDITIONS = "conditions";
    public static final String SUB_FETCHERS = "fetchers";
    public static final String SUB_INPUTS = "inputs";
    public static final String SUB_ORDERS = no.sikt.graphitron.emit.OrderMethodEmitter.PACKAGE;

    public static final String FETCHERS_SUFFIX = "Fetchers";
    public static final String CONDITIONS_SUFFIX = "Conditions";
    public static final String SCHEMA_SHAPE_SUFFIX = "Type";

    private final String outputPackage;

    public GeneratedUnits(String outputPackage) {
        this.outputPackage = outputPackage;
    }

    /** {@code <pkg>.fetchers.<Type>Fetchers} — the per-type data-fetcher class. */
    public UnitRef fetchers(String typeName) {
        return unit(SUB_FETCHERS, typeName + FETCHERS_SUFFIX);
    }

    /** {@code <pkg>.types.<Type>} — the per-type jOOQ projection class (TableType / NodeType only). */
    public UnitRef typeClass(String typeName) {
        return unit(SUB_TYPES, typeName);
    }

    /**
     * {@code <pkg>.types.<Anchor><Nested>} — a nesting type's projection unit under one
     * table-backed anchor. The anchor prefix is what disambiguates one nesting type shared
     * across anchors with different tables, and the anchor (not the immediate parent) because
     * nesting is a pass-through: every nesting descendant reads the anchor's row, and at depth
     * two and beyond only the anchor disambiguates. The concatenated name can collide with an
     * authored type's unit or another prefixed pair's; the plan rejects any duplicate
     * projection-unit address at produce time (see the projection producer's address census).
     */
    public UnitRef nestingUnit(String anchorTypeName, String nestedTypeName) {
        return unit(SUB_TYPES, anchorTypeName + nestedTypeName);
    }

    /**
     * {@code <pkg>.types.<Parent><FieldName>} — a {@code @pivot} coordinate's projection unit,
     * field name upper-camelled. Keyed by coordinate rather than by projection type because the
     * pivot spec is coordinate-grain (two coordinates can pivot into the same projection type
     * over different attribute tables); subject to the same duplicate-address rejection as
     * {@link #nestingUnit}.
     */
    public UnitRef pivotUnit(String parentTypeName, String fieldName) {
        return unit(SUB_TYPES, parentTypeName + upperCamel(fieldName));
    }

    private static String upperCamel(String fieldName) {
        return Character.toUpperCase(fieldName.charAt(0)) + fieldName.substring(1);
    }

    /** {@code <pkg>.conditions.<Type>Conditions} — the per-parent generated-condition class. */
    public UnitRef conditions(String parentTypeName) {
        return unit(SUB_CONDITIONS, parentTypeName + CONDITIONS_SUFFIX);
    }

    /**
     * {@code <Parent>Conditions#<field>Condition}: a coordinate's glue method, the fold every
     * WHERE consumer calls. One formula for both ends: the producer mints the ref onto the
     * condition row, and the not-yet-migrated call sites derive the same ref here instead of
     * recomputing the class or method name locally.
     */
    public UnitMethodRef conditionMethod(String parentTypeName, String fieldName) {
        return new UnitMethodRef(conditions(parentTypeName), fieldName + "Condition");
    }

    /** {@code <field>FacetBaseCondition}: the faceted carrier's filter-minus-every-facet fragment. */
    public UnitMethodRef facetBaseConditionMethod(String parentTypeName, String fieldName) {
        return new UnitMethodRef(conditions(parentTypeName), fieldName + "FacetBaseCondition");
    }

    /** {@code <field>Facet_<inputField>Condition}: one facet's own predicate alone. */
    public UnitMethodRef facetConditionMethod(String parentTypeName, String fieldName, String facetInputFieldName) {
        return new UnitMethodRef(conditions(parentTypeName), fieldName + "Facet_" + facetInputFieldName + "Condition");
    }

    /**
     * {@code <field>Participant_<Type>Condition}: a polymorphic root coordinate's per-participant
     * glue method; participant rows on one coordinate disambiguate by minted name, mirroring the
     * facet-fragment scheme.
     */
    public UnitMethodRef participantConditionMethod(String parentTypeName, String fieldName, String participantTypeName) {
        return new UnitMethodRef(conditions(parentTypeName), fieldName + "Participant_" + participantTypeName + "Condition");
    }

    /**
     * {@code <Parent>Fetchers#rows<Field>}: a root coordinate's launcher method, the named unit
     * owning the coordinate's whole query composition (the root {@code rows<X>}-equivalent).
     * Hosted on the coordinate's fetchers class; the thin fetcher entry point calls it with the
     * resolved {@code DSLContext}. One formula for both ends: the launcher producer mints the
     * ref onto the row, and the fetcher generator reads the same ref off the relation.
     */
    public UnitMethodRef launcherMethod(String parentTypeName, String fieldName) {
        return new UnitMethodRef(fetchers(parentTypeName), "rows" + upperCamel(fieldName));
    }

    /**
     * {@code <Parent>Fetchers#<field>}: a coordinate's fetcher entry point, the method
     * graphql-java's wiring registers for the field. The emitted name is the field's own, which
     * is why this scheme upper-camels nothing; it is a scheme rather than a bare concatenation so
     * a row naming its own entry point and the census that rejects two rows minting one method
     * read the same formula.
     */
    public UnitMethodRef fetcherEntryMethod(String parentTypeName, String fieldName) {
        return new UnitMethodRef(fetchers(parentTypeName), fieldName);
    }

    /** {@code <pkg>.schema.ErrorRouter} — the generated throw-disposition runtime. */
    public UnitRef errorRouter() {
        return unit(SUB_SCHEMA, "ErrorRouter");
    }

    /**
     * {@code <pkg>.schema.GraphitronClientException}: the client-mistake exception generated code
     * throws. The run writes the class at this address, and the classifier recognises this same
     * name as a {@code GENERIC} {@code @error} handler target before the class has ever compiled.
     */
    public UnitRef clientException() {
        return unit(SUB_SCHEMA, GraphitronClientExceptionClassGenerator.CLASS_NAME);
    }

    /**
     * {@code <pkg>.schema.ZeroRowsMatchedException}: the exception a payload-returning bulk write
     * throws, after every row has run, when some input rows' keys matched nothing.
     */
    public UnitRef zeroRowsMatchedException() {
        return unit(SUB_SCHEMA, ZeroRowsMatchedExceptionClassGenerator.CLASS_NAME);
    }

    /**
     * {@code <pkg>.schema.Outcome}: the typed success-or-errors wrapper a fetcher on the
     * {@code Outcome} error transport returns.
     */
    public UnitRef outcome() {
        return unit(SUB_SCHEMA, "Outcome");
    }

    /** {@code <pkg>.schema.ErrorMappings}: the per-channel {@code ErrorRouter.Handlers} dispatch tables. */
    public UnitRef errorMappings() {
        return unit(SUB_SCHEMA, "ErrorMappings");
    }

    /**
     * The name of the {@code Handlers} constant on {@link #errorMappings()} that holds an outcome
     * type's dispatch table: {@code SCREAMING_SNAKE} of the outcome type's SDL name.
     */
    public static String mappingsConstant(String mintedFrom) {
        return screamingSnake(mintedFrom);
    }

    /**
     * {@code CamelCase} to {@code SCREAMING_SNAKE_CASE}: {@code FilmPayload} becomes
     * {@code FILM_PAYLOAD}. The one spelling of the fold, which the error-channel constant and
     * the per-{@code @error}-type holder constant both mint through; before it landed here the
     * same loop was written out at four sites, three of which could not see each other.
     */
    public static String screamingSnake(String s) {
        if (s == null || s.isEmpty()) return s;
        var sb = new StringBuilder(s.length() + 4);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (i > 0 && Character.isUpperCase(c) && !Character.isUpperCase(s.charAt(i - 1))) {
                sb.append('_');
            }
            sb.append(Character.toUpperCase(c));
        }
        return sb.toString();
    }

    /**
     * {@code <Parent>Fetchers#rows<Field>}: a batched child coordinate's launcher unit, the
     * DataLoader-backed rows method taking the batch keys. Same formula as the root launcher's
     * scheme and deliberately a separate method: the two populations join the relation from
     * different families, and the day one of them needs a different formula the fork happens
     * here, in the one minting locus.
     */
    public UnitMethodRef rowsMethod(String parentTypeName, String fieldName) {
        return new UnitMethodRef(fetchers(parentTypeName), "rows" + upperCamel(fieldName));
    }

    /**
     * {@code <Parent>Fetchers#rows<Field>}: a reentry companion, the named unit holding an entry
     * point's follow-up SELECT, keyed on the keys that entry point captured (a projected /
     * discriminated mutation's {@code RETURNING} columns, or a root {@code @service} return's
     * lifted primary keys). Same formula as {@link #rowsMethod} and deliberately a separate
     * method, per that scheme's own precedent: the population joins the relation from the
     * reentry families, and a future fork in the formula happens here, in the one minting locus.
     */
    public UnitMethodRef reentryRowsMethod(String parentTypeName, String fieldName) {
        return new UnitMethodRef(fetchers(parentTypeName), "rows" + upperCamel(fieldName));
    }

    /**
     * {@code <Parent>Fetchers#<field>OrderBy}: a coordinate's emitted ordering helper, present
     * exactly when the ordering rides a runtime {@code @orderBy} argument. Minted onto the
     * launcher row's {@code Ordering.Helper} arm; the helper itself is emitted by the fetcher
     * generator with the same formula.
     */
    public UnitMethodRef orderByHelperMethod(String parentTypeName, String fieldName) {
        return new UnitMethodRef(fetchers(parentTypeName), fieldName + "OrderBy");
    }

    /**
     * {@code <owner>#<field>SortKey<n>}: the emitted method a {@code path:} sort key of a
     * coordinate's order renders through, {@code n} being the entry's ordinal among the field's
     * sort keys. Hosted on the unit that renders the field's order (the parent's fetchers class,
     * or the projection unit for an inline child list), so its call is unqualified; the producers
     * mint the ref onto the command row and the hosts emit the method under this same name.
     */
    public UnitMethodRef sortKeyMethod(UnitRef owner, String fieldName, int ordinal) {
        return new UnitMethodRef(owner, fieldName + "SortKey" + ordinal);
    }

    /**
     * {@code <owner>#<field>InputRows}: a lookup coordinate's generated VALUES-rows helper,
     * hosted on the projection unit whose {@code $project} arm consumes it. One formula for both
     * ends: the projection producer mints the ref onto the lookup wrap, and the legacy hosts'
     * emitter consumes this ref's name, so both ends spell one name.
     */
    public UnitMethodRef inputRowsMethod(UnitRef owner, String fieldName) {
        return new UnitMethodRef(owner, fieldName + "InputRows");
    }

    /** {@code <pkg>.constructs.<Type>}: the record a {@code @construct} builds the type {@code typeName} of. */
    public UnitRef constructRecord(String typeName) {
        return unit(no.sikt.graphitron.emit.ProjectionEmitter.CONSTRUCTS, typeName);
    }

    /** {@code <pkg>.inputs.<Input>} — the per-input-type record class. */
    public UnitRef inputRecord(String inputTypeName) {
        return unit(SUB_INPUTS, inputTypeName);
    }

    /** {@code <pkg>.schema.<Name>Type} — the graphql-java schema-shape class (object/input/enum/etc). */
    public UnitRef schemaShape(String typeName) {
        return unit(SUB_SCHEMA, typeName + SCHEMA_SHAPE_SUFFIX);
    }

    /**
     * {@code <pkg>.util.SelectionOccurrences}: the generated scaffold that groups a selection into
     * the result-key map every {@code $project} takes.
     */
    public UnitRef selectionOccurrences() {
        return unit(SUB_UTIL, "SelectionOccurrences");
    }

    /**
     * {@code <pkg>.util.TableAliases}: the generated scaffold that names the tables a statement
     * reads inside correlated subqueries and bounds how deep one statement nests.
     */
    public UnitRef tableAliases() {
        return unit(SUB_UTIL, no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator.CLASS_NAME);
    }

    /**
     * {@code <pkg>.util.NestingCoordinates}: the generated per-schema nesting-coordinate set and
     * the runtime walk that composes a spliced field's result-key alias path from it.
     */
    public UnitRef nestingCoordinates() {
        return unit(SUB_UTIL, "NestingCoordinates");
    }

    /** {@code <pkg>.util.ConnectionHelper} — the generated pagination runtime. */
    public UnitRef connectionHelper() {
        return unit(SUB_UTIL, "ConnectionHelper");
    }

    /** {@code <pkg>.util.Facets}: the facets and facet value records of the faceted connections. */
    public UnitRef facets() {
        return unit(SUB_UTIL, "Facets");
    }

    /** {@code <pkg>.util.PageInfo}: the page info every connection shares. */
    public UnitRef pageInfo() {
        return unit(SUB_UTIL, "PageInfo");
    }

    /**
     * {@code <pkg>.util.Connections}: the connection and edge classes the connection producers
     * build, rendered from the store rather than planned.
     */
    public UnitRef connections() {
        return unit(SUB_UTIL, "Connections");
    }

    /** {@code <pkg>.schema.GeneratedScalars}: the store-rendered scalars Graphitron generates and their registration. */
    public UnitRef generatedScalars() {
        return unit(SUB_SCHEMA, no.sikt.graphitron.emit.GeneratedScalarEmitter.CLASS_NAME);
    }

    /** The store-rendered voucher fields' fetchers and their registration. */
    public UnitRef vouchers() {
        return unit(SUB_FETCHERS, no.sikt.graphitron.emit.VoucherIssueEmitter.CLASS_NAME);
    }

    /**
     * {@code <pkg>.orders.<schema>.<Table>Orders}: the unit holding the order methods of one table, at
     * the address {@link no.sikt.graphitron.emit.OrderMethodEmitter#className} gives it, the one name
     * its writer and every caller use.
     */
    public UnitRef orders(no.sikt.graphitron.model.jooq.TableRef table) {
        var name = no.sikt.graphitron.emit.OrderMethodEmitter.className(outputPackage, table);
        return new UnitRef(name.packageName(), name.simpleName());
    }

    /**
     * The same unit as {@link #orders(no.sikt.graphitron.model.jooq.TableRef)}, for the table whose
     * generated {@code Tables} class and table class are named.
     */
    public UnitRef orders(String constantsClassName, String tableClassName) {
        var name = no.sikt.graphitron.emit.OrderMethodEmitter.className(outputPackage,
            com.palantir.javapoet.ClassName.bestGuess(constantsClassName),
            com.palantir.javapoet.ClassName.bestGuess(tableClassName));
        return new UnitRef(name.packageName(), name.simpleName());
    }

    /** {@code <pkg>.util.Ordered}: the carriers an order method returns its sort fields in. */
    public UnitRef ordered() {
        return unit(SUB_UTIL, no.sikt.graphitron.emit.OrderedEmitter.CLASS_NAME);
    }

    /** {@code <pkg>.util.OrderByResult} — the ordering helpers' two-view result carrier. */
    public UnitRef orderByResult() {
        return unit(SUB_UTIL, "OrderByResult");
    }

    /**
     * {@code <pkg>.util.ColumnValues}: the decode-side column trip, which every node-id key slot,
     * federation {@code @key} value and tenant value passes through before it can be bound.
     */
    public UnitRef columnValues() {
        return unit(SUB_UTIL, "ColumnValues");
    }

    /** {@code <pkg>.schema.OwnedConnections} — the multi-tenant scatter/acquisition carrier. */
    public UnitRef ownedConnections() {
        return unit(SUB_SCHEMA, "OwnedConnections");
    }

    /** {@code <pkg>.fetchers.QueryNodeFetcher}: the node-lookup dispatch unit. */
    public UnitRef queryNodeFetcher() {
        return unit(SUB_FETCHERS, "QueryNodeFetcher");
    }

    /** A fixed-name singleton in the given sub-package (e.g. {@code util.NodeIdEncoder}). */
    public UnitRef singleton(String subPackage, String className) {
        return unit(subPackage, className);
    }

    /** A fixed-name unit in the root output package (the {@code Graphitron} facade). */
    public UnitRef rootUnit(String className) {
        return unit("", className);
    }

    private UnitRef unit(String subPackage, String className) {
        return new UnitRef(packageName(subPackage), className);
    }

    /** The package a sub-package's units land in; the empty sub-package is the root output package. */
    public String packageName(String subPackage) {
        return subPackage.isEmpty() ? outputPackage : outputPackage + "." + subPackage;
    }

    /** The FQCN a scheme produces, as a string; prefix probes pass an empty {@code className}. */
    public String fqcn(String subPackage, String className) {
        String pkg = packageName(subPackage);
        return pkg.isEmpty() ? className : pkg + "." + className;
    }

    /** Maps an FQCN to the {@code .java} path (relative to the generated-source root) it is written at. */
    public static Path toRelativeJavaPath(String fqcn) {
        String[] parts = fqcn.split("\\.");
        Path p = Path.of(parts[0] + (parts.length == 1 ? ".java" : ""));
        for (int i = 1; i < parts.length; i++) {
            p = p.resolve(parts[i] + (i == parts.length - 1 ? ".java" : ""));
        }
        return p;
    }
}
