package no.sikt.graphitron.plan;

import graphql.schema.FieldCoordinates;
import no.sikt.graphitron.command.ConditionCommand;
import no.sikt.graphitron.command.ReachPath;
import no.sikt.graphitron.command.UnitMethodRef;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.model.BodyParam;
import no.sikt.graphitron.rewrite.model.CallParam;
import no.sikt.graphitron.rewrite.model.CallSiteExtraction;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.GeneratedConditionFilter;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.OperationMember;
import no.sikt.graphitron.rewrite.model.OperationMembers;
import no.sikt.graphitron.rewrite.model.OutputField;
import no.sikt.graphitron.model.jooq.TableRef;
import no.sikt.graphitron.rewrite.model.WhereFilter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Produces the condition command relation: one {@link ConditionCommand} row per condition
 * member row, the {@code (coordinate, table)} keys being one key by construction (the member
 * key was minted to mirror this relation's). Membership is the member's presence and the row
 * inputs are the member's payload: {@link OperationMember.Condition.OnReturnTable} carries the
 * coordinate's own-table filter surface. Override suppression stays upstream in
 * {@code FieldBuilder.projectFilters}, which already expresses a suppressed generated filter
 * as absence (an absent member).
 *
 * <p>One identity arm survives where the walk structure genuinely lives elsewhere:
 * {@link ChildField.NestingField} (its children have no {@code fieldsOf} entry, so the
 * producer recurses into the carried {@code nestedFields()}, reading the nested instances'
 * leaf-projected members per the member relation's domain boundary). A nesting type reused
 * from several {@code @table} parents yields the same nested coordinate once per reuse site;
 * the rows are equal by construction (filters resolve against the nested field's own return
 * table) and the producer deduplicates by key, failing hard if two reuse sites ever disagree
 * (the validator's nested-shape comparison enforces the same fact).
 *
 * <p>Every row renders glue and every consumer calls it; the migration dial that once restricted
 * rendering to root rows closed with call-site convergence. One producer-side backstop mirrors a
 * validator rejection (an accepted classification whose emit does not exist must fail loudly
 * before production, never mint a row nobody can render or call): any filter on a single-table
 * interface child coordinate, whose fetcher folds no filters at all.
 */
public final class ConditionCommands {

    private ConditionCommands() {}

    public static ConditionRelation produce(GraphitronSchema schema, String outputPackage) {
        var units = new GeneratedUnits(outputPackage);
        var rows = new LinkedHashMap<String, ConditionCommand>();
        for (var type : schema.types().values()) {
            for (var field : schema.fieldsOf(type.name())) {
                collect(schema, units, field, rows, false);
            }
        }
        return new ConditionRelation(List.copyOf(rows.values()));
    }

    private static void collect(GraphitronSchema schema, GeneratedUnits units,
            GraphitronField field, LinkedHashMap<String, ConditionCommand> rows, boolean nested) {
        // Nested coordinates have no fieldsOf entry; the walk reaches them through the
        // nesting field's own children.
        if (field instanceof ChildField.NestingField nf) {
            for (var nestedField : nf.nestedFields()) {
                collect(schema, units, nestedField, rows, true);
            }
        }
        if (!(field instanceof OutputField out)) {
            return;
        }
        // Flat coordinates read the minted member view; nested instances keep the
        // leaf-projected derivation, the member relation's domain boundary.
        var members = nested
            ? OperationMembers.membersOf(out)
            : schema.operationMembersOf(out.parentTypeName(), out.name());
        var conditions = members.stream()
            .filter(m -> m instanceof OperationMember.Condition)
            .map(m -> (OperationMember.Condition) m)
            .toList();
        if (conditions.isEmpty()) {
            return;
        }
        for (var condition : conditions) {
            switch (condition) {
                case OperationMember.Condition.OnReturnTable own ->
                    addRow(rows, row(out.parentTypeName(), out.name(), own.table(), own.filters(),
                        units.conditionMethod(out.parentTypeName(), out.name())));
            }
        }
    }

    /**
     * Registers a row under its {@code (coordinate, resolvedTable)} key. A key hit from a second
     * nesting reuse site must carry an identical row; anything
     * else means two reuse sites classified the same nested coordinate differently, and one glue
     * method cannot serve both, so production fails hard rather than silently keeping one.
     */
    private static void addRow(LinkedHashMap<String, ConditionCommand> rows, ConditionCommand row) {
        var key = row.coordinate() + "@" + row.table().tableName();
        var existing = rows.putIfAbsent(key, row);
        if (existing != null && !existing.equals(row)) {
            throw new IllegalStateException(
                "condition coordinate '" + key + "' was produced twice with diverging rows; a "
                + "nesting type shared across parents must classify its nested filters "
                + "identically at every reuse site (the validator's nested-shape comparison "
                + "enforces this before production)");
        }
    }

    // ------------------------------------------------------------------------------------------
    // Row construction
    // ------------------------------------------------------------------------------------------

    /**
     * The row's three signature facts are read off every argument value its filters consume, the
     * {@link CallParam}s of generated and authored filters alike: one consumed value that reads
     * the request context, the session or a {@code @nodeId} decode forks the whole row.
     */
    private static ConditionCommand row(String parentTypeName, String fieldName, TableRef table,
            List<WhereFilter> filters, UnitMethodRef glue) {
        return new ConditionCommand(
            FieldCoordinates.coordinates(parentTypeName, fieldName),
            table, glue,
            WhereFilter.anyReadRequestContext(filters),
            WhereFilter.anyReadSession(filters),
            filters.stream().flatMap(f -> f.callParams().stream()).anyMatch(CallParam::decodesNodeId));
    }
}
