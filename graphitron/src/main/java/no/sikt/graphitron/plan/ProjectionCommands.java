package no.sikt.graphitron.plan;

import no.sikt.graphitron.command.ReservedAliases;
import no.sikt.graphitron.command.UnitRef;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.model.AliasOwner;
import no.sikt.graphitron.rewrite.model.AliasScope;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.model.ResultKeyAliasedField;
import graphql.language.SourceLocation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * The validator's mirrors over the projection units' names and aliases: {@link #addressCollisions}
 * over the case-folded unit names a schema mints, and {@link #siblingProjectionConflicts} over the
 * result-key aliases two participants of one discriminated interface contribute to one fold.
 */
public final class ProjectionCommands {

    private ProjectionCommands() {}

    // ------------------------------------------------------------------------------------------
    // Address census
    // ------------------------------------------------------------------------------------------

    /**
     * The case-folded address census over the projection units: every projection-unit simple
     * name the schema mints (anchor type names, {@code <Anchor><Nested>} pairs,
     * {@code <Parent><Field>} pivot coordinates), grouped by {@link UnitRef#foldedStem()}, with the
     * groups that collide across <em>distinct origins</em> returned for rejection. Reuse of one
     * origin (the same pair reached through two fields) is not a collision.
     *
     * <p>The stem grain rather than {@link UnitRef#foldedAddress()} because this mirror runs over a
     * schema alone and has no output package to key an address on: it mints against a placeholder
     * package, so a folded address here would carry that placeholder into the key an author reads.
     */
    public static List<AddressCollision> addressCollisions(GraphitronSchema schema) {
        var units = new GeneratedUnits("");
        var origins = new LinkedHashMap<String, LinkedHashMap<String, SourceLocation>>();
        for (var typeName : schema.types().keySet().stream().sorted().toList()) {
            var type = schema.type(typeName);
            if (!(type instanceof GraphitronType.TableType || type instanceof GraphitronType.NodeType)) {
                continue;
            }
            record(origins, units.typeClass(typeName),
                "type '" + typeName + "'", type.location());
            walkAddresses(schema.fieldsOf(typeName), typeName, units, origins);
        }
        return origins.entrySet().stream()
            .filter(e -> e.getValue().size() > 1)
            .map(e -> new AddressCollision(
                byFoldedName(origins, e.getKey()),
                e.getValue().entrySet().stream()
                    .map(o -> new AddressOrigin(o.getKey(), o.getValue()))
                    .toList()))
            .toList();
    }

    private static String byFoldedName(
            LinkedHashMap<String, LinkedHashMap<String, SourceLocation>> origins, String foldedKey) {
        // Representative simple name for the message: recover it from the first origin
        // description being keyed under the folded name; the fold itself is the identity that
        // matters (case-insensitive filesystems).
        return foldedKey;
    }

    private static void walkAddresses(List<? extends GraphitronField> fields, String anchorTypeName,
            GeneratedUnits units, LinkedHashMap<String, LinkedHashMap<String, SourceLocation>> origins) {
        for (var f : fields) {
            switch (f) {
                case ChildField.NestingField nf -> {
                    record(origins, units.nestingUnit(anchorTypeName, nf.returnType().returnTypeName()),
                        "nesting type '" + nf.returnType().returnTypeName() + "' under anchor '"
                            + anchorTypeName + "'", nf.location());
                    walkAddresses(nf.nestedFields(), anchorTypeName, units, origins);
                }
                case ChildField.PivotSpecField pf ->
                    record(origins, units.pivotUnit(pf.parentTypeName(), pf.name()),
                        "@pivot coordinate '" + pf.parentTypeName() + "." + pf.name() + "'", pf.location());
                default -> { }
            }
        }
    }

    private static void record(LinkedHashMap<String, LinkedHashMap<String, SourceLocation>> origins,
            UnitRef unit, String origin, SourceLocation location) {
        origins.computeIfAbsent(unit.foldedStem(), k -> new LinkedHashMap<>())
            .putIfAbsent(origin, location);
    }

    /** One case-folded projection-unit address minted from more than one distinct origin. */
    public record AddressCollision(String foldedSimpleName, List<AddressOrigin> origins) {}

    /** One origin of a colliding address: what minted it, and where it was authored. */
    public record AddressOrigin(String description, SourceLocation location) {}

    // ------------------------------------------------------------------------------------------
    // Sibling projection census
    // ------------------------------------------------------------------------------------------

    /**
     * The shared-alias agreement census: every result-key alias two single-table participants of
     * one discriminated interface can contribute to the same fold, where the alias is the
     * <em>same</em> string in both arms, must resolve to one projection. The fold accumulates the
     * participants' select terms into a set that dedupes aliased terms by their alias alone, so
     * two identical aliases over different SQL collapse to whichever landed first and the losing
     * participant's rows read the winner's column.
     *
     * <p>Two populations reach that shape, and the alias qualifier closes neither of them:
     * <ul>
     *   <li>a name the interface declares, whose alias every arm qualifies by the interface
     *       precisely so the agreeing case collapses to one term (an interface field resolved over
     *       divergent paths per participant is the disagreeing case);</li>
     *   <li>a name a <em>spliced</em> nesting unit contributes, which keeps the bare alias because
     *       the nesting type is not a participant: graphql-java registers one fetcher per
     *       coordinate and one nesting type may sit under several anchors, so an anchor-dependent
     *       alias would have no single read to agree with.</li>
     * </ul>
     * Participant-local names need no entry here: their alias carries the declaring participant's
     * own type name, so two of them are distinct terms by construction.
     *
     * <p>The verdict is a deferral, not an author error. Two participants resolving one name over
     * divergent paths is a legal, meaningful schema that per-participant qualification of every
     * arm would support; the rejection says the generator does not emit it yet, and retires
     * cleanly if that route is ever built.
     */
    public static List<SiblingProjectionConflict> siblingProjectionConflicts(GraphitronSchema schema) {
        var conflicts = new ArrayList<SiblingProjectionConflict>();
        for (var typeName : schema.types().keySet().stream().sorted().toList()) {
            if (!(schema.type(typeName) instanceof GraphitronType.TableInterfaceType iface)) {
                continue;
            }
            // One map per alias namespace: an interface-qualified alias and a bare spliced alias
            // are different strings, so a name in both populations is not a collision.
            var interfaceOwned = new LinkedHashMap<String, ProjectionClaim>();
            var spliced = new LinkedHashMap<String, ProjectionClaim>();
            for (var participant : iface.participants()) {
                if (!(participant instanceof no.sikt.graphitron.rewrite.model.ParticipantRef.TableBound tb)) {
                    continue;
                }
                for (var field : schema.fieldsOf(tb.typeName())) {
                    if (!(field instanceof ChildField cf)) {
                        continue;
                    }
                    if (cf instanceof ResultKeyAliasedField rk
                            && rk.aliasOwner() instanceof AliasOwner.QualifiedBy owner
                            && owner.owner().equals(iface.name())) {
                        claim(conflicts, interfaceOwned, iface.name(), cf.name(), cf, tb.typeName(),
                            "declared on interface '" + iface.name() + "'");
                    }
                    if (cf instanceof ChildField.NestingField nf) {
                        collectSplicedClaims(conflicts, spliced, iface.name(), tb.typeName(), nf,
                            ReservedAliases.resultKeyPathSegment(nf.name()));
                    }
                }
            }
        }
        return List.copyOf(conflicts);
    }

    /**
     * Walks one spliced nesting subtree, claiming every result-key alias its units contribute.
     * Recurses through further nesting fields, because a splice chain lands every level's terms in
     * the same enclosing field set and therefore in the fold's one namespace.
     *
     * <p>A spliced alias is path-qualified by the result keys of its splice chain
     * ({@link no.sikt.graphitron.rewrite.model.AliasScope.Spliced}), so the claim key is that
     * chain of nesting field names plus the leaf name: the composed alias at the default
     * (unaliased) result keys. A client alias on a participant's nesting field cannot make two
     * participants compose one alias over divergent SQL behind this census's back, because the
     * fold keeps every nesting field's occurrences whole across participants
     * ({@link no.sikt.graphitron.command.LaunchSource.DiscriminatedTable.SelectionRestriction}), so
     * two different nesting fields under one client key meet in one arm and are rejected at
     * runtime. Narrowing that exemption means revisiting this key in the same change.
     */
    private static void collectSplicedClaims(List<SiblingProjectionConflict> conflicts,
            LinkedHashMap<String, ProjectionClaim> claims, String interfaceName,
            String participantTypeName, ChildField.NestingField nesting, String chain) {
        for (var nested : nesting.nestedFields()) {
            if (!(nested instanceof ChildField cf)) {
                continue;
            }
            if (cf instanceof ResultKeyAliasedField) {
                claim(conflicts, claims, interfaceName, chain + cf.name(), cf, participantTypeName,
                    "reached through nesting type '" + nesting.returnType().returnTypeName() + "'");
            }
            if (cf instanceof ChildField.NestingField deeper) {
                collectSplicedClaims(conflicts, claims, interfaceName, participantTypeName, deeper,
                    chain + ReservedAliases.resultKeyPathSegment(deeper.name()));
            }
        }
    }

    /**
     * Records one participant's claim on an alias key, reporting a conflict when a sibling already
     * claimed it with a different projection. First claim wins the report's first slot, matching
     * the fold's own first-wins collapse, so the message names the surviving projection first.
     */
    private static void claim(List<SiblingProjectionConflict> conflicts,
            LinkedHashMap<String, ProjectionClaim> claims, String interfaceName, String key,
            ChildField field, String participantTypeName, String origin) {
        var incoming = new ProjectionClaim(participantTypeName, origin,
            projectionIdentity(field), field.location());
        var existing = claims.putIfAbsent(key, incoming);
        if (existing == null || existing.typeName().equals(participantTypeName)) {
            return;
        }
        if (existing.identity().equals(incoming.identity())) {
            return;
        }
        conflicts.add(new SiblingProjectionConflict(interfaceName, key, origin,
            existing.typeName(), existing.location(), participantTypeName, incoming.location()));
    }

    /**
     * What makes two same-named projections the same projection: the terms that decide the emitted
     * SQL, per alias-minting family. Deliberately not record equality, which would compare the
     * declaring type name and always disagree; deliberately not a reflective component walk, which
     * would make the identity implicit. The {@code default} arm is the membership guard the
     * {@link ResultKeyAliasedField} marker's other consumers carry: a new alias-minting family
     * fails loudly here until it declares what agreement means for it.
     *
     * <p>{@code Arrays.asList} rather than {@code List.of}: the optional slots (a coordinate with
     * no pagination window, a hop-less carrier's absent parent correlation) are legitimately null.
     */
    private static List<Object> projectionIdentity(ChildField field) {
        return switch (field) {
            case ChildField.ColumnBackedReferenceField crf -> java.util.Arrays.asList(
                crf.columns(), crf.joinPath(), crf.compaction(), crf.parentCorrelation());
            case ChildField.TableField tf -> java.util.Arrays.asList(
                tf.returnType(), tf.joinPath(), tf.filters(), tf.orderBy(), tf.pagination(),
                tf.lookup(), tf.parentCorrelation());
            case ChildField.ComputedField cmp -> java.util.Arrays.asList(
                cmp.returnType(), cmp.joinPath(), cmp.method());
            case ChildField.PivotField pf -> java.util.Arrays.asList(pf.pivot(), pf.spec());
            default -> throw new IllegalStateException(
                "ResultKeyAliasedField '" + field.qualifiedName() + "' ("
                + field.getClass().getSimpleName() + ") has no projection identity; declare what "
                + "two same-named instances agreeing means for it, or drop the "
                + "ResultKeyAliasedField marker");
        };
    }

    /** One participant's claim on an alias key: who claimed it, over what, and from where. */
    private record ProjectionClaim(String typeName, String origin, List<Object> identity,
            SourceLocation location) {}

    /**
     * Two single-table participants of one discriminated interface contributing different
     * projections under the same result-key alias. {@code origin} says which population the alias
     * came from (the interface's own declaration, or a spliced nesting type), which is what tells
     * the author where to look.
     */
    public record SiblingProjectionConflict(String interfaceName, String fieldName, String origin,
            String firstTypeName, SourceLocation firstLocation,
            String secondTypeName, SourceLocation secondLocation) {}
}
