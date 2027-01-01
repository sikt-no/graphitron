package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.Public;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every relation the model declares has a registered agreement source, and every coordinate anchor
 * pairs with the attribute relation beside it.
 *
 * <p>Here rather than beside the arms that compare capture against {@code GraphitronSchema}, which
 * is where both of these used to sit. Neither asks the generator anything: one enumerates the
 * generated relations and fails on one nobody registered, the other compares two relations of the
 * store against each other. They were filed with the comparison arms because the registration map
 * they read was declared there, which is a fact about where a field was written rather than about
 * what the case is of.
 *
 * <p>What that cost is the reason for moving them. Both are gates over the schema, and a schema
 * change that trips one is a change someone is making right now; run from the generator's module
 * they answer twenty minutes into a build, where the model's own gates answer in four. The
 * registration map travels with the case that reads it, the comparison arms keeping the fixtures
 * that are genuinely the generator's.
 */
class RelationRegistrationGateTest {

    private static final Map<String, Arm> REGISTRATIONS = registrations();


    /** How a relation's contents are pinned to the model it shadows. */
    private enum Arm { CONTAINMENT, EQUALITY, DERIVED, ORACLE, UNSHADOWED }
    private static Map<String, Arm> registrations() {
        var registrations = new LinkedHashMap<String, Arm>();
        for (String relation : List.of(
            // The element anchors ride their attribute siblings' arm: one walk claims a
            // coordinate and writes both rows, so the containment claim below transfers. The supertype
            // rides the same arm one level up, written by the same claim as the anchor under it.
            "graphql_element",
            "graphql_type_element", "graphql_field_element",
            "graphql_argument_element", "graphql_enum_value_element",
            // The two at-sign productions of the coordinate grammar, on the same terms. Their
            // attribute siblings are graphql_directive and graphql_directive_argument, which are
            // already on this list, and the pairing is asserted beside the other four.
            "graphql_directive_element", "graphql_directive_argument_element",
            "graphql_type", "graphql_type_declaration", "graphql_field", "graphql_argument",
            "graphql_enum_value", "graphql_poly_member",
            // The two arms the poly view unions, which the walk writes directly now. Their
            // agreement is the view's: what GraphitronSchema states is one population, and
            // reading it through graphql_poly_member is reading both.
            "graphql_implements_interface", "graphql_union_member",
            "graphql_root_operation", "graphql_directive",
            "graphql_directive_location", "graphql_directive_argument",
            // One pair where there were ten. The five sites and their five argument relations
            // keyed one fact five ways; both producers now write the coordinate instead.
            "graphql_directive_application", "graphql_directive_application_arg",
            // Written beside the field row in the same walk, so the field coordinate's claim
            // covers it exactly as it covers the field's own attributes.
            "graphitron_field_target")) {
            registrations.put(relation, Arm.CONTAINMENT);
        }
        for (String relation : List.of(
            "sql_schema", "sql_table", "sql_column", "sql_enum_binding", "sql_enum_binding_literal",
            "sql_number_binding",
            "sql_constraint", "sql_constraint_column",
            "sql_primary_key", "sql_referential_constraint", "sql_referential_constraint_column",
            "sql_index",
            "sql_index_column", "sql_table_field", "sql_embeddable_column", "sql_routine", "sql_routine_parameter",
            "sql_node_metadata", "sql_node_key_column", "sql_node_metadata_unreadable",
            "sql_node_legacy_key_column", "sql_node_legacy_key_unreadable",
            "sql_table_record_supertype", "sql_column_record_accessor",
            "store_source", "store_stamp",
            "store_graph",
            "store_graph_supergraph", "store_graph_output", "store_graph_tenant_column",
            "store_graph_max_allowed_page_size",
            "store_graph_outbox", "store_graph_outbox_begin", "store_graph_outbox_role", "store_graph_outbox_payload_entry",
            "store_graph_lint_excluded_type", "store_graph_lint_disabled_rule",
            "store_graph_session_supplied", "store_graph_session_handle", "store_graph_dependency",
            "store_graph_module", "store_graph_module_entry",
            "store_graph_source",
            // The java_ family: the store's rows and the walker's declarations are one parse
            // reduced two ways, pinned in JavaSourceFactsTest beside the source-partitioned
            // lifecycle anchor. Nothing in this class's fixtures reaches them, capture never
            // writing a .java file's declarations.
            "java_file", "java_source_root", "java_class_declaration", "java_method_declaration",
            "java_field_declaration",
            // The federation_ family: what the library answers, pinned by the federation-versions
            // fact document. Nothing GraphitronSchema holds is federation's vocabulary.
            "federation_version", "federation_version_import", "federation_written_version",
            "federation_version_definition", "federation_version_directive_argument")) {
            registrations.put(relation, Arm.EQUALITY);
        }
        // The SDL node entries: one relation per node kind and site, read per document and keyed by the
        // position the node was written at. GraphitronSchema has no counterpart, holding a merged schema where these hold
        // each document as it was parsed, so there is nothing here to agree with. What pins them is
        // GraphQLAstEntriesTest, over a corpus that does not merge: two files declaring one type are two
        // rows, a child names its parent by the position that parent was written at, and the
        // engine's built-in scalars land nowhere.
        for (String relation : List.of(
            "graphql_ast_type_declaration_entry", "graphql_ast_field_definition_entry",
            "graphql_ast_field_argument_entry", "graphql_ast_input_field_entry",
            "graphql_ast_directive_argument_entry",
            "graphql_ast_enum_value_definition_entry", "graphql_ast_implements_entry",
            "graphql_ast_union_member_entry", "graphql_ast_directive_definition_entry",
            "graphql_ast_directive_location_entry", "graphql_ast_schema_definition_entry",
            "graphql_ast_operation_type_definition_entry",
            "graphql_ast_applied_argument_entry", "graphql_ast_value_entry",
            // The decode of a type-site directive application, keyed by the application's own
            // position. GraphitronSchema holds one binding per type where these hold one per
            // application, so two documents binding one type have nothing to agree about here.
            // What pins them is GraphitronAstEntriesTest, over a corpus that binds one type twice.
            "graphitron_ast_table_entry", "graphitron_ast_scalar_type_entry",
            "graphitron_ast_generated_scalar_entry",
            "graphitron_ast_node_entry", "graphitron_ast_node_keycolumn_entry",
            "graphitron_ast_node_legacykeycolumn_entry",
            "graphitron_ast_discriminate_entry", "graphitron_ast_discriminator_entry",
            "graphitron_ast_federation_key_entry",
            "graphitron_ast_federation_key_selection_entry",
            "graphitron_ast_federation_key_segment_entry",
            "graphitron_ast_error_entry", "graphitron_ast_error_handler_entry",
            "graphitron_ast_error_generic_handler_entry", "graphitron_ast_error_database_handler_entry",
            // The decode of a field-site application, on the same terms: keyed by the position of
            // the @ token, so an application repeated on one field is repeated rows here where
            // GraphitronSchema holds one binding per field under an ordinal it assigned.
            "graphitron_ast_connection_entry",
            "graphitron_ast_mutation_entry",
            "graphitron_ast_service_entry",
            "graphitron_ast_routine_entry", "graphitron_ast_outbox_entry",
            "graphitron_ast_pivot_entry",
            "graphitron_ast_voucher_entry", "graphitron_ast_issue_entry", "graphitron_ast_vouched_for_entry",
            // Every Java code reference a document writes, read off the vocabulary's types rather
            // than off a site. Nothing older states the whole of it to agree with; the fact
            // document code-reference.graphqls pins one row per site the vocabulary allows.
            "graphitron_ast_code_reference_entry",
            // A @field's name and a @nodeId's type, read off every site on the same terms: one fact
            // wherever written. GraphitronFieldEntriesTest and GraphitronEnumValueEntriesTest pin
            // them at the sites each one covers, the fact document entry-family at an input value.
            "graphitron_ast_binding_entry", "graphitron_ast_node_id_entry",
            "graphitron_ast_foreign_node_id_entry", "graphitron_ast_foreign_node_id_keycolumn_entry",
            // A @condition's override, read off every site on the same terms. The fact documents
            // condition-filter and code-reference-incomplete-condition pin it at all three sites.
            "graphitron_ast_condition_entry",
            // Every entry of every argMapping, read off the vocabulary's name for one; pinned by the
            // fact document argmapping-pair.graphqls, one mapping per directive that takes one. A
            // string that does not parse instead, pinned by argmapping-unparseable.graphqls. An
            // entry's text, pinned by error-constant-field.graphqls.
            "graphitron_ast_argmapping_pair_entry", "graphitron_ast_argmapping_unparsed_entry",
            "graphitron_ast_argmapping_literal_entry",
            // The path family, read off every application of the two directives that carry a path
            // rather than off a site: the application, every element at its index, one relation per
            // thing an element names, and @referenceFor's participant. GraphitronFieldEntriesTest pins
            // them at a field, the fact document entry-family at an input value.
            "graphitron_ast_reference_entry",
            "graphitron_ast_reference_element_entry",
            "graphitron_ast_reference_key_step_entry",
            "graphitron_ast_reference_table_step_entry",
            "graphitron_ast_reference_for_entry",
            // The same paths composed per field in written order, which capture sees whole.
            "graphitron_ast_field_path_entry",
            // Every written path at its anchor, a field declaration's among them, on the same terms.
            "graphitron_ast_path_entry",
            // Deprecation, which the walk this replaces never captured at all: it recognised the
            // two markers on a parsed registry at the moment a reader asked. GraphitronSchema has
            // no counterpart because there was nothing to shadow, and the docstring convention is
            // graphitron's own, so neither arm of a differential has an oracle to be compared
            // against. What pins them is GraphitronAnchorTest, over a corpus carrying both markers
            // and over the bundled vocabulary, which declares two of its own.
            "graphitron_ast_input_value_deprecated_entry",
            "graphitron_deprecated",
            // And of an enum-value application, the sorting vocabulary read where it was written.
            // Keyed by the position of the @ token like every entry above it, where GraphitronSchema
            // holds one sort specification per enum value, so a value carrying two applications is
            // two rows here and one reading there. GraphitronEnumValueEntriesTest pins them, over a
            // corpus writing each of the three surfaces @order admits and a field list whose
            // elements do not all decode.
            "graphitron_ast_index_entry",
            "graphitron_ast_order_entry", "graphitron_ast_order_field_entry",
            // And of a schema-site application, the one site whose subject is the corpus rather
            // than an element of it. GraphitronSchema holds federation's opt-in as a parsed
            // specification list where these hold what was written, so there is nothing to compare.
            // GraphitronSchemaEntriesTest pins them, over a corpus writing both import spellings
            // and repeating the directive on one schema. The compose entry rides the same terms: the
            // directive it decodes asks for another directive by name, which GraphitronSchema has no
            // word for, and the same test pins both spellings of it.
            "graphitron_ast_link_entry", "graphitron_ast_link_import_entry",
            "graphitron_ast_federation_link_entry",
            "graphitron_ast_compose_directive_entry",
            // What went wrong making a schema out of the documents, as the build's toolchain
            // stated it, at whichever reading stage said so. GraphitronSchema is only ever
            // built from a corpus that made a schema, so it has nothing to say about one that did
            // not. The family's only verdict relation, and unshadowed for that reason rather than
            // by exemption: the walk's own two verdict relations are retired, so there is no
            // oracle arm left here to agree with. The defect documents pin it, one stage each:
            // type-redefined-across-files, type-reference-missing and imported-directive-declared.
            "graphql_schema_problem")) {
            registrations.put(relation, Arm.UNSHADOWED);
        }
        // How far a capture got, which is the run's own record and no fact of any schema, so the
        // walk has nothing to agree with. CaptureCommitsAsItGoesTest pins a reading that stops
        // partway.
        registrations.put("store_graph_progress", Arm.UNSHADOWED);
        // Which gatherer a graph's latest capture last started, the run's own record too; StoreReaderTest
        // and InterruptedCaptureTest pin what it says of a capture that stopped.
        registrations.put("store_graph_capture_position", Arm.UNSHADOWED);
        // Where and why a graph's latest capture failed, the run's own record beside its progress.
        // CaptureCommitsAsItGoesTest pins a capture that throws past the parse, and StoreReaderTest
        // that a read of its graph answers the failure.
        registrations.put("store_graph_capture_failure", Arm.UNSHADOWED);
        // How long the capture spent writing each table, the run's own record as well.
        // WriteTimesTest pins that a graph keeps its latest capture's rows alone.
        registrations.put("store_graph_write", Arm.UNSHADOWED);
        registrations.put("store_graph_write_stage", Arm.UNSHADOWED);
        registrations.put("store_graph_read", Arm.UNSHADOWED);
        // What each file's recipe entry configures for it. GraphitronSchema is built from the
        // registry the configuration already rewrote and keeps no word on which file a tag came
        // from, so there is nothing to agree with. StoreEmittedFederationSchemaPipelineTest pins
        // it through the tags its configured inputs reach the emitted schema with.
        registrations.put("store_graph_source_input", Arm.UNSHADOWED);
        // The ordered classpaths graphs read, their entries in order and which one each graph reads,
        // and the entry versions a classpath's classes were last derived from: the run's own record
        // of what its classes are shared under and when it need not derive them again.
        // WarmStartRefreshTest pins that an unchanged recapture leaves them and a written entry or an
        // order rewrites them, TypeBackingPartitionTest that one order is one classpath.
        registrations.put("code_classpath", Arm.UNSHADOWED);
        registrations.put("code_classpath_entry", Arm.UNSHADOWED);
        registrations.put("code_classpath_reading_entry", Arm.UNSHADOWED);
        registrations.put("code_graph_classpath", Arm.UNSHADOWED);
        // The reading an entry's class exits were last derived from, on the same terms.
        registrations.put("code_entry_exit_reading", Arm.UNSHADOWED);
        registrations.put("code_entry_slot_name_reading", Arm.UNSHADOWED);
        // The version of an entry's classes those readings compare, moved by every write of them:
        // the run's own bookkeeping, which the walk has nothing to agree with. WarmStartRefreshTest
        // pins that a write moves it and a recapture finding the classes as they were does not.
        registrations.put("code_entry_version", Arm.UNSHADOWED);
        // The classfile census: what the compiled classes on the classpath declare, read with no
        // vocabulary from any schema: what an author may name at one directive, admitted by that
        // arm's own rule rather than by a census's. GraphitronSchema has no counterpart because the
        // walk it came from resolved a reference only once an author had written one, where an arm
        // states the candidates whether or not anybody has. What pins it is CodeCaptureTest.
        registrations.put("code_class", Arm.UNSHADOWED);
        registrations.put("code_class_declared_supertype", Arm.UNSHADOWED);
        registrations.put("code_scalar_constant", Arm.UNSHADOWED);
        registrations.put("code_enum_constant", Arm.UNSHADOWED);
        registrations.put("store_class_file", Arm.UNSHADOWED);
        registrations.put("code_class", Arm.UNSHADOWED);
        registrations.put("code_method", Arm.UNSHADOWED);
        registrations.put("code_type", Arm.UNSHADOWED);
        registrations.put("code_type_element", Arm.UNSHADOWED);
        registrations.put("code_type_element_argument", Arm.UNSHADOWED);
        registrations.put("code_read_slot", Arm.UNSHADOWED);
        registrations.put("code_construction", Arm.UNSHADOWED);
        registrations.put("code_constructor", Arm.UNSHADOWED);
        registrations.put("code_write_slot", Arm.UNSHADOWED);
        registrations.put("code_write_slot_array", Arm.UNSHADOWED);
        registrations.put("code_method_parameter", Arm.UNSHADOWED);
        registrations.put("code_method_parameter_array", Arm.UNSHADOWED);
        registrations.put("code_method_exception", Arm.UNSHADOWED);
        registrations.put("code_condition_method", Arm.UNSHADOWED);
        registrations.put("code_external_field_method", Arm.UNSHADOWED);
        registrations.put("code_service_method", Arm.UNSHADOWED);
        registrations.put("code_throwable", Arm.UNSHADOWED);
        registrations.put("code_throwable_supertype", Arm.UNSHADOWED);
        // The entry index: one row per written position, of the nineteen entry kinds,
        // unioned by the pass that derives the anchors. Nothing of GraphitronSchema's to agree
        // with, the walk having no notion of a position that is not a declaration, and its own
        // claims are pinned in AstEntryIndexTest: every arm's positions present, the enclosing
        // element resolved at each depth, and a retired position swept.
        registrations.put("graphql_ast_entry", Arm.DERIVED);
        registrations.put("graphql_ast_element_entry", Arm.DERIVED);
        registrations.put("graphql_ast_directive_application_entry", Arm.DERIVED);
        registrations.put("graphql_element_field", Arm.DERIVED);
        registrations.put("graphitron_tabletype", Arm.DERIVED);
        registrations.put("graphitron_joined_participant", Arm.DERIVED);
        registrations.put("graphitron_joined_interface", Arm.DERIVED);
        registrations.put("graphitron_discriminate_column", Arm.DERIVED);
        registrations.put("graphitron_discriminated_participant", Arm.DERIVED);
        registrations.put("graphitron_shared_table_member", Arm.DERIVED);
        registrations.put("graphitron_off_table_member", Arm.DERIVED);
        registrations.put("graphitron_node", Arm.DERIVED);
        registrations.put("graphitron_node_table", Arm.DERIVED);
        registrations.put("graphitron_key_field_binding", Arm.DERIVED);
        registrations.put("graphitron_entity_key", Arm.DERIVED);
        registrations.put("graphitron_node_served_by_id", Arm.DERIVED);
        registrations.put("graphitron_minted_key", Arm.DERIVED);
        registrations.put("graphitron_voucher_field", Arm.DERIVED);
        registrations.put("graphitron_voucher_marker", Arm.DERIVED);
        registrations.put("graphitron_accept_shape", Arm.DERIVED);
        registrations.put("graphitron_voucher_guard", Arm.DERIVED);
        registrations.put("graphitron_voucher_vouched_for", Arm.DERIVED);
        registrations.put("graphitron_node_keycolumn", Arm.DERIVED);
        registrations.put("graphitron_node_key_is_primary", Arm.DERIVED);
        registrations.put("graphitron_node_key_tier", Arm.DERIVED);
        registrations.put("graphitron_node_own_id_field", Arm.DERIVED);
        registrations.put("graphitron_constructed_node_id", Arm.DERIVED);
        registrations.put("graphitron_constructed_id_type_id", Arm.DERIVED);
        registrations.put("graphitron_constructed_type", Arm.DERIVED);
        registrations.put("graphitron_node_constructed", Arm.DERIVED);
        registrations.put("graphitron_node_constructed_keyed", Arm.DERIVED);
        registrations.put("graphitron_node_key", Arm.DERIVED);
        registrations.put("graphitron_node_key_slot", Arm.DERIVED);
        registrations.put("graphitron_node_key_written", Arm.DERIVED);
        registrations.put("graphitron_node_key_written_column", Arm.DERIVED);
        registrations.put("graphitron_construct_slot_column", Arm.DERIVED);
        registrations.put("graphitron_node_over_table", Arm.DERIVED);
        // The legacy key shape each type id answers to and the rules a stated one breaks, both
        // written by one stage; GraphitronSchema has no word for either, and the node-legacy-key
        // fact documents pin them.
        registrations.put("graphitron_node_legacy_keycolumn", Arm.DERIVED);
        registrations.put("graphitron_node_legacy_key_defect", Arm.DERIVED);
        registrations.put("graphitron_code_reference_site", Arm.DERIVED);
        registrations.put("graphitron_argmapping_site", Arm.DERIVED);
        registrations.put("graphitron_argmapping_entry_call", Arm.DERIVED);
        registrations.put("graphitron_argmapping_step", Arm.DERIVED);
        registrations.put("graphitron_argmapping_pair", Arm.DERIVED);
        registrations.put("graphitron_argmapping_landing", Arm.DERIVED);
        registrations.put("graphitron_argmapping_landing_occurrence", Arm.DERIVED);
        registrations.put("graphitron_argmapping_landing_column", Arm.DERIVED);
        registrations.put("graphitron_argmapping_landing_accessor", Arm.DERIVED);
        registrations.put("graphitron_argmapping_landing_accessor_lookup", Arm.DERIVED);
        registrations.put("graphitron_argmapping_landing_accessor_step", Arm.DERIVED);
        registrations.put("graphitron_argmapping_landing_deferral", Arm.DERIVED);
        registrations.put("graphitron_call_context_key", Arm.DERIVED);
        registrations.put("graphitron_call_context_key_type", Arm.DERIVED);
        registrations.put("graphitron_call_written_parameter", Arm.DERIVED);
        registrations.put("graphitron_federation_link", Arm.DERIVED);
        registrations.put("graphitron_federation_link_authored_import", Arm.DERIVED);
        registrations.put("graphitron_federation_link_import", Arm.DERIVED);
        registrations.put("graphitron_federation_definition", Arm.DERIVED);
        registrations.put("graphitron_directive", Arm.DERIVED);
        registrations.put("graphitron_directive_argument", Arm.DERIVED);
        registrations.put("graphitron_entry_defect_site", Arm.DERIVED);
        registrations.put("graphitron_entry_defect_hint", Arm.DERIVED);
        registrations.put("graphitron_code_reference", Arm.DERIVED);
        registrations.put("graphitron_code_reference_overload", Arm.DERIVED);
        registrations.put("graphitron_code_reference_resolution", Arm.DERIVED);
        // The paths keyed per need, derived from the entries and the catalog; what pins them is the
        // schema's own keys and checks.
        registrations.put("graphitron_join_path_claim", Arm.DERIVED);
        registrations.put("graphitron_join_path_claim_element", Arm.DERIVED);
        registrations.put("graphitron_join_path_key_move", Arm.DERIVED);
        registrations.put("graphitron_field_first_key", Arm.DERIVED);
        registrations.put("graphitron_tenant_fan_out_key", Arm.DERIVED);
        registrations.put("graphitron_field_tenant_fan_out", Arm.DERIVED);
        registrations.put("graphitron_path_need", Arm.DERIVED);
        registrations.put("graphitron_path_need_table", Arm.DERIVED);
        registrations.put("graphitron_path", Arm.DERIVED);
        registrations.put("graphitron_join_path", Arm.DERIVED);
        registrations.put("graphitron_join_path_claimed", Arm.DERIVED);
        registrations.put("graphitron_accessor_path", Arm.DERIVED);
        registrations.put("graphitron_accessor_path_step", Arm.DERIVED);
        registrations.put("graphitron_occurrence_binding_table", Arm.DERIVED);
        registrations.put("graphitron_occurrence_binding_detail_table", Arm.DERIVED);
        registrations.put("graphitron_occurrence_applied_table", Arm.DERIVED);
        registrations.put("graphitron_occurrence_read_scope", Arm.DERIVED);
        registrations.put("graphitron_occurrence_row_input", Arm.DERIVED);
        registrations.put("graphitron_occurrence_row_element", Arm.DERIVED);
        registrations.put("graphitron_occurrence_filter_term", Arm.DERIVED);
        registrations.put("graphitron_occurrence_filter_condition", Arm.DERIVED);
        registrations.put("graphitron_occurrence_condition_signature", Arm.DERIVED);
        registrations.put("graphitron_field_cross_column", Arm.DERIVED);
        registrations.put("graphitron_interface_shared_field", Arm.DERIVED);
        registrations.put("graphitron_occurrence_projection", Arm.DERIVED);
        registrations.put("graphitron_occurrence_inline_call", Arm.DERIVED);
        registrations.put("graphitron_occurrence_provable_member", Arm.DERIVED);
        registrations.put("graphitron_occurrence_absence_column", Arm.DERIVED);
        registrations.put("graphitron_occurrence_absence_value", Arm.DERIVED);
        registrations.put("graphitron_occurrence_nesting_absence", Arm.DERIVED);
        registrations.put("graphitron_tabletype_session", Arm.DERIVED);
        registrations.put("graphitron_occurrence_binding_value", Arm.DERIVED);
        registrations.put("graphitron_occurrence_binding_member", Arm.DERIVED);
        registrations.put("graphitron_occurrence_binding_parameter", Arm.DERIVED);
        registrations.put("graphitron_occurrence_binding_step_parameter", Arm.DERIVED);
        registrations.put("graphitron_occurrence_built_class", Arm.DERIVED);
        registrations.put("graphitron_path_need_object", Arm.DERIVED);
        registrations.put("graphitron_path_need_inherited_claim", Arm.DERIVED);
        registrations.put("graphitron_path_need_followed_claim", Arm.DERIVED);
        registrations.put("graphitron_join_path_step", Arm.DERIVED);
        registrations.put("graphitron_join_path_step_column", Arm.DERIVED);
        registrations.put("graphitron_join_path_step_key", Arm.DERIVED);
        registrations.put("graphitron_join_path_step_primary_key", Arm.DERIVED);
        registrations.put("graphitron_join_path_step_matched_key", Arm.DERIVED);
        registrations.put("graphitron_join_path_step_method", Arm.DERIVED);
        registrations.put("graphitron_join_path_step_routine", Arm.DERIVED);
        registrations.put("graphitron_join_path_step_column_key", Arm.DERIVED);
        registrations.put("graphitron_join_path_step_reach", Arm.DERIVED);
        registrations.put("graphitron_join_path_reach", Arm.DERIVED);
        registrations.put("graphitron_join_path_fan_out", Arm.DERIVED);
        registrations.put("graphitron_occurrence_first_hop", Arm.DERIVED);
        registrations.put("graphitron_join_path_step_parameter", Arm.DERIVED);
        registrations.put("graphitron_join_path_step_parameter_argument", Arm.DERIVED);
        registrations.put("graphitron_join_path_step_parameter_column", Arm.DERIVED);
        registrations.put("graphitron_join_path_step_parameter_pair", Arm.DERIVED);
        registrations.put("graphitron_join_path_stop", Arm.DERIVED);
        registrations.put("graphitron_element", Arm.DERIVED);
        registrations.put("graphitron_type", Arm.DERIVED);
        registrations.put("graphitron_field", Arm.DERIVED);
        registrations.put("graphitron_argument", Arm.DERIVED);
        // The named sets the field and argument levels are staged from. Derived for the reason
        // their targets are, and covered by the same claim: they are views, so a producer cannot
        // fill one without filling what it feeds.
        registrations.put("graphitron_field_authored", Arm.DERIVED);
        registrations.put("graphitron_field_minted", Arm.DERIVED);
        registrations.put("graphitron_argument_authored", Arm.DERIVED);
        registrations.put("graphitron_argument_minted", Arm.DERIVED);
        // The directive grain of the same population and its sets, on the same claim.
        registrations.put("graphitron_directive_application", Arm.DERIVED);
        registrations.put("graphitron_directive_application_arg", Arm.DERIVED);
        registrations.put("graphitron_directive_application_authored", Arm.DERIVED);
        registrations.put("graphitron_configured_tag", Arm.DERIVED);
        registrations.put("graphitron_enum_value", Arm.DERIVED);
        registrations.put("graphitron_enum_value_authored", Arm.DERIVED);
        registrations.put("graphitron_carrier_directive", Arm.DERIVED);
        registrations.put("graphitron_inherited_directive", Arm.DERIVED);
        registrations.put("graphitron_minted_conflict", Arm.DERIVED);
        registrations.put("graphitron_spelled_table", Arm.DERIVED);
        registrations.put("graphitron_spelled_session_member", Arm.DERIVED);
        registrations.put("sql_name_matched_key_column", Arm.DERIVED);
        registrations.put("sql_column_spelling", Arm.DERIVED);
        registrations.put("sql_row_key", Arm.DERIVED);
        registrations.put("sql_referential_constraint_reach", Arm.DERIVED);
        registrations.put("sql_table_reference", Arm.DERIVED);
        registrations.put("graphitron_field_handed_class", Arm.DERIVED);
        registrations.put("graphitron_field_handed_record", Arm.DERIVED);
        registrations.put("graphitron_path_need_claim", Arm.DERIVED);
        registrations.put("graphitron_occurrence_source_claim", Arm.DERIVED);
        registrations.put("graphitron_occurrence_source_claim_table", Arm.DERIVED);
        registrations.put("graphitron_occurrence_source_claim_object", Arm.DERIVED);
        registrations.put("graphitron_type_member", Arm.DERIVED);
        registrations.put("graphitron_scalar_class", Arm.DERIVED);
        registrations.put("graphitron_scalar_enum_literal", Arm.DERIVED);
        registrations.put("graphitron_error_handler_source", Arm.DERIVED);
        registrations.put("graphitron_type_arrival", Arm.DERIVED);
        registrations.put("graphitron_occurrence_input_type", Arm.DERIVED);
        registrations.put("graphitron_occurrence_construct_bound", Arm.DERIVED);
        registrations.put("graphitron_edge", Arm.DERIVED);
        registrations.put("graphitron_connection", Arm.DERIVED);
        registrations.put("graphitron_field_position", Arm.DERIVED);
        registrations.put("graphitron_record_class", Arm.DERIVED);
        registrations.put("graphitron_payload_type", Arm.DERIVED);
        registrations.put("graphitron_payload_data_field", Arm.DERIVED);
        registrations.put("graphitron_type_backing", Arm.DERIVED);
        registrations.put("graphitron_field_getter", Arm.DERIVED);
        registrations.put("graphitron_field_value_source", Arm.DERIVED);
        registrations.put("code_classpath_class", Arm.DERIVED);
        registrations.put("code_class_exit", Arm.DERIVED);
        registrations.put("code_read_slot_name", Arm.DERIVED);
        registrations.put("graphitron_argmapping_match", Arm.DERIVED);
        registrations.put("graphitron_fetcher", Arm.DERIVED);
        registrations.put("graphitron_producer", Arm.DERIVED);
        registrations.put("graphitron_producer_candidate", Arm.DERIVED);
        registrations.put("graphitron_binding_claim", Arm.DERIVED);
        registrations.put("graphitron_binding_claim_container", Arm.DERIVED);
        registrations.put("graphitron_element_slot", Arm.DERIVED);
        registrations.put("graphitron_construct_slot", Arm.DERIVED);
        registrations.put("graphitron_occurrence_slot_fill", Arm.DERIVED);
        registrations.put("graphitron_occurrence_slot_fill_column", Arm.DERIVED);
        registrations.put("graphitron_field_slot_fill_type", Arm.DERIVED);
        registrations.put("graphitron_construct_component", Arm.DERIVED);
        registrations.put("graphitron_construct_parent", Arm.DERIVED);
        registrations.put("graphitron_claim", Arm.DERIVED);
        registrations.put("graphitron_claim_contender", Arm.DERIVED);
        registrations.put("graphitron_condition_parent_keys_fill", Arm.DERIVED);
        registrations.put("graphitron_producer_claim", Arm.DERIVED);
        registrations.put("graphitron_table_shaped_type", Arm.DERIVED);
        registrations.put("graphitron_result", Arm.DERIVED);
        registrations.put("graphitron_result_table", Arm.DERIVED);
        registrations.put("graphitron_result_pivot", Arm.DERIVED);
        registrations.put("graphitron_result_class", Arm.DERIVED);
        registrations.put("graphitron_type_schema_reach", Arm.DERIVED);
        registrations.put("graphitron_type_published", Arm.DERIVED);
        registrations.put("graphitron_reader", Arm.DERIVED);
        registrations.put("graphitron_producer_mutation", Arm.DERIVED);
        registrations.put("graphitron_producer_write", Arm.DERIVED);
        registrations.put("graphitron_outbox_named_table", Arm.DERIVED);
        registrations.put("graphitron_outbox_target", Arm.DERIVED);
        registrations.put("graphitron_outbox_target_fault", Arm.DERIVED);
        registrations.put("graphitron_outbox_routine_target", Arm.DERIVED);
        registrations.put("graphitron_tenant_column", Arm.DERIVED);
        registrations.put("graphitron_assert_type", Arm.DERIVED);
        registrations.put("graphitron_assert_type_node", Arm.DERIVED);
        registrations.put("graphitron_assert_type_condition", Arm.DERIVED);
        registrations.put("graphitron_occurrence_producer_empty", Arm.DERIVED);
        registrations.put("graphitron_occurrence_connection", Arm.DERIVED);
        registrations.put("graphitron_occurrence_connection_part", Arm.DERIVED);
        registrations.put("graphitron_occurrence_binding_tenant", Arm.DERIVED);
        registrations.put("graphitron_occurrence_fan_out", Arm.DERIVED);
        registrations.put("graphitron_occurrence_tenant_named", Arm.DERIVED);
        registrations.put("graphitron_occurrence_tenant_slot", Arm.DERIVED);
        registrations.put("graphitron_occurrence_tenant_slot_authored", Arm.DERIVED);
        registrations.put("graphitron_occurrence_tenant_slot_node_id_key", Arm.DERIVED);
        registrations.put("graphitron_occurrence_optional", Arm.DERIVED);
        registrations.put("graphitron_occurrence_argument_step", Arm.DERIVED);
        registrations.put("graphitron_outbox_message", Arm.DERIVED);
        registrations.put("graphitron_outbox_payload_key", Arm.DERIVED);
        registrations.put("graphitron_outbox_written_key", Arm.DERIVED);
        registrations.put("graphitron_outbox_key", Arm.DERIVED);
        registrations.put("graphitron_outbox_context", Arm.DERIVED);
        registrations.put("graphitron_outbox_context_applied", Arm.DERIVED);
        registrations.put("graphitron_outbox_context_continuation", Arm.DERIVED);
        registrations.put("graphitron_producer_routine", Arm.DERIVED);
        registrations.put("graphitron_producer_service", Arm.DERIVED);
        registrations.put("graphitron_service_holder", Arm.DERIVED);
        registrations.put("graphitron_occurrence_binding", Arm.DERIVED);
        registrations.put("graphitron_occurrence_column", Arm.DERIVED);
        registrations.put("graphitron_occurrence_column_read", Arm.DERIVED);
        registrations.put("graphitron_occurrence_nesting", Arm.DERIVED);
        registrations.put("graphitron_occurrence_call", Arm.DERIVED);
        registrations.put("graphitron_occurrence_call_candidate", Arm.DERIVED);
        registrations.put("graphitron_occurrence_call_method", Arm.DERIVED);
        registrations.put("graphitron_occurrence_call_declared_parameter", Arm.DERIVED);
        registrations.put("graphitron_occurrence_call_declared_parameter_class", Arm.DERIVED);
        registrations.put("graphitron_occurrence_list_element", Arm.DERIVED);
        registrations.put("graphitron_occurrence_overridden", Arm.DERIVED);
        registrations.put("graphitron_occurrence_taken", Arm.DERIVED);
        registrations.put("graphitron_occurrence_list_element_defect", Arm.DERIVED);
        registrations.put("graphitron_occurrence_condition", Arm.DERIVED);
        registrations.put("graphitron_occurrence_expression", Arm.DERIVED);
        registrations.put("graphitron_occurrence_pivot", Arm.DERIVED);
        registrations.put("graphitron_occurrence_pivot_slot", Arm.DERIVED);
        registrations.put("graphitron_occurrence_handed_lookup", Arm.DERIVED);
        registrations.put("graphitron_occurrence_lookup_key", Arm.DERIVED);
        registrations.put("graphitron_occurrence_lookup_key_landing", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id_carried", Arm.DERIVED);
        registrations.put("graphitron_field_many", Arm.DERIVED);
        registrations.put("graphitron_occurrence_input_order", Arm.DERIVED);
        registrations.put("graphitron_sort_enum", Arm.DERIVED);
        registrations.put("graphitron_order_input", Arm.DERIVED);
        registrations.put("graphitron_occurrence_column_conversion", Arm.DERIVED);
        registrations.put("graphitron_occurrence_binding_extraction", Arm.DERIVED);
        registrations.put("graphitron_occurrence_identifying_key_column", Arm.DERIVED);
        registrations.put("graphitron_occurrence_handed_order", Arm.DERIVED);
        registrations.put("graphitron_occurrence_ordering_choice", Arm.DERIVED);
        registrations.put("graphitron_occurrence_ordering_choice_value", Arm.DERIVED);
        registrations.put("graphitron_occurrence_ordering", Arm.DERIVED);
        registrations.put("graphitron_occurrence_ordering_index", Arm.DERIVED);
        registrations.put("graphitron_occurrence_ordering_key", Arm.DERIVED);
        registrations.put("graphitron_occurrence_ordering_key_hop", Arm.DERIVED);
        registrations.put("graphitron_occurrence_ordering_key_hop_key", Arm.DERIVED);
        registrations.put("graphitron_occurrence_ordering_key_hop_matched", Arm.DERIVED);
        registrations.put("graphitron_occurrence_ordering_key_hop_pair", Arm.DERIVED);
        registrations.put("graphitron_occurrence_ordering_key_landing", Arm.DERIVED);
        registrations.put("graphitron_occurrence_ordering_key_column", Arm.DERIVED);
        registrations.put("graphitron_occurrence_ordering_completion", Arm.DERIVED);
        registrations.put("graphitron_occurrence_input_order_key", Arm.DERIVED);
        registrations.put("graphitron_occurrence_call_parameter_pair", Arm.DERIVED);
        registrations.put("graphitron_argmapping_landing_key_column", Arm.DERIVED);
        registrations.put("graphitron_occurrence_call_parameter", Arm.DERIVED);
        registrations.put("graphitron_occurrence_participant", Arm.DERIVED);
        registrations.put("graphitron_occurrence_call_argument", Arm.DERIVED);
        registrations.put("graphitron_occurrence_call_parameter_defect", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id_several_types", Arm.DERIVED);
        registrations.put("graphitron_occurrence_foreign_node_id", Arm.DERIVED);
        registrations.put("graphitron_occurrence_foreign_node_id_column", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id_type", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id_type_over_table", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id_type_constructed", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id_slot", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id_slot_parameter", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id_slot_step_parameter", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id_slot_projection", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id_slot_member", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id_slot_record", Arm.DERIVED);
        registrations.put("graphitron_occurrence_value_place", Arm.DERIVED);
        registrations.put("graphitron_occurrence_service_record", Arm.DERIVED);
        registrations.put("graphitron_occurrence_value_slot", Arm.DERIVED);
        registrations.put("graphitron_occurrence_value_slot_parameter", Arm.DERIVED);
        registrations.put("graphitron_occurrence_value_slot_member", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id_slot_record_column", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id_slot_call", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id_parameter_defect", Arm.DERIVED);
        registrations.put("graphitron_occurrence_node_id_shape", Arm.DERIVED);
        registrations.put("graphitron_occurrence_producer", Arm.DERIVED);
        registrations.put("graphitron_occurrence_source_key", Arm.DERIVED);
        registrations.put("graphitron_occurrence_source_key_subject", Arm.DERIVED);
        registrations.put("graphitron_occurrence_source_key_accessor", Arm.DERIVED);
        registrations.put("graphitron_occurrence_source_key_column", Arm.DERIVED);
        registrations.put("graphitron_occurrence_lift", Arm.DERIVED);
        registrations.put("graphitron_occurrence_lift_slot", Arm.DERIVED);
        registrations.put("graphitron_occurrence_lift_table", Arm.DERIVED);
        registrations.put("graphitron_occurrence_lift_column", Arm.DERIVED);
        registrations.put("graphitron_occurrence_read", Arm.DERIVED);
        registrations.put("graphitron_occurrence_source_key_candidate", Arm.DERIVED);
        registrations.put("graphitron_occurrence_producer_service", Arm.DERIVED);
        registrations.put("graphitron_occurrence_mutation_writer", Arm.DERIVED);
        registrations.put("graphitron_occurrence_producer_node", Arm.DERIVED);
        registrations.put("graphitron_occurrence_held_read", Arm.DERIVED);
        registrations.put("graphitron_occurrence_held_value", Arm.DERIVED);
        registrations.put("graphitron_held_class_supertype", Arm.DERIVED);
        registrations.put("graphitron_occurrence_reader", Arm.DERIVED);
        registrations.put("graphitron_occurrence_table_facets", Arm.DERIVED);
        registrations.put("graphitron_occurrence_producer_routine", Arm.DERIVED);
        registrations.put("graphitron_occurrence_producer_write", Arm.DERIVED);
        registrations.put("graphitron_occurrence_producer_cardinality", Arm.DERIVED);
        registrations.put("graphitron_occurrence_producer_write_returning", Arm.DERIVED);
        registrations.put("graphitron_occurrence_identifying_write_key", Arm.DERIVED);
        registrations.put("graphitron_occurrence_identifying_write_column", Arm.DERIVED);
        registrations.put("graphitron_occurrence_identifying_write_overlap", Arm.DERIVED);
        registrations.put("graphitron_occurrence_identifying_write_clause", Arm.DERIVED);
        registrations.put("graphitron_occurrence_identifying_write", Arm.DERIVED);
        registrations.put("graphitron_occurrence_identifying_write_null_clear", Arm.DERIVED);
        registrations.put("graphitron_occurrence_producer_result", Arm.DERIVED);
        registrations.put("graphitron_occurrence_producer_connection", Arm.DERIVED);
        registrations.put("graphitron_occurrence_producer_facet", Arm.DERIVED);
        registrations.put("graphitron_occurrence_producer_facet_filter", Arm.DERIVED);
        registrations.put("graphitron_errors_field", Arm.DERIVED);
        registrations.put("graphitron_producer_outcome", Arm.DERIVED);
        registrations.put("graphitron_occurrence", Arm.DERIVED);
        registrations.put("graphitron_occurrence_chain", Arm.DERIVED);
        registrations.put("graphitron_occurrence_source", Arm.DERIVED);
        registrations.put("graphitron_occurrence_source_table", Arm.DERIVED);
        registrations.put("graphitron_occurrence_source_object", Arm.DERIVED);
        registrations.put("graphitron_path_element_key", Arm.DERIVED);
        registrations.put("graphitron_path_element_written_key", Arm.DERIVED);
        registrations.put("graphitron_participant_reference_reach", Arm.DERIVED);
        registrations.put("graphitron_participant_detail_join", Arm.DERIVED);
        registrations.put("graphitron_occurrence_page_resident", Arm.DERIVED);
        registrations.put("graphitron_path_element_written_primary_key", Arm.DERIVED);
        registrations.put("graphitron_path_element_inferred_key", Arm.DERIVED);
        registrations.put("graphitron_path_element_matched_key", Arm.DERIVED);
        registrations.put("graphitron_path_element_table", Arm.DERIVED);
        registrations.put("graphitron_path_element_unresolved", Arm.DERIVED);
        registrations.put("graphitron_path_element_routine", Arm.DERIVED);
        registrations.put("graphitron_routine_result", Arm.DERIVED);
        registrations.put("graphitron_facet_binding", Arm.DERIVED);
        registrations.put("graphitron_connection_facet", Arm.DERIVED);
        registrations.put("graphitron_connection_carrier", Arm.DERIVED);
        registrations.put("graphitron_minted_coinage", Arm.DERIVED);
        registrations.put("graphitron_type_minted_candidate", Arm.DERIVED);
        registrations.put("graphitron_field_minted_candidate", Arm.DERIVED);
        registrations.put("graphitron_argument_minted_candidate", Arm.DERIVED);
        registrations.put("graphitron_argument_reachable_input", Arm.DERIVED);
        registrations.put("code_delivery_container", Arm.UNSHADOWED);
        registrations.put("code_contract_slot", Arm.UNSHADOWED);
        registrations.put("code_tuple_class", Arm.UNSHADOWED);
        registrations.put("code_jooq_class", Arm.UNSHADOWED);
        registrations.put("graphitron_call_parameter_table", Arm.DERIVED);
        registrations.put("graphitron_connection_position", Arm.UNSHADOWED);
        registrations.put("graphitron_outbox_carriable_class", Arm.UNSHADOWED);
        registrations.put("graphitron_outbox_scope_member", Arm.UNSHADOWED);
        registrations.put("graphitron_argmapping_site_kind", Arm.UNSHADOWED);
        registrations.put("graphitron_argmapping_admission", Arm.UNSHADOWED);
        registrations.put("graphitron_argmapping_candidate", Arm.DERIVED);
        registrations.put("graphitron_session_handle", Arm.DERIVED);
        registrations.put("graphitron_root_routine_head", Arm.DERIVED);
        registrations.put("graphitron_session_handle_member", Arm.DERIVED);
        // The defect collapse. UNSHADOWED because the model it would be compared against
        // states no defect population at all: the walk threw, and a thrown error is not a
        // row anything can be held to. What pins it is the entry-defect fact documents.
        registrations.put("graphitron_entry_defect", Arm.UNSHADOWED);
        // The supertype over the defect subtypes, on the same terms: its rows are derived from
        // theirs, and the fact documents claim them beside the subtype rows.
        registrations.put("graphitron_defect", Arm.UNSHADOWED);
        // A defect's detail, at the defect's key, written in the same staged merge, on the same terms.
        registrations.put("graphitron_defect_detail", Arm.UNSHADOWED);
        // A rule over the configuration, the classpath reading and the source walk, stored by the
        // classpath gatherer's stale-modules stage; StaleModuleTest states it.
        registrations.put("graphitron_module_defect", Arm.DERIVED);
        // Rules over the configuration and the catalog, stored by the tenant-columns and configuration
        // stages; the configuration-defect fact documents state them.
        registrations.put("graphitron_configuration_defect", Arm.DERIVED);
        registrations.put("graphitron_tenant_column_match", Arm.DERIVED);
        registrations.put("graphitron_suppressed_defect_code", Arm.DERIVED);
        registrations.put("graphitron_lint_excluded_element", Arm.DERIVED);
        // The entry-grain detail of the same collapse, on the same terms.
        registrations.put("graphitron_entry_defect_claim", Arm.UNSHADOWED);
        registrations.put("graphitron_entry_defect_member", Arm.UNSHADOWED);
        registrations.put("graphitron_entry_defect_key_column", Arm.UNSHADOWED);
        registrations.put("graphitron_entry_defect_table", Arm.UNSHADOWED);
        registrations.put("graphitron_entry_defect_column", Arm.UNSHADOWED);
        registrations.put("graphitron_entry_defect_path_step", Arm.UNSHADOWED);
        registrations.put("graphitron_claim_kind", Arm.UNSHADOWED);
        registrations.put("graphitron_generated_scalar_component", Arm.UNSHADOWED);
        registrations.put("graphitron_claim_inclusion", Arm.UNSHADOWED);
        registrations.put("graphitron_defect_type", Arm.UNSHADOWED);
        registrations.put("graphitron_occurrence_source_precedence", Arm.UNSHADOWED);
        registrations.put("graphitron_path_need_precedence", Arm.UNSHADOWED);
        // The diagnostics union view is a pure re-projection of its five arms, so its agreement
        // is vacuous by construction; the arm-specific derived columns are pinned by
        // DiagnosticFactsTest against their Java spellings.
        registrations.put("diagnostic", Arm.DERIVED);
        // The schema's self-description, the meta_ family: views over row values authored in the DDL itself,
        // so capture never writes them and agreement with the walk is vacuous by construction.
        // Their anchors are the roster gates in FactSchemaGateTest, which close the family rows
        // against the observed relations in both directions on every build, and the roster gates
        // in no.sikt.graphitron.model.FamilyRosterGateTest, which close the two page rosters the
        // same way. meta_relation_reference is derived in the narrower sense as well: its rows
        // are the engine's own declared foreign keys, so nothing authored can disagree with them.
        registrations.put("meta_family", Arm.DERIVED);
        registrations.put("meta_family_headline", Arm.DERIVED);
        registrations.put("meta_family_bridge", Arm.DERIVED);
        registrations.put("meta_prefixless_relation", Arm.DERIVED);
        registrations.put("meta_relation_family", Arm.DERIVED);
        registrations.put("meta_relation_reference", Arm.DERIVED);
        // The declaration rosters sit in the same family as tables whose rows an INSERT in the
        // DDL supplies, so capture never writes them either. Their anchors are the DDL's own
        // keys, foreign keys and CHECK constraints, the declaration gates in
        // no.sikt.graphitron.model.MetaDeclarationGateTest (which close the undeclared roster,
        // the comment echo, the corpus agreement, the key-shape match and the view-ownership
        // rule against the observed schema), and the class gates in FactSchemaGateTest, which
        // hold every meta_gatherer and meta_stage row to a class that exists.
        registrations.put("meta_corpus", Arm.DERIVED);
        registrations.put("meta_gatherer", Arm.DERIVED);
        registrations.put("meta_gatherer_corpus", Arm.DERIVED);
        registrations.put("meta_gatherer_dependency", Arm.DERIVED);
        registrations.put("meta_grain", Arm.DERIVED);
        registrations.put("meta_relation", Arm.DERIVED);
        registrations.put("meta_stage", Arm.DERIVED);
        registrations.put("meta_stage_write", Arm.DERIVED);
        registrations.put("meta_stage_dependency", Arm.DERIVED);
        registrations.put("meta_stage_write_kind", Arm.DERIVED);
        registrations.put("meta_stated_relation", Arm.DERIVED);
        // The lint vocabulary, on the meta_ rosters' terms: rows this file supplies, so there
        // is no gatherer whose reading could be compared against anything. What pins it is
        // LintRuleCatalogueTest, against the enum the rows state.
        registrations.put("lint_rule", Arm.DERIVED);
        // The findings the store decides, staged by the lint-findings stage from a rule file per
        // lint rule, with their messages and fixes: pinned by the fact documents that claim them
        // and by LintRuleCasesTest. The walk kept no row, so there is no second population.
        registrations.put("lint_finding_entry", Arm.DERIVED);
        registrations.put("javac_diagnostic", Arm.ORACLE);
        registrations.put("rejection_validation_error", Arm.ORACLE);
        registrations.put("rejection_validation_error_directive", Arm.ORACLE);
        registrations.put("lint_finding", Arm.ORACLE);
        registrations.put("lint_finding_fix", Arm.ORACLE);
        registrations.put("lint_finding_fix_edit", Arm.ORACLE);
        registrations.put("lint_finding_reported", Arm.ORACLE);
        registrations.put("lint_finding_reported_location", Arm.ORACLE);
        registrations.put("build_warning_no_rule", Arm.ORACLE);
        return Map.copyOf(registrations);
    }
    @Test
    @DisplayName("every generated relation has a registered agreement source")
    void everyRelationIsRegistered() {
        var unregistered = new ArrayList<String>();
        for (var table : Public.PUBLIC.getTables()) {
            String relation = table.getName().toLowerCase(Locale.ROOT);
            if (!REGISTRATIONS.containsKey(relation)) {
                unregistered.add(relation);
            }
        }
        assertThat(unregistered)
            .as("relations with no registered agreement source; register one rather than skipping")
            .isEmpty();
        assertThat(REGISTRATIONS.keySet())
            .as("registrations for relations the DDL no longer declares")
            .allSatisfy(relation -> assertThat(Public.PUBLIC.getTables().stream()
                .anyMatch(t -> t.getName().equalsIgnoreCase(relation))).isTrue());
    }
}
