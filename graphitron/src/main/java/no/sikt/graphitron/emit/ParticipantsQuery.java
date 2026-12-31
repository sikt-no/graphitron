package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE_SESSION;
import static org.jooq.impl.DSL.concat;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.selectOne;

/**
 * The participants on tables of their own a field over them reads, a root or a child alike, as the store
 * states them: each in rank order ({@code graphitron_occurrence_participant.participant_rank}) with its
 * table and the condition method that table has ({@code graphitron_occurrence_condition_signature}),
 * how its rows are selected, the table it is bound to as the store names it, {@code schema.table}, and
 * the node-id arguments the participants decode as more than one node
 * type. Where a field reads from is no part of it: a root reads each table whole, a child from its
 * parents' keys along each participant's lift.
 */
public record ParticipantsQuery(List<Member> members, List<RootQuery.Dispatch> dispatches) {
    public ParticipantsQuery {
        members = List.copyOf(members);
        dispatches = List.copyOf(dispatches);
    }

    /**
     * One participant: its type, table and that table's condition method ({@code branch}), how its rows
     * are selected ({@code typed}), and the table it is bound to as the store names it, {@code schema.table}.
     */
    public record Member(RootQuery.Branch branch, PageValues.Typed typed, String bound) {
        public Member {
            Objects.requireNonNull(branch, "branch");
            Objects.requireNonNull(typed, "typed");
            Objects.requireNonNull(bound, "bound");
            if (!branch.typeName().equals(typed.typeName())) {
                throw new IllegalArgumentException("a participant is selected as itself: " + branch.typeName());
            }
        }

        /** The participant's type name. */
        public String typeName() {
            return branch.typeName();
        }
    }

    /** Each participant's type, table and condition method, in rank order. */
    public List<RootQuery.Branch> branches() {
        return members.stream().map(Member::branch).toList();
    }

    /** How each participant's rows are selected, in rank order. */
    public List<PageValues.Typed> typed() {
        return members.stream().map(Member::typed).toList();
    }

    /** Each participant by the table it is bound to, {@code schema.table}, in rank order. */
    public java.util.Map<String, RootQuery.Branch> byBound() {
        var out = new LinkedHashMap<String, RootQuery.Branch>();
        members.forEach(member -> out.put(member.bound(), member.branch()));
        return out;
    }

    /** The participants on tables of their own of the occurrence at {@code coordinate}, none where it has none. */
    static ParticipantsQuery read(StoreHandle store, String coordinate) {
        var x = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var cs = GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
        var ts = GRAPHITRON_TABLETYPE_SESSION;
        var members = new ArrayList<Member>();
        var typeByBound = new LinkedHashMap<String, String>();
        store.dsl()
            .select(x.PARTICIPANT_TYPE, x.TABLE_SOURCE_NAME, x.TABLE_SCHEMA, x.TABLE_NAME,
                cs.TAKES_CONTEXT, cs.TAKES_SESSION, cs.TAKES_PARENT_KEYS,
                field(exists(selectOne().from(ts).where(ts.GRAPH_NAME.eq(x.GRAPH_NAME),
                    ts.TYPE_NAME.eq(x.PARTICIPANT_TYPE)))))
            .from(x)
            .leftJoin(cs).on(cs.GRAPH_NAME.eq(x.GRAPH_NAME), cs.COORDINATE.eq(x.COORDINATE),
                cs.BOUND.eq(concat(x.TABLE_SCHEMA, inline("."), x.TABLE_NAME)))
            .where(x.GRAPH_NAME.eq(store.graphName()), x.COORDINATE.eq(coordinate), x.RECOGNIZED_BY.eq("TABLE"))
            .orderBy(x.PARTICIPANT_RANK)
            .forEach(row -> {
                // A participant's table is a catalog table, by its row's foreign key.
                var table = Objects.requireNonNull(RootQuery.tableRef(store, row.value2(), row.value3(), row.value4()),
                    "participant table");
                var condition = row.value5() == null ? null
                    : new RootQuery.Signature(row.value5(), row.value6(), row.value7());
                members.add(new Member(new RootQuery.Branch(row.value1(), table, condition),
                    new PageValues.Typed(row.value1(), Boolean.TRUE.equals(row.value8())),
                    row.value3() + "." + row.value4()));
                typeByBound.put(row.value3() + "." + row.value4(), row.value1());
            });
        return new ParticipantsQuery(members, RootQuery.dispatches(store, coordinate, typeByBound));
    }
}
