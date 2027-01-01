package no.sikt.graphitron.command;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.ParticipantRef;
import no.sikt.graphitron.model.jooq.TableRef;

import java.util.List;
import java.util.Objects;

/**
 * How a launcher's rows are sourced and projected: for the SQL-composing arms, the FROM
 * clause's origin and the select list's derivation, one axis because the two co-vary (the
 * discriminated arm has no single projection unit at all). Absorbing both facts into the arm
 * keeps the illegal cells unrepresentable and spares the command a table slot whose meaning
 * would change per arm.
 */
public sealed interface LaunchSource {

    /**
     * The plain origin: one {@code @table}-bound anchor, declared as the body's table local,
     * projected through the one {@link #projection} unit's {@code $project}.
     */
    record AnchorTable(TableRef table, UnitRef projection) implements LaunchSource {
        public AnchorTable {
            Objects.requireNonNull(table, "table");
            Objects.requireNonNull(projection, "projection");
        }
    }

    /**
     * A single-table discriminated interface: the FROM source is the shared base {@link #table},
     * the select list is participant-driven (no single projection unit), and the arm carries the
     * source-entailed discriminator restriction ({@link #discriminatorColumn} {@code IN}
     * {@link #knownValues}, ANDed into the condition by the renderer) so the command's WHERE slot
     * stays purely condition glue.
     *
     * <p>{@link #baseSlice} is the joined-table participants' base-resident SELECT terms as one
     * whole-query fact: the dedup (first participant wins, one namespace across both term kinds)
     * and the ordering (schema field order across participants) are properties of the query's
     * SELECT list, not of any one participant, so the slot lives at the query's grain and the
     * renderer folds it without re-deriving either. Derived once post-walk
     * (the schema's joined-table reprojection index); the producer copies it here.
     *
     * <p>{@link #branches} carries the per-participant facts, one branch per table-backed
     * participant in declaration order (non-table members of a discriminated interface are
     * rejected at the parse boundary, so the two arms are total over the population).
     */
    record DiscriminatedTable(TableRef table, ColumnRef discriminatorColumn, List<String> knownValues,
            List<BaseSliceTerm> baseSlice, List<Branch> branches,
            SelectionRestriction selectionRestriction) implements LaunchSource {
        public DiscriminatedTable {
            Objects.requireNonNull(table, "table");
            Objects.requireNonNull(discriminatorColumn, "discriminatorColumn");
            Objects.requireNonNull(selectionRestriction, "selectionRestriction");
            knownValues = List.copyOf(knownValues);
            baseSlice = List.copyOf(baseSlice);
            branches = List.copyOf(branches);
        }

        /**
         * How the fold scopes each participant's {@code $project} input, as one whole-query fact.
         *
         * <p>Every participant's projection lands in <em>one</em> select list, and an aliased jOOQ
         * field compares equal on its alias alone, so two arms rendering different SQL under one
         * alias collapse to whichever landed first. Hence the invariant this slot exists to make
         * structural: <em>a shared alias requires a shared occurrence set.</em>
         *
         * <p>Each branch reads the scoped selection restricted to its participant (the generated
         * {@code SelectionOccurrences.restrictTo}): occurrences whose object types include the
         * participant, so a key reused across two participants' fragments for different fields
         * reaches each arm as that participant's own field. {@link #sharedAliasFieldNames} are the
         * exceptions, the field names whose term lands under an alias no participant qualifies:
         * a result-key-aliased field whose stamped
         * {@link no.sikt.graphitron.rewrite.model.AliasOwner} is not the participant's own type
         * (an interface-declared reference or computed field), and every nesting field on any
         * participant, whose spliced leaves write unqualified aliases into the fold's one row. A
         * bucket in which the participant keeps such a field also keeps every other occurrence in
         * the bucket naming such a field, whatever its type, so every arm writing one shared
         * alias sees one occurrence set; two <em>different</em> shared-alias fields under one key
         * then meet in one arm and are rejected loudly rather than collapsed silently. A plain
         * column writes no alias at all (it is read by column identity), so it never needs the
         * exemption.
         *
         * <p>{@link #helper} is the generated {@code SelectionOccurrences} scaffold the
         * restriction runs through, the same one the multi-table per-typename select calls.
         */
        public record SelectionRestriction(UnitRef helper, List<String> sharedAliasFieldNames) {
            public SelectionRestriction {
                Objects.requireNonNull(helper, "helper");
                sharedAliasFieldNames = List.copyOf(sharedAliasFieldNames);
            }
        }

        /**
         * One table-backed participant's contribution to the discriminated query, embedding the
         * borrowed {@link ParticipantRef} variant (type name, discriminator value, cross-table
         * fields, child-to-parent hop and alias formulas ride the ref) plus the facts the ref
         * cannot carry.
         *
         * <p>A participant without a {@code @discriminator} value classifies and reaches these
         * arms today (nothing rejects the omission upstream); its projection contribution
         * renders but its gated JOIN arms are skipped, mirroring the legacy assembly. The
         * renderer holds that one gate; see the launcher item's hand-off for the parse-time
         * rejection this deserves.
         */
        public sealed interface Branch {

            /**
             * A single-table participant: its data lives on the shared base, projected through
             * the one {@link #projection} unit's {@code $project}, a field whose value lives one
             * {@code @reference} hop off the base included.
             */
            record SingleTable(ParticipantRef.TableBound participant, UnitRef projection) implements Branch {
                public SingleTable {
                    Objects.requireNonNull(participant, "participant");
                    Objects.requireNonNull(projection, "projection");
                }
            }

            /**
             * A joined-table participant: its base-resident terms sit in the arm's
             * {@link DiscriminatedTable#baseSlice}; {@link #detailFields} are its
             * detail-exclusive columns, projected against the participant's detail alias behind
             * the discriminator-gated LEFT JOIN. Per-participant (never deduped across
             * participants), in schema field order.
             */
            record JoinedDetail(ParticipantRef.JoinedTableBound participant,
                    List<DetailField> detailFields) implements Branch {
                public JoinedDetail {
                    Objects.requireNonNull(participant, "participant");
                    detailFields = List.copyOf(detailFields);
                }
            }
        }

        /**
         * One base-resident SELECT term of a joined-table participant, forked on how the
         * generated reader addresses it (which entails the emission shape: a runtime
         * result-key loop versus one unconditional aliased projection).
         */
        public sealed interface BaseSliceTerm {

            /**
             * An inherited base-resident {@code @reference}: the base column projected once per
             * selected result-key bucket under {@link ReservedAliases#RESULT_KEY_PREFIX} plus
             * the key, matching the standalone correlated-subquery projection so the one
             * registered fetcher reads both queries' rows the same way.
             */
            record InheritedRef(String fieldName, ColumnRef baseColumn) implements BaseSliceTerm {
                public InheritedRef {
                    Objects.requireNonNull(fieldName, "fieldName");
                    Objects.requireNonNull(baseColumn, "baseColumn");
                }
            }

            /**
             * A shared-key column (a child-to-parent hop column, present on both base and
             * detail): the paired base-side column projected under the detail column's SQL name
             * (a no-op alias when the two share a name) so NULL-through rows still resolve it
             * and the participant's plain column fetcher reads it back unchanged.
             */
            record SharedKey(ColumnRef baseColumn, String alias) implements BaseSliceTerm {
                public SharedKey {
                    Objects.requireNonNull(baseColumn, "baseColumn");
                    Objects.requireNonNull(alias, "alias");
                }
            }
        }

        /**
         * A joined-table participant's detail-exclusive column: projected under its natural name
         * against the detail alias, gated at runtime on the type-conditioned selection
         * ({@code <Type>.<fieldName>}).
         */
        public record DetailField(String fieldName, ColumnRef column) {
            public DetailField {
                Objects.requireNonNull(fieldName, "fieldName");
                Objects.requireNonNull(column, "column");
            }
        }
    }
}
