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
 * <p>Every explicit column-to-column equality below is minted by
 * {@link ColumnComparison#equality}, which reconciles the two columns' Java types when a
 * consumer's converter has diverged them. The {@code .onKey(Keys.<CONSTANT>)} arms need nothing:
 * they name a catalog constant and are type-blind by construction.
 */
public final class JoinFragments {

    private JoinFragments() {}

    /**
     * A keyed bridging join for chains walked terminal-first: the <em>previous</em> node's alias
     * is joined in ({@code .join(prev)}), with the ON dispatched on the pair's keying: a catalog
     * FK renders {@code .onKey(Keys.<CONSTANT>)}, a name-matched key renders explicit column
     * equalities so the reviewer sees the inferred pairing. Callers supply their own surrounding
     * whitespace.
     *
     * @param cp        the hop's column pairs
     * @param prevAlias the previous node's alias (the hop's origin side, being joined in)
     * @param hopAlias  the hop's own alias (already in scope in the enclosing FROM/JOIN chain)
     */
    public static CodeBlock emitBridgingJoin(On.ColumnPairs cp, String prevAlias, String hopAlias) {
        return emitKeyedJoin(cp, /*joinedAlias=*/prevAlias, prevAlias, hopAlias);
    }

    /**
     * Forward-order sibling of {@link #emitBridgingJoin} for chains emitted start-first: each
     * hop joins its <em>own</em> alias in ({@code .join(hop)}) with the same keying-dispatched ON.
     */
    public static CodeBlock emitForwardJoin(On.ColumnPairs cp, String prevAlias, String hopAlias) {
        return emitKeyedJoin(cp, /*joinedAlias=*/hopAlias, prevAlias, hopAlias);
    }

    /**
     * Forward-order sibling of {@link #emitForwardJoin} whose ON is always the explicit
     * column-equality conjunction over the slots, a catalog FK's included. Where the chain already
     * holds another alias of the hop's origin table, {@code .onKey(Keys.<CONSTANT>)} cannot tell
     * which alias the key leaves from and resolves it against the first; naming {@code prevAlias}
     * in the ON leaves nothing to resolve.
     */
    public static CodeBlock emitForwardJoinOnSlots(On.ColumnPairs cp, String prevAlias, String hopAlias) {
        return CodeBlock.of(".join($L).on($L)", hopAlias, slotEquality(cp, prevAlias, hopAlias));
    }

    private static CodeBlock emitKeyedJoin(On.ColumnPairs cp, String joinedAlias,
            String prevAlias, String hopAlias) {
        return switch (cp.keying()) {
            case On.Keying.ForeignKey k -> CodeBlock.of(".join($L).onKey($T.$L)",
                joinedAlias, CatalogRefs.className(k.fk().keysClassName()), k.fk().constantName());
            // Neither derivation has a foreign-key Keys constant to name, so the ON is the
            // explicit column-equality conjunction over the slots.
            case On.Keying.NameMatchedKey _, On.Keying.PrimaryKey _ ->
                CodeBlock.of(".join($L).on($L)", joinedAlias, slotEquality(cp, prevAlias, hopAlias));
        };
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
