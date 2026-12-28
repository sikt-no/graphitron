package no.sikt.graphitron.command;

import graphql.schema.FieldCoordinates;

import java.util.Objects;
import java.util.Set;

/**
 * One row of the launcher command relation: the named {@code rows<Field>}-shaped unit owning
 * one coordinate's whole payload production as data, a query composition.
 * The relation is keyed by {@link #coordinate}; the fetcher entry point owns connection
 * acquisition and invocation strategy, calls the launcher with the resolved {@code DSLContext},
 * and has nothing else left to say, so root and child stop building the same query two ways.
 *
 * <p>Every slot is build-time composition. Runtime values (argument filter values, orderBy
 * argument values) arrive through the rendered method's parameters, never through the command:
 * field and unit names are the command's vocabulary, argument values are the runtime's, the same
 * static/runtime line the projection gate draws.
 *
 * <p>{@link #where} is the coordinate's condition glue reference, copied off the condition
 * relation's row by the producer (the cross-family handshake: the condition family owns WHERE
 * production wholesale, the launcher consumes a ref). Absent exactly when the coordinate has no
 * condition row; the renderer composes the neutral condition from that absence. The ordering
 * rides {@link #result}'s arms, because the two co-vary (a single-record launcher is unordered
 * by construction; a connection is ordered by construction), so the illegal pairs are
 * unrepresentable rather than checked. {@link #source} is the sourcing-and-projection axis (see
 * {@link LaunchSource}); its projection refs are the first cross-command edges, the units whose
 * {@code $project} supplies the select list.
 *
 * <p>{@link #invocation} is the delivery axis (see {@link Invocation}); the rendered payload is
 * a derived view over {@code (invocation, result)}, not a slot of its own. Every launcher runs on
 * one resolved {@code DSLContext}: a read run once per tenant is the store's.
 *
 * <p>{@link #selectionOccurrences} is the generated runtime scaffold every launcher reads the
 * fetched field's selection through before handing it to {@code $project}; which of its
 * adapters applies is entailed by {@link #result} (a connection's unit fields sit at its node
 * level), so the command carries only the unit, copied off the naming vocabulary like the
 * connection runtime's.
 */
public record LauncherCommand(
    UnitMethodRef unit,
    FieldCoordinates coordinate,
    LaunchSource source,
    GlueCall where,
    Invocation invocation,
    ResultShape result,
    UnitRef selectionOccurrences,
    Set<UnitRef> dslProjections
) {

    /** A launcher over a plan whose projections take no {@code dsl}: every pre-session shape. */
    public LauncherCommand(UnitMethodRef unit, FieldCoordinates coordinate, LaunchSource source,
            GlueCall where, Invocation invocation, ResultShape result,
            UnitRef selectionOccurrences) {
        this(unit, coordinate, source, where, invocation, result, selectionOccurrences, Set.of());
    }

    /**
     * This row carrying the projection relation's closure of units whose {@code $project} takes
     * {@code dsl}, so {@code ProjectionCall} appends the argument for exactly those callees.
     */
    public LauncherCommand withDslProjections(Set<UnitRef> dslProjections) {
        return new LauncherCommand(unit, coordinate, source, where, invocation, result,
            selectionOccurrences, dslProjections);
    }

    public LauncherCommand {
        dslProjections = Set.copyOf(Objects.requireNonNull(dslProjections, "dslProjections"));
        Objects.requireNonNull(unit, "unit");
        Objects.requireNonNull(coordinate, "a launcher row is keyed by its field coordinate");
        Objects.requireNonNull(source, "every launcher states how its rows are sourced and projected");
        Objects.requireNonNull(invocation, "invocation");
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(selectionOccurrences, "selectionOccurrences");
        // Cross-axis backstops, not the enforcers; each mirrors a parse-boundary rejection and
        // keeps the pair unrepresentable if that check is ever relaxed without an audit here.
        // The batched lookup child never paginates: the connection return on a lookup is refused.
        if (source instanceof LaunchSource.CorrelatedLookupChain) {
            if (result instanceof ResultShape.Connection) {
                throw new IllegalArgumentException(
                    "a batched-lookup launcher never paginates; a lookup returning a connection"
                    + " is refused by the store as LOOKUP_KEY_ON_CONNECTION");
            }
        }
        // The batched pivot answers one record per key: a @pivot field is single by
        // classification, and one projection record per parent is the pivot invariant itself (the
        // key-preserving left join exists to guarantee it).
        if (source instanceof LaunchSource.PivotAggregate) {
            if (!(result instanceof ResultShape.SingleRecord)) {
                throw new IllegalArgumentException(
                    "a batched-pivot launcher answers one record per key (the pivot"
                    + " invariant); got " + result.getClass().getSimpleName());
            }
        }
        // The reentry arms and the ReturningKeyed delivery imply each other in both directions:
        // the keys parameter only makes sense against
        // a key-restricted source, and no other delivery can hand captured RETURNING keys in.
        boolean reentrySource = source instanceof LaunchSource.Reentry;
        if (reentrySource != invocation instanceof Invocation.ReturningKeyed) {
            throw new IllegalArgumentException(
                "the reentry arms and the ReturningKeyed delivery imply each other; got "
                + source.getClass().getSimpleName() + " with "
                + invocation.getClass().getSimpleName());
        }
        if (reentrySource) {
            // Never a connection (no paginating mutation payload exists).
            if (result instanceof ResultShape.Connection) {
                throw new IllegalArgumentException(
                    "a reentry companion answers the written records themselves; got "
                    + result.getClass().getSimpleName());
            }
        }
    }
}
