package no.sikt.graphitron.render;

import com.palantir.javapoet.CodeBlock;
import no.sikt.graphitron.rewrite.model.On;

/**
 * The keyed join fragments condition rendering composes: the keyed join of a reach-path hop
 * and the correlation {@code WHERE} tying the first hop's alias back to the outer row. These
 * moved here from the legacy join emitter; {@code JoinPathEmitter} delegates to them, so the emission keeps one
 * derivation across migrated and unmigrated hosts. Every entry point takes an already-narrowed
 * {@link On.ColumnPairs}, never a raw {@code On}: this is the below-narrowing layer, and the
 * per-hop dispatch on the {@code On} seal that decides which arm applies lives one level up, in
 * {@link PathFragments}.
 *
 * <p>A keyed hop joins on its column pairs whatever derived them, naming the alias on each side.
 * A foreign key's {@code Keys} constant would name neither: jOOQ would pick a side from what the
 * statement already holds, the first alias of a table that stands there twice.
 *
 * <p>Every column-to-column equality below is minted by {@link ColumnComparison#equality}, which
 * reconciles the two columns' Java types when a consumer's converter has diverged them.
 */
public final class JoinFragments {

    private JoinFragments() {}

    /**
     * A keyed bridging join for chains walked terminal-first: the <em>previous</em> node's alias
     * is joined in, {@code .join(prev).on(prev.<source>.eq(hop.<target>))} per column pair, ANDed.
     * Both aliases are named, so the join reads the pairs' direction whatever other alias of
     * either table the statement holds. Callers supply their own surrounding whitespace.
     *
     * @param cp        the hop's column pairs
     * @param prevAlias the previous node's alias (the hop's origin side, being joined in)
     * @param hopAlias  the hop's own alias (already in scope in the enclosing FROM/JOIN chain)
     */
    public static CodeBlock emitBridgingJoin(On.ColumnPairs cp, String prevAlias, String hopAlias) {
        return CodeBlock.of(".join($L).on($L)", prevAlias, slotEquality(cp, prevAlias, hopAlias));
    }

    /**
     * Forward-order sibling of {@link #emitBridgingJoin} for chains emitted start-first: each
     * hop joins its <em>own</em> alias in ({@code .join(hop)}) on the same column equalities.
     */
    public static CodeBlock emitForwardJoin(On.ColumnPairs cp, String prevAlias, String hopAlias) {
        return CodeBlock.of(".join($L).on($L)", hopAlias, slotEquality(cp, prevAlias, hopAlias));
    }

    private static CodeBlock slotEquality(On.ColumnPairs cp, String prevAlias, String hopAlias) {
        var on = CodeBlock.builder();
        int i = 0;
        for (var slot : cp.slots()) {
            if (i > 0) on.add(".and(");
            on.add("$L", ColumnComparison.equality(
                prevAlias, slot.sourceSide(), hopAlias, slot.targetSide()));
            if (i > 0) on.add(")");
            i++;
        }
        return on.build();
    }

    /**
     * The correlation predicate tying a reach path's first hop back to the outer query:
     * {@code firstAlias.<target>.eq(parentAlias.<source>)} per column pair, ANDed. The
     * {@code sourceSide} is always the column on the source (parent) table and
     * {@code targetSide} the column on the target (first-hop) table, regardless of which end of
     * the catalog FK each maps to; slots are never empty ({@link On.ColumnPairs} rejects the
     * degenerate shape at construction).
     */
    public static CodeBlock emitCorrelationWhere(On.ColumnPairs first, String firstAlias,
            String parentAlias) {
        var code = CodeBlock.builder();
        int i = 0;
        for (var slot : first.slots()) {
            if (i > 0) code.add(".and(");
            code.add("$L", ColumnComparison.equality(
                firstAlias, slot.targetSide(), parentAlias, slot.sourceSide()));
            if (i > 0) code.add(")");
            i++;
        }
        return code.build();
    }
}
