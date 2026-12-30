package no.sikt.graphitron.model;

import no.sikt.graphitron.model.derive.ViewReferences;
import no.sikt.graphitron.model.test.SchemaCatalog;
import no.sikt.graphitron.model.test.StageRuleFiles;
import no.sikt.graphitron.model.test.ThreadConfinedStore;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Where one fact is spelled by several capture relations and no relation names it once.
 *
 * <p>A subtype set is a group of capture tables carrying the same payload under different keys:
 * each row says the same thing about a different kind of site, and the key is the only thing that
 * differs. Such a set has a supertype whether or not the schema declares one, and where it does
 * not, every reader that wants the shared fact reconstructs it by {@code UNION}. That
 * reconstruction is the defect this gate is about. It costs a reader an evaluation per arm, it
 * cannot be indexed, and it silently omits an arm the day an eleventh sibling arrives, which is a
 * fault no constraint can express because there is nothing declared for a constraint to sit on.
 *
 * <p>The set roster and the reconstruction roster are both pinned by equality in both directions,
 * on the same reasoning the read-cost gate pins its own: a set that has gained a member and a
 * reconstruction that has appeared are the failures this exists to catch, and a set that has lost
 * one or a reconstruction that has gone is a roster row somebody now has to delete, which is how
 * the day the work lands gets noticed rather than absorbed.
 *
 * <h2>What counts as a set, and why the rule is not a list</h2>
 *
 * <p>Grouping on every non-key column would report two large sets that are not sets at all. Every
 * captured row carries where it was read from and when the reading ran, so {@link #PROVENANCE} is
 * shared by everything that shares nothing, and the element relations carry no fact whatever. Both
 * fall out on a rule rather than by exemption: provenance is not part of a payload, and a set's
 * payload must be non-empty. Sharing only where you came from, or only that you were read, is not
 * sharing a fact.
 *
 * <p>Membership alone does not confirm a reconstruction either, which is the trap a coarser scan
 * falls into: sets overlap, so a view unioning several relations for a column they happen to share
 * gets credited with reconstructing a set whose attributes it never names. A site is confirmed
 * here only when the view unions at least two members <em>and</em> names at least one of the set's
 * own payload columns. That is still name matching over a stored definition rather than proof the
 * column is projected from the unioned arms, which is why the roster is pinned rather than merely
 * counted.
 *
 * <p>The threshold is two members and not three. Three is what a scan needs when provenance is
 * still in the payload, because at two the noise swamps the signal; with provenance ruled out, two
 * is the honest threshold, and it is where this schema's remaining reconstructions live. Every row
 * of {@link #RECONSTRUCTIONS} unions an argument-site relation with its field-site twin, which is
 * one fact spelled at two coordinates and the same defect the larger sets had before their
 * supertypes were written.
 */
class SupertypeSignatureGateTest {

    /**
     * Where a captured row was read from and when the reading ran. Shared by every capture relation,
     * so it is not a fact about any of them.
     *
     * <p>{@code TOUCHED_AT} sits here for the reason the three positions do. It records the reading
     * rather than the row, every relation a mark and sweep governs carries it for that one purpose,
     * and two relations agreeing that they were both read are not two relations sharing a payload.
     * Counting it would report a set every time a family gained a sweep.
     */
    private static final Set<String> PROVENANCE =
        Set.of("SOURCE_NAME", "SOURCE_LINE", "SOURCE_COLUMN", "TOUCHED_AT");

    /** The families a capture walk writes. A derived relation is not a candidate to be one of these. */
    private static final List<String> CAPTURE_FAMILIES =
        List.of("graphql_", "graphitron_", "sql_", "code_");

    /**
     * Every group of capture tables sharing a payload, by the members of the group. A set here is
     * a supertype the schema has not declared, and each is a decision somebody has taken or owes:
     * the reference-step four and the directive-argument six are recorded in this item's plan as
     * deliberately unconverted, the {@code sql_} column groups are reference lists rather than
     * subtypes, and the argument-site twins are the tranche the reconstruction roster below
     * measures.
     *
     * <p>Two rows are neither a supertype owed nor a reference list, and both come from the element
     * family the generator emits. {@code graphitron_element} and {@code graphql_element} shared one
     * column until the first gained its origin, which the second has no use for, holding one
     * population only.
     * {@code graphitron_field} and {@code graphitron_argument} share a payload for a reason the
     * specification already gives: a field and a field argument both carry a type expression, its
     * four decomposed wrappers, a default and a description, and the specification declares no
     * element they are both kinds of. The supertype they do share is written, and it is
     * {@code graphitron_element}, which carries what the two have in common at the grain they have
     * it in common at: the coordinate and the kind. Lifting the type expression up there would put
     * eight nullable columns on a supertype whose type rows can never fill them.
     *
     * <p>A directive application is no longer one of these sets. It has one shape at all five sites
     * it can be written, and it is one relation now, {@code graphql_ast_directive_application_entry},
     * whose site is the entry kind the index gives it and whose parent is the index row's. The
     * union the five site relations asked a reader for is gone rather than written once.
     *
     * <p>One row is a set whose supertype is written, and it is the only one: a union declares who
     * it admits and a type declares which interfaces it answers to, two facts with two declaring
     * ends and two keys, sharing the payload a reader wants when it does not care which it has.
     * {@code graphql_poly_member} is that union, done once as a view rather than in each of the two
     * readers that take either, which is the shape this gate says a reconstruction should become. It
     * appears on the reconstruction roster below for the same reason, and that row is a record of
     * the cure rather than of the defect.
     *
     * <p>The category of one fact written twice is empty, and it emptied by subtraction rather
     * than by anybody writing a supertype, which is what the rows in it always said would happen.
     * Three went. The verdict pair went when {@code graphql_schema_error} was retired for the
     * relation recording all three stages. The class census pair went with the census's classfile
     * relation, which was the successor rather than the incumbent: written and never read, and a successor
     * nothing reads is not stood up beside anything, so it was dropped rather than finished.
     *
     * <p>The arm that replaced the scalar-constant census never became a fourth row either, and the
     * reason is worth keeping now that its incumbent is gone too. {@code code_scalar_constant} was
     * stood up beside the census's scalar-field relation for one change, and this gate refused to see
     * them as one payload under two keys, which is the difference between a census re-read and an
     * arm: the arm admits what a directive may name where the incumbent recorded what a walk
     * resolved. Two populations that are not the same fact counted twice do not become one by
     * being about the same constants, and the incumbent was retired rather than reconciled.
     *
     * <p>One row left the roster in the same change and for the same reason read backwards.
     * The decode's {@code @error} entry, since retired, and the type-site application relation shared a payload only
     * while provenance was counted in it; what they actually shared is the declaration site, which
     * both declared as a foreign key into {@code graphql_type_declaration}. Their supertype was
     * written all along and the columns beside it were hiding that. The application relation has
     * since collapsed onto the coordinate with its four siblings, which took the declaration site
     * off it, so the pair cannot be looked up as it stood.
     *
     * <p>Worth recording how they became visible, because it says something about the rule above
     * rather than about them. Each pair was invisible while one side carried a mark-and-sweep stamp
     * the other did not, the stamp differing their payloads and so keeping them apart. Excluding
     * provenance from the payload is what let the gate see that the two say the same thing, which is
     * the gate working rather than the gate being widened.
     *
     * <p>The input-value site's decode joined six of these sets rather than adding any of its own,
     * and that is the split being right rather than the roster growing. A directive the definition
     * admits at both sites decodes to the same payload at each, so every one of its rows lands in
     * the set its field-site twin was already in; the two path-step relations join the four already
     * there for the same reason, an element being one input type both directives spell. Nothing
     * about a decode differs by site except the relation it hangs from, which is the key, and a key
     * is what this gate subtracts before it compares.
     *
     * <p>The input-value three were such a set until each began spelling its own coordinate. They
     * are the same node to the parser still, but a coordinate is spelled from the row's ancestors
     * and the three sites have different ones: an input field names the declaration it sits in, a
     * field argument names both the field and the declaration, and a directive argument names
     * neither of those and is not an element the corpus keys by coordinate at all. The signatures
     * differ because the thing each row can say about itself differs, which is the split doing its
     * job rather than drifting.
     */
    private static final Set<Set<String>> SUBTYPE_SETS = Set.of(
        Set.of("graphql_implements_interface", "graphql_union_member"),
        // An occurrence's binding, whose payload is its kind alone: what each kind takes is its
        // subtype's. A node id's member slot joins it on the same terms: its payload is the kind its
        // supertype pins, and the bound it is keyed by is its own MEMBER binding's, which it
        // references rather than restates. A claimed table carries the basis its rule claims on beside
        // the kind, and the source claim its rule's priority, so both leave the set.
        // A payload's data field carries its kind alone too, at another grain: a field of a type,
        // stated once whoever returns the type, where a binding is an occurrence's. So does a
        // producer candidate, the kind a field would run if anything reached it, keyed to the field
        // because it is stated before reachability decides whether the field has a fetcher at all.
        // A @generatedScalar application's decode carries the kind the author wrote, keyed where it
        // was written: a token of another closed list that shares the column's name, not a fact
        // any of the others states.
        // A list's ordering choice carries its kind alone on the same terms as a binding: what an
        // enum value's choice names is its subtype's, and the other two kinds name nothing more. That
        // subtype carries the kind its foreign key pins and nothing else, since the choice is spelled
        // as the value's coordinate and so names the value by its key.
        // The defect supertype is one too: its payload is the kind of place its subtype states, and
        // what each kind says is its subtype's, its details a relation at its key.
        // The key a path element rides is one on the same terms: its payload is how the element comes
        // to ride the key, and an inferred and a matched key carry that kind alone beside the key their
        // foreign keys pin, what each says beyond it being a catalog row it references.
        // What fills a nesting type's slot is one too: its payload is the kind of value filling it,
        // the column or value each kind names its subtype's. And where the schema says a field's value comes from: its payload is the kind alone, a field
        // having one source and no kind carrying columns of its own. So is where an argMapping entry
        // lands, whose kind says what it lands on, each kind's columns its subtype's.
        Set.of("graphitron_occurrence_binding", "graphitron_occurrence_node_id_slot_member",
            "graphitron_argmapping_landing",
            "graphitron_occurrence_slot_fill",
            "graphitron_payload_data_field", "graphitron_producer_candidate",
            "graphitron_ast_generated_scalar_entry", "graphitron_occurrence_ordering_choice",
            "graphitron_occurrence_ordering_choice_value", "graphitron_defect",
            "graphitron_path_element_key", "graphitron_path_element_inferred_key",
            "graphitron_path_element_matched_key", "graphitron_field_value_source"),
        // A call and the methods it could make, whose payload is the call's kind alone: a candidate is
        // stated before the pin that decides which call exists, so it cannot key into the call, and
        // the call keeps the kind its subtypes key on. Two grains, not one fact under two keys.
        Set.of("graphitron_occurrence_call", "graphitron_occurrence_call_candidate"),
        // The column a @construct entry lands on and the column binding of a field reading its slot:
        // the binding under a construct is taken from the landing, two grains, one per pair and
        // construct occurrence and one per field occurrence, not one fact under two keys.
        Set.of("graphitron_argmapping_landing_column", "graphitron_occurrence_column"),
        // A constructed node's own id field and the type an occurrence projects, each naming a type by
        // a coordinate: the first a field's, the node it is the id of, the second an occurrence's, the
        // type whose projection reads it. Two facts at two grains that share only the shape of a
        // pointer to a type; no supertype would say anything either does not.
        Set.of("graphitron_constructed_node_id", "graphitron_occurrence_projection"),
        // A node key position and its slot subtype: the subtype carries only the pinned source and its
        // references, to the keyColumns entry it is and to the constructed node, its name being the
        // entry's spelling rather than a copy of it. A supertype and its subtype, not two facts.
        Set.of("graphitron_node_key", "graphitron_node_key_slot"),
        // What backs a node, the discriminator two supertype families carry: a node's own subtypes, by the
        // type, and the decision which node an id at an occurrence is, by the occurrence and the node. The
        // pinned backing is each subtype's whole payload; one word for one fact at two grains, the
        // decision referencing the node it decides.
        Set.of("graphitron_node_constructed", "graphitron_node_over_table", "graphitron_occurrence_node_id_type",
            "graphitron_occurrence_node_id_type_constructed"),
        // Three payloads named version that are three things: the federation specification version a
        // link's URL names, the count of writes an entry's code rows have had, and that count as a
        // classpath's class derivation last read it. The last two are one fact at two grains, the reading
        // recording what it compared; the first shares only the word.
        Set.of("code_entry_version", "code_classpath_reading_entry", "graphitron_ast_federation_link_entry"),
        // A routine step's argument parameter and a node fetcher's decoded argument, each naming one
        // argument occurrence: the step parameter the argument a routine on a path is called with, the
        // node producer the id it decodes. Two facts about two places that happen to point at an
        // argument, the one shape such a pointer has; no supertype would say anything either does not.
        Set.of("graphitron_join_path_step_parameter_argument", "graphitron_occurrence_producer_node"),
        // How a join path's step joins by a table's own primary key: ridden as a self-join, or matched
        // by name from a function's derived table. Siblings by decision, not a supertype owed: which
        // relation holds the row is how a reader tells a self-join from a name match. Each carries its
        // table spelled and as the nullable copy the anchor rule asks for, so no one foreign key covers
        // the payload and the gate sees them.
        Set.of("graphitron_join_path_step_matched_key", "graphitron_join_path_step_primary_key"),
        // A table named at four grains: the one an outbox block configures, one per graph, the
        // table a write's RETURNING column belongs to, one per write and column, the base a
        // joined-table interface reads its page off, one per interface, and the table a container's
        // members share with nothing telling them apart, one per container and member. The write's
        // copy is the written table its write states, carried so the column can reference the
        // catalog's, and the interface's and the shared member's are the type's own binding, carried
        // so the row can reference graphitron_tabletype's; none is a fact of its own, nothing any says
        // is another's, so no supertype is owed.
        Set.of("graphitron_joined_interface", "graphitron_occurrence_producer_write_returning",
            "graphitron_outbox_named_table", "graphitron_shared_table_member"),
        // A discriminator value at two grains: as a @discriminator application writes it, one per
        // application, and as a discriminated container's member holds it, one per container and
        // member whose value the container's column tells apart. The second is derived from the
        // first, admitted per container, and says nothing the first does not; no supertype is owed.
        Set.of("graphitron_ast_discriminator_entry", "graphitron_discriminated_participant"),
        // Two members where there were six. The five that left were the argument relations of the
        // five application sites, and they shared a payload because they were one fact keyed five
        // ways; they are one relation now, keyed at the coordinate, so the sharing they were
        // recorded for is gone rather than discharged. What is left is the pair that genuinely
        // shares one: an argument an author passed and an argument the decode could not read. The
        // emitted population's arguments left when they came to carry their application's source.
        // The configured tags, the carrier directives and the inherited directives joined when they
        // became stored: each is a rule's answer kept as a table because H2 evaluates a view again
        // for every row joined to it, so they carry the payload of what they are read from rather
        // than being siblings of it, and a supertype would fold a cache back into its source.
        Set.of("graphitron_carrier_directive", "graphitron_configured_tag",
               "graphitron_inherited_directive", "graphql_directive_application_arg"),
        // What a key: spelling names, under the two kinds of key it can name, a foreign key and a
        // table's own primary key: subtypes of graphitron_path_element_key, which both reference by
        // their key and kind. What they share beyond it is which namespace the spelling matched in,
        // which only a written key states; no relation is owed for it, a written subtype per kind of
        // key keeping its own foreign key into the catalog.
        Set.of("graphitron_path_element_written_key", "graphitron_path_element_written_primary_key"),
        // Unrelated: one names a part of an element and its spelling, the other a slot of a declared
        // element, and they share only the types of their columns.
        Set.of("graphitron_element_slot", "graphitron_path_element_unresolved"),
        // The legacy key-columns array is a second positional list of a table's columns, the same
        // payload as the current one under the same key.
        // The tenant column names one column of a table, as each of these names its columns, keyed
        // by the graph that configures it rather than by a constraint, an index or a key position.
        Set.of("sql_constraint_column", "sql_index_column", "sql_node_key_column",
               "sql_node_legacy_key_column", "graphitron_tenant_column"),

        // The rest of this roster is the decode migration, and it reads as one thing rather than
        // as eleven. A position-keyed entry relation and the coordinate-keyed relation it will be
        // derived into carry the same payload by construction: that is what makes the derivation a
        // SELECT with nothing decided in it, and it is exactly what this gate reports. So each set
        // below pairs an as-written relation with the resolved one beside it, or gathers several
        // that already shared a payload before either arrived, and none of them is a supertype the
        // schema owes: the day the anchors are derived from the entries the old writer goes, the
        // resolved member of each pair goes with it, and the row comes off this roster. Until then
        // the roster is the ledger of what that commit has to delete, which is why the pairs are
        // spelled out here rather than exempted by a rule over the name.
        // What the step split leaves in place of the two wide relations, one per arm now that both
        // directives and every site write the same arm to one relation. The table arm sits with
        // @table, because naming a table is one fact wherever it is written, and the condition arm
        // with the external-code-reference set above; the key arm shares its payload with nothing
        // and is no set at all.
        Set.of("graphitron_ast_reference_table_step_entry", "graphitron_ast_table_entry"),
        // A link's imports as written and the federated graph's imports, the second derived from the
        // first for the one link that opts the graph in, plus what graphitron applies itself. Decided:
        // the entry is per application, and the anchor per graph.
        Set.of("graphitron_ast_link_import_entry", "graphitron_federation_link_import"),
        // A producer's call stated per declared field and per occurrence: the occurrence producer's
        // routine is read off the field-keyed one through the occurrence's field, and the field-keyed
        // one leaves this roster with the producer family when its readers have moved. The write's
        // pair is one on the same terms: the occurrence's write carries the table and multiRow as
        // written off the field-keyed one, and how many rows the write answers is stated beside it, in
        // graphitron_occurrence_producer_cardinality, so the pair shares only what was written.
        Set.of("graphitron_occurrence_producer_routine", "graphitron_producer_routine"),
        Set.of("graphitron_occurrence_producer_write", "graphitron_producer_write"),
        // The enum-value site's two sorting pairs, on the terms every pair above is on: an
        // as-written relation beside the resolved one it will be derived into, both coming off this
        // roster together on the day that derivation lands.
        // A typeId named two ways that share nothing but the name: the one a catalog's backing class
        // publishes for a node of this subgraph, and the one an author writes for a node another
        // subgraph owns. Decided apart: neither is ever read as the other.
        Set.of("graphitron_ast_foreign_node_id_entry", "sql_node_metadata"),
        // @node's two list arguments, the current key and the legacy one, decoded as twins, and
        // @nodeId's key-column list, decoded the same way under a @nodeId application.
        Set.of("graphitron_ast_node_keycolumn_entry", "graphitron_ast_node_legacykeycolumn_entry",
            "graphitron_ast_foreign_node_id_keycolumn_entry"),
        // One decode and one resolution of it, and the payload is one column because a deprecation
        // carries one thing: the replacement hint. The three anchors this used to name were one
        // relation each for a directive, an argument of one, and a field of an input object, and
        // the argument against collapsing them was that no two share a coordinate and a collapsed
        // relation would need a nullable one beside a column saying which of three things a row is
        // about. That turned out to be wrong in its premise rather than its reasoning: all three
        // spell a coordinate, and the grammar already tells them apart, so the collapsed relation
        // keys on the coordinate with neither a nullable column nor a discriminator.
        Set.of("graphitron_ast_input_value_deprecated_entry", "graphitron_deprecated"),
        // Five closures stepped a depth at a time, sharing only the depth each row was reached at:
        // the types the schema reaches, the types the emitted schema publishes, the types a session
        // projects, the classes backing a type, and the results a type holds. Each closes over its own
        // relation from its own seeds, and the depth is how its stage slices each step's prune, so a
        // supertype would fold five unrelated closures into one by the one column that says how far a
        // row is from its own seed.
        Set.of("graphitron_result", "graphitron_tabletype_session", "graphitron_type_backing",
            "graphitron_type_published", "graphitron_type_schema_reach"),
        // The two row levels of the results, each with the depth its own row was reached at and the
        // ROW its foreign key pins. Their supertype is written, graphitron_result, and holds the
        // least of its subtypes' depths, which is another fact than either level's, so it does not
        // carry theirs: a type reached nearer through one table still hands a second table on from
        // the depth that table is reached at.
        Set.of("graphitron_result_pivot", "graphitron_result_table"),
        // Whether a declared position is a Java array, and its component, said of a method's
        // parameter and of a member a built class is filled through. Each is the subtype of its own
        // position relation, and those two are apart because a constructor's arguments have no
        // method row to key a parameter on; the component is one word at two grains, not one fact
        // under two keys.
        Set.of("code_method_parameter_array", "code_write_slot_array"));

    /**
     * Every view the name match finds unioning members that carry one payload column, as
     * {@code view|member,member}, each of one of three kinds, said in its comment. Owed: a set
     * reconstructed because no relation states it once, a supertype this schema owes; only these
     * are debt. Cure: the rule a stored supertype is written from, which is where the union
     * belongs. Name match: no arm projects the shared column as the set's fact, the arms reading
     * it as a filter or for another column of its row; such a row is admitted only where that
     * holds.
     */
    private static final Set<String> RECONSTRUCTIONS = Set.of(
        // Owed: union membership and interface implementation unioned at read time;
        // graphitron_type_member, below, is the stored supertype that cures it.
        "graphql_poly_member|graphql_implements_interface,graphql_union_member",
        // Cure. The rule graphitron_type_member is stored from: the supertype the poly split owes, written
        // as a table at the expanded schema's grain, so its readers stop reconstructing it.
        "graphitron_type_member_rule|graphql_implements_interface,graphql_union_member",
        // Cure. The carriers' tags, authored or configured: the union graphitron_directive_application_arg
        // makes for every coordinate, made here for carriers alone, and stored for the reason the
        // set above gives.
        "graphitron_carrier_directive_rule|graphitron_configured_tag,graphql_directive_application_arg",
        // Cure. A choice's key column per bound table, a primary key's or an index's own column in its own
        // order: a key and an index are catalog facts of different kinds, and the choice reads either
        // by the surface written, stored as the key's column subtype so its readers stop
        // reconstructing it.
        "graphitron_occurrence_ordering_key_column_rule|sql_constraint_column,sql_index_column",
        // Name match, not a reconstruction: the column arms read the tenant column to know which
        // argument binds it, and the parent row arm reads the position of the parent's column in
        // the key its lift batches parents by. No arm projects a column as the set's shared fact.
        "graphitron_occurrence_tenant_slot_rule|graphitron_tenant_column,sql_constraint_column",
        // Name match. A result step reads the last depth's rows with what each hands on: a table's row its table, a
        // pivot's row its field, columns the supertype graphitron_result does not hold.
        "graphitron_result_step_rule|graphitron_result_pivot,graphitron_result_table",
        // Name match. A write's defects read the occurrence's write and reach its @mutation
        // application through the field-keyed write, which is where the application's source is: one
        // write per row, never the two unioned.
        "graphitron_occurrence_identifying_write_entry_defect_rule|graphitron_occurrence_producer_write,graphitron_producer_write");



    @Test
    @DisplayName("the capture tables sharing a payload are exactly the recorded subtype sets")
    void theSubtypeSetsAreExactlyTheRecordedOnes() {
        assertThat(reading().undeclared())
            .as("groups of capture tables carrying the same payload under different keys."
                + " Equality both ways: a set that has gained a member is a sibling nobody"
                + " decided about, and a set that has lost one is a roster row to delete")
            .containsExactlyInAnyOrderElementsOf(SUBTYPE_SETS);
    }

    @Test
    @DisplayName("the views reconstructing a subtype set are exactly the recorded ones")
    void theReconstructionsAreExactlyTheRecordedOnes() {
        assertThat(reading().reconstructions())
            .as("views unioning members of a subtype set and naming its payload. Equality both"
                + " ways: a new one is a supertype somebody skipped writing, and a missing one"
                + " is the day a supertype landed and this row has to go")
            .containsExactlyInAnyOrderElementsOf(RECONSTRUCTIONS);
    }

    /**
     * No set of three or more members is reconstructed anywhere, which is the state the larger
     * supertypes were written to reach. Asserted empty rather than by roster: this is the claim
     * that the wide reconstructions are gone, and a roster would let one back in quietly.
     */
    @Test
    @DisplayName("no view reconstructs a subtype set from three or more of its members")
    void noWideReconstructionSurvives() {
        assertThat(reading().reconstructions().stream()
                .filter(row -> row.split("\\|")[1].split(",").length >= 3).toList())
            .as("views unioning three or more members of one subtype set")
            .isEmpty();
    }

    /**
     * What the schema says, read once for the class, every case asking one schema its questions.
     * {@code undeclared} is the subtype sets whose supertype nobody has written, which is what the
     * roster records: a set whose whole payload is a foreign key into one relation every member points
     * at has its supertype already, and belongs on no roster of what the schema owes.
     *
     * <p>Read off the payload rather than off any list of relations. A set groups because its members
     * carry the same columns outside their own keys, so the converted shape is those very columns, all
     * of them, referencing one relation: the members agree on a spelling and the database holds them
     * to it. The whole payload and not merely some of it, because a reference carrying part of one is
     * a different fact entirely. The retired {@code @error} decode entry and the type-site application
     * relation shared five columns and both pointed three of them at graphql_type_declaration, which
     * is where each was written and not what each is a kind of.
     */
    private record Reading(List<Set<String>> undeclared, Set<String> reconstructions) {}

    private static Reading reading;

    /** The schema's catalog, read once for the whole reading. */
    private static SchemaCatalog catalog;

    private static synchronized Reading reading() {
        if (reading == null) {
            var read = new Reading[1];
            withStore(dsl -> {
                catalog = SchemaCatalog.of(dsl);
                var sets = undeclaredSubtypeSets(dsl);
                read[0] = new Reading(List.copyOf(sets.values()), reconstructions(dsl, sets));
            });
            reading = read[0];
        }
        return reading;
    }

    /**
     * The subtype sets that have no supertype, keyed by payload as {@link #subtypeSets} keys them.
     * A set whose whole payload is a foreign key into one common relation has its supertype already
     * and is not one of these.
     *
     * <p>Both tests read this rather than the raw grouping, and the reconstruction one is why the
     * distinction has to be made here rather than at each caller. A view unioning members of a set
     * that has a supertype is not a supertype somebody skipped writing, because nobody skipped it:
     * it is a projection of a hierarchy that exists, taken because the supertype deliberately does
     * not carry what the reader wants. The element family is the worked example. Its four
     * members share {@code graphql_element}, and a reader holding a coordinate and wanting the
     * field it sits on still has to union the two members that sit on one, because the other two do
     * not and carrying the columns up would put two nullnesses on the supertype to serve half its
     * subtypes. Counting that as debt would put a row on the roster that nobody can ever discharge,
     * which is worse than not counting it: the roster is how a later author decides what to build.
     */
    private static Map<String, Set<String>> undeclaredSubtypeSets(DSLContext dsl) {
        var undeclared = new TreeMap<String, Set<String>>();
        for (var group : subtypeSets(dsl).entrySet()) {
            var payload = Set.of(group.getKey().split(","));
            Set<String> shared = null;
            for (String member : group.getValue()) {
                var referenced = referencedByWholePayload(dsl, member, payload);
                if (shared == null) {
                    shared = referenced;
                } else {
                    shared.retainAll(referenced);
                }
            }
            if (shared == null || shared.isEmpty()) {
                undeclared.put(group.getKey(), group.getValue());
            }
        }
        return undeclared;
    }

    /** The relations {@code relation} references by a foreign key naming every payload column. */
    private static Set<String> referencedByWholePayload(DSLContext dsl, String relation,
                                                        Set<String> payload) {
        var referenced = new TreeSet<String>();
        for (var key : catalog.foreignKeys(relation)) {
            if (key.columns().containsAll(payload)) {
                referenced.add(key.referenced().toLowerCase(Locale.ROOT));
            }
        }
        return referenced;
    }

    /** Capture tables grouped by their payload, keyed by that payload for a readable failure. */
    private static Map<String, Set<String>> subtypeSets(DSLContext dsl) {
        var byPayload = new TreeMap<String, Set<String>>();
        for (String relation : captureTables(dsl)) {
            List<String> payload = payloadOf(dsl, relation);
            if (payload.isEmpty()) {
                continue;
            }
            byPayload.computeIfAbsent(String.join(",", payload), key -> new TreeSet<>()).add(relation);
        }
        byPayload.values().removeIf(members -> members.size() < 2);
        return byPayload;
    }

    /**
     * The confirmed reconstruction sites. Membership comes from {@link ViewReferences}, so an
     * alias sharing a relation's name is not counted as a read of it; the union and the attribute
     * naming come from the stored definition, which is what the engine will actually inline.
     */
    private static Set<String> reconstructions(DSLContext dsl, Map<String, Set<String>> sets) {
        var found = new TreeSet<String>();
        for (String view : views(dsl)) {
            String definition = definitionOf(dsl, view);
            if (definition == null || !definition.toUpperCase(Locale.ROOT).contains("UNION")) {
                continue;
            }
            Set<String> read = ViewReferences.relationsReadBy(dsl, view).stream()
                .map(relation -> relation.toLowerCase(Locale.ROOT))
                .collect(Collectors.toCollection(LinkedHashSet::new));
            for (var entry : sets.entrySet()) {
                var named = new TreeSet<>(entry.getValue());
                named.retainAll(read);
                if (named.size() < 2 || !namesAPayloadColumn(definition, entry.getKey())) {
                    continue;
                }
                found.add(view + "|" + String.join(",", named));
            }
        }
        return found;
    }

    private static boolean namesAPayloadColumn(String definition, String payload) {
        for (String column : payload.split(",")) {
            if (PROVENANCE.contains(column)) {
                continue;
            }
            if (Pattern.compile("\\b" + Pattern.quote(column) + "\\b", Pattern.CASE_INSENSITIVE)
                    .matcher(definition).find()) {
                return true;
            }
        }
        return false;
    }

    private static List<String> captureTables(DSLContext dsl) {
        return ofType("BASE TABLE").stream()
            .map(relation -> relation.toLowerCase(Locale.ROOT))
            .filter(relation -> CAPTURE_FAMILIES.stream().anyMatch(relation::startsWith))
            .sorted()
            .toList();
    }

    private static List<String> ofType(String type) {
        return catalog.tableTypes().entrySet().stream()
            .filter(entry -> entry.getValue().equals(type))
            .map(java.util.Map.Entry::getKey)
            .toList();
    }

    private static List<String> views(DSLContext dsl) {
        return ofType("VIEW").stream()
            .map(view -> view.toLowerCase(Locale.ROOT))
            .sorted()
            .toList();
    }

    /**
     * A relation's facts: its columns outside its own primary key and outside {@link #PROVENANCE},
     * sorted so the grouping key is stable.
     *
     * <p>Provenance is subtracted here rather than tested for afterwards, and the difference is not
     * cosmetic. A set whose whole payload is a foreign key into one relation is a set whose
     * supertype is already written, which is how the four key-to-coordinate maps resolve against
     * {@code graphql_element}. Leaving a column every swept relation carries in the payload hides
     * that recognition behind it, so a family would appear to owe a supertype on the day it gained
     * a mark and sweep. Where a row came from and when it was read are bookkeeping in the same
     * sense, and neither is a fact the relation states.
     */
    private static List<String> payloadOf(DSLContext dsl, String relation) {
        Set<String> key = catalog.primaryKey(relation);
        return catalog.columns(relation).stream()
            .filter(column -> !key.contains(column))
            .filter(column -> !PROVENANCE.contains(column))
            .sorted()
            .toList();
    }

    private static String definitionOf(DSLContext dsl, String view) {
        return catalog.viewDefinition(view);
    }

    /**
     * The thread's store, with each stage's rule file a view in it for the check: a rule kept as a
     * file of its stage's own reads what it reads as surely as a view does.
     */
    private static void withStore(Consumer<DSLContext> body) {
        ThreadConfinedStore.run(dsl -> {
            var files = StageRuleFiles.all();
            StageRuleFiles.withViews(dsl, files, () -> body.accept(dsl));
        });
    }
}
