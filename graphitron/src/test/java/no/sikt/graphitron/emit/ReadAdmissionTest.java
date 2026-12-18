package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.ParameterizedTypeName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_DEFECT_DETAIL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * {@link ReadAdmission}'s answer: which reads over participants a discriminator tells apart
 * the store loads, at a root and under an object, read off {@code scenarios/discriminated-child-connection},
 * {@code scenarios/discriminated-child-connection-routed},
 * {@code scenarios/discriminated-child-connection-tenant-routed}, {@code defects/voucher-guard-refusals}
 * and {@code scenarios/discriminated-root-lookups}.
 */
@PipelineTier
class ReadAdmissionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void aChildConnectionWhoseLiftStartsAtItsHopIsAdmitted() {
        Map<String, ReadAdmission.Verdict> verdicts = FACTS.read("scenarios/discriminated-child-connection",
            graph -> ReadAdmission.read(graph.handle()));
        var events = verdicts.get("Stream.events");
        assertThat(events.admitted()).as("a connection over participants with tables of their own").isTrue();
        assertThat(events.root()).isFalse();
        assertThat(verdicts.get("Film.contents").admitted())
            .as("a connection whose participants share their table").isTrue();
    }

    @Test
    void aChildConnectionWhoseConditionsAreOnTheSharedTableIsAdmitted() {
        var verdicts = FACTS.read("scenarios/discriminated-child-connection",
            graph -> ReadAdmission.read(graph.handle()));
        assertThat(verdicts.get("Stream.eventsWhere").admitted())
            .as("a field's own @condition, an argument's, an input field's, a compared column and a path's call,"
                + " all on the table the participants share")
            .isTrue();
        assertThat(verdicts.get("Stream.eventsOfBatch").admitted())
            .as("a condition taking the batch's keys, the parent table's primary key the page holds them by")
            .isTrue();
    }

    @Test
    void aLoadedChildCallsTheConditionMethodItsSharedTableHas() {
        var loads = FACTS.read("scenarios/discriminated-child-connection",
            graph -> ChildLoadQuery.read(graph.handle()));
        var where = loads.loadFor("Stream", "eventsWhere").orElseThrow();
        assertThat(where.page().condition()).isEqualTo(new RootQuery.Signature(false, false, false));
        assertThat(loads.loadFor("Stream", "eventsOfBatch").orElseThrow().page().condition())
            .isEqualTo(new RootQuery.Signature(false, false, true));
        assertThat(loads.loadFor("Stream", "events").orElseThrow().page().condition())
            .as("a field filtering nothing calls no condition").isNull();
    }

    @Test
    void aConnectionRoutedByAParentColumnItsKeyDoesNotReadStaysOnTheWalk() {
        var verdict = FACTS.read("scenarios/tenant-row-routes",
            graph -> ReadAdmission.read(graph.handle()).get("FilmEndorsement.inventoriesConnection"));
        assertThat(verdict.admitted()).isFalse();
        assertThat(verdict.exclusion()).isEqualTo(ReadAdmission.Exclusion.TENANT_SLOT);
    }

    @Test
    void aListChildIsNoConnectionAndStaysOnTheWalk() {
        var verdict = FACTS.read("scenarios/discriminated-child-connection",
            graph -> ReadAdmission.read(graph.handle()).get("Film.contentList"));
        assertThat(verdict.admitted()).isFalse();
        assertThat(verdict.exclusion()).isEqualTo(ReadAdmission.Exclusion.NOT_A_CONNECTION);
    }

    @Test
    void theChildLoadsAreTheAdmittedChildrenKeyedOnTheirParentAndCorrelatedByTheirHop() {
        var loads = FACTS.read("scenarios/discriminated-child-connection",
            graph -> ChildLoadQuery.read(graph.handle()));
        assertThat(loads.coordinates()).containsExactlyInAnyOrder("Stream.events", "Stream.eventsWhere",
            "Stream.eventsOfBatch", "Film.contents", "Stream.rows", "EventRow.sameStream", "EventRow.streams");
        // A path opening on a condition starts at the key's own table and joins on by the condition.
        var sameStream = loads.loadFor("EventRow", "sameStream").orElseThrow();
        assertThat(sameStream.anchor().tableName()).isEqualTo("jti_event");
        assertThat(sameStream.hops()).singleElement().satisfies(hop -> {
            assertThat(hop.pairs()).isEmpty();
            assertThat(hop.methods()).extracting(RootQuery.JoinMethod::methodName).containsExactly("sameStream");
        });
        // A key the parent holds the foreign key of binds at the target's own column, with no hop after it.
        var streams = loads.loadFor("EventRow", "streams").orElseThrow();
        assertThat(streams.parentTable().tableName()).isEqualTo("jti_event");
        assertThat(streams.anchor().tableName()).isEqualTo("jti_event_stream");
        assertThat(streams.hops()).isEmpty();
        assertThat(streams.correlation()).extracting(c -> c.key().sqlName(), c -> c.base().sqlName())
            .containsExactly(tuple("stream_id", "stream_id"));
        assertThat(loads.loadFor("Stream", "rows").orElseThrow().page().selection())
            .as("a plain child selects its one type's projection").isEqualTo(new PageValues.Projected("EventRow", false));
        assertThat(loads.excluded()).containsEntry("Film.contentList",
            ReadAdmission.Exclusion.NOT_A_CONNECTION);
        var events = loads.loadFor("Stream", "events").orElseThrow();
        assertThat(events.page().table().tableName()).isEqualTo("jti_event");
        assertThat(events.page().selection().projectedTypes()).containsExactlyInAnyOrder("Plain", "Note", "Badge");
        assertThat(events.frame().parent().orElseThrow().key()).extracting(FrameQuery.KeyColumn::sqlName)
            .containsExactly("stream_id");
        assertThat(events.page().order()).as("read in the field's default order").isNotEmpty();
        assertThat(events.parentTable().tableName()).isEqualTo("jti_event_stream");
        assertThat(events.correlation())
            .extracting(c -> c.key().sqlName(), c -> c.base().sqlName())
            .containsExactly(tuple("stream_id", "stream_id"));
        var contents = loads.loadFor("Film", "contents").orElseThrow();
        assertThat(contents.frame().parent().orElseThrow().key()).extracting(FrameQuery.KeyColumn::sqlName)
            .containsExactly("film_id");
        assertThat(contents.correlation())
            .extracting(c -> c.key().sqlName(), c -> c.base().sqlName())
            .containsExactly(tuple("film_id", "film_id"));
    }

    private static final FrameConnections.Routing ROUTING = new FrameConnections.Routing(
        ClassName.get("g", "OwnedConnections"), ClassName.get("g", "ConnectionKey"),
        ClassName.get("g", "ClientException"), ClassName.get("g", "NodeIdEncoder"),
        ClassName.get("g", "OwnedConnections").nestedClass("VouchedSet"), ClassName.get("g.util", "EntityFetcherDispatch"),
        type -> "admit" + type + "Voucher");

    @Test
    void aChildConnectionTheStoreRoutesByItsVoucherIsAdmittedAndLoadedOnTheVouchedSet() {
        var verdicts = FACTS.read("scenarios/discriminated-child-connection-routed",
            graph -> ReadAdmission.read(graph.handle()));
        assertThat(verdicts.get("Stream.events").admitted())
            .as("a connection marked @requiresVoucher on the accepting type, which the store states ROUTED").isTrue();
        assertThat(verdicts.get("Archive.events").admitted())
            .as("the near miss: a type marked @requiresVoucher, whose connection inherits the key handed down").isTrue();

        var loads = FACTS.read("scenarios/discriminated-child-connection-routed",
            graph -> ChildLoadQuery.read(graph.handle()));
        var events = loads.loadFor("Stream", "events").orElseThrow();
        var connection = events.connection().orElseThrow();
        assertThat(connection.outcome()).isEqualTo(ConnectionQuery.Outcome.ROUTED);
        assertThat(connection.vouched()).isTrue();
        assertThat(connection.parentKeyPosition()).as("routed by a voucher, not by a slot of the parent row").isEmpty();
        assertThat(FrameConnections.of(events.frame(), events.connection(), false, Optional.empty(), ROUTING,
                "Stream.events"))
            .isEqualTo(new FrameEmitter.Connection.VoucherRouted(ROUTING.ownedConnections(),
                ParameterizedTypeName.get(ROUTING.vouchedSet(), ClassName.get("g", "ConnectionKey", "VouchedStream", "Row")),
                ROUTING.entityDispatch(), "admitStreamVoucher"));

        var archive = loads.loadFor("Archive", "events").orElseThrow();
        assertThat(archive.connection().orElseThrow().outcome()).isEqualTo(ConnectionQuery.Outcome.INHERIT);
        assertThat(FrameConnections.of(archive.frame(), archive.connection(), false, Optional.empty(), ROUTING,
                "Archive.events"))
            .isEqualTo(new FrameEmitter.Connection.Inherited(ROUTING.ownedConnections()));
        assertThat(loads.excluded()).isEmpty();
    }

    @Test
    void aChildConnectionTheStoreRoutesByItsParentRowsTenantIsLoadedOnThatTenantsKey() {
        var document = "scenarios/discriminated-child-connection-tenant-routed";
        var loads = FACTS.read(document, graph -> ChildLoadQuery.read(graph.handle()));
        var items = loads.loadFor("Shelf", "items").orElseThrow();
        var connection = items.connection().orElseThrow();
        assertThat(connection.outcome()).isEqualTo(ConnectionQuery.Outcome.ROUTED);
        assertThat(connection.vouched()).isFalse();
        assertThat(connection.parentKeyPosition()).as("tenant_film, the second column of the shelf's key").contains(1);
        assertThat(items.frame().parent().orElseThrow().key()).extracting(FrameQuery.KeyColumn::sqlName)
            .containsExactly("shelf_no", "tenant_film");
        assertThat(FrameConnections.of(items.frame(), items.connection(), false, Optional.of("java.lang.Integer"),
                ROUTING, "Shelf.items"))
            .isEqualTo(new FrameEmitter.Connection.ParentRowRouted(ClassName.get(Integer.class),
                ROUTING.ownedConnections(), ROUTING.connectionKey(), 1, Optional.empty()));
        assertThat(loads.excluded()).isEmpty();
    }

    /**
     * The store refuses a vouched connection the keyed page does not take at its marker, so the walk
     * never reads one on the caller's own connection, and its rule says the same as the admission: the
     * connections it refuses are exactly the vouched ones the admission excludes for a reason other
     * than not being a connection, which the fetchers stage refuses instead. The rule reads
     * connections over discriminated participants alone: a plain vouched child the load does not take
     * is the walk's, which routes it by its voucher itself.
     */
    @Test
    void theStoreRefusesExactlyTheVouchedConnectionsTheAdmissionDoesNotLoad() {
        for (var document : List.of("defects/voucher-guard-refusals", "scenarios/discriminated-child-connection-routed")) {
            var sides = FACTS.read(document, graph -> {
                var d = GRAPHITRON_DEFECT_DETAIL;
                Set<String> refused = graph.handle().dsl().select(d.DETAIL).from(d)
                    .where(d.GRAPH_NAME.eq(graph.handle().graphName()), d.CODE.eq("VOUCHER_GUARD_TARGET_UNSUPPORTED"),
                        d.STAGE.eq("occurrence-routes"))
                    .fetchSet(d.DETAIL);
                var vouched = VoucherRouteQuery.read(graph.handle());
                Map<String, ReadAdmission.Exclusion> unloaded = new TreeMap<>();
                ReadAdmission.read(graph.handle()).values().stream()
                    .filter(v -> !v.root() && v.discriminated() && !v.admitted()
                        && v.exclusion() != ReadAdmission.Exclusion.NOT_A_CONNECTION
                        && vouched.contains(v.parentType() + "." + v.fieldName()))
                    .forEach(v -> unloaded.put(v.parentType() + "." + v.fieldName(), v.exclusion()));
                return Map.entry(refused, unloaded);
            });
            assertThat(sides.getKey()).as(document).isEqualTo(sides.getValue().keySet());
            if (document.startsWith("defects/")) {
                assertThat(sides.getValue()).as("the ordered and the faceted connection; not the plain one, which it loads")
                    .containsExactly(Map.entry("Catalogued.contentsFaceted", ReadAdmission.Exclusion.FACETED),
                        Map.entry("Catalogued.contentsOrdered", ReadAdmission.Exclusion.ORDER_BY));
            } else {
                assertThat(sides.getValue()).isEmpty();
            }
        }
    }

    @Test
    void everyDiscriminatedRootTheRootReadStatesIsOneTheAdmissionAdmits() {
        List<String> disagreements = FACTS.read("scenarios/discriminated-root-lookups", graph -> {
            var verdicts = ReadAdmission.read(graph.handle());
            var roots = RootQuery.read(graph.handle());
            return verdicts.values().stream().filter(ReadAdmission.Verdict::root)
                .filter(v -> v.admitted() != (roots.get(v.coordinate()) instanceof RootQuery.Emitted e
                    && DiscriminatedPageQuery.admits(e)))
                .map(ReadAdmission.Verdict::coordinate)
                .toList();
        });
        assertThat(disagreements).isEmpty();
    }
}
