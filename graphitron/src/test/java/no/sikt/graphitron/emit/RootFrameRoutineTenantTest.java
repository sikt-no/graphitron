package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The connection a routine read on the query root runs on in a database-per-tenant graph, as
 * {@link RootQuery} and {@link RootFrame.Rows#framed} read it off the store: routed by the argument or
 * input field written {@code @tenant}, whatever tables its rows are read off, the frame reading its
 * tenant from that value. Read over the {@code scenarios/tenant-routes} fact document. A read returning
 * a payload is routed the same way, and its data field's load of film runs on the key the read
 * handed down ({@link ChildLoadQuery}). Over
 * {@code defects/unrouted-routine-read}, a routine read naming no tenant, which the store refuses, is
 * never emitted on a connection nothing chose: {@link RootQuery} fails rather than hold it back.
 */
@PipelineTier
class RootFrameRoutineTenantTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static RootFrame.Rows frames() {
        return FACTS.read("scenarios/tenant-routes", graph -> RootFrame.Rows.framed(RootQuery.read(graph.handle()),
            FrameQuery.read(graph.handle()), ConnectionQuery.read(graph.handle()),
            ConnectionQuery.tenantType(graph.handle())));
    }

    private static ConnectionQuery.Row connection(RootFrame.Rows frames, String field) {
        var frame = frames.frameFor("Query", field);
        assertThat(frame).as("the frame of Query." + field).isPresent();
        assertThat(frame.get().connection()).as("the connection of Query." + field).isPresent();
        return frame.get().connection().get();
    }

    @Test
    void aRoutineReadIsRoutedByItsMarkedArgument() {
        var connection = connection(frames(), "filmsOfTenant");
        assertThat(connection.outcome()).isEqualTo(ConnectionQuery.Outcome.ROUTED);
        assertThat(connection.whenEmpty()).contains(ConnectionQuery.WhenEmpty.UNREACHABLE);
        assertThat(connection.slots()).extracting(ConnectionQuery.Slot::names).containsExactly(List.of("tenant"));
    }

    @Test
    void aRoutineReadIsRoutedByItsMarkedInputField() {
        var connection = connection(frames(), "filmsOfTenantInput");
        assertThat(connection.outcome()).isEqualTo(ConnectionQuery.Outcome.ROUTED);
        assertThat(connection.slots()).extracting(ConnectionQuery.Slot::names)
            .containsExactly(List.of("in", "tenant"));
    }

    @Test
    void aRoutineReadOfItsOwnResultIsRoutedThoughNoTenantColumnScopesIt() {
        var frames = frames();
        assertThat(connection(frames, "filmRowsOfTenant").outcome()).isEqualTo(ConnectionQuery.Outcome.ROUTED);
        var roots = FACTS.read("scenarios/tenant-routes", graph -> RootQuery.read(graph.handle()));
        assertThat(roots.get("Query.filmRowsOfTenant")).isInstanceOfSatisfying(RootQuery.Emitted.class, root -> {
            assertThat(root.routine()).isNotNull();
            assertThat(root.connection()).isEqualTo(ConnectionQuery.Outcome.ROUTED);
        });
    }

    @Test
    void aRoutineReadReturningAPayloadIsRouted_andItsChildRunsOnTheKeyItHandsDown() {
        var emission = FACTS.read("scenarios/tenant-routes", graph -> ServiceEmission.read(graph.handle()));
        var rows = emission.routinePayloads();
        var row = rows.readAt("Query", "wrappedFilmsOfTenant").orElseThrow();
        var connection = rows.connectionFor(row).orElseThrow();
        assertThat(connection.outcome()).isEqualTo(ConnectionQuery.Outcome.ROUTED);
        assertThat(connection.slots()).extracting(ConnectionQuery.Slot::names).containsExactly(List.of("tenant"));
        // The payload's films load by the keys the read hands them, on the key the read hands down.
        var load = FACTS.read("scenarios/tenant-routes", graph -> ChildLoadQuery.read(graph.handle()))
            .byOccurrence().get("Query.wrappedFilmsOfTenant.films");
        assertThat(load).isNotNull();
        assertThat(load.connection()).get().extracting(ConnectionQuery.Row::outcome)
            .isEqualTo(ConnectionQuery.Outcome.INHERIT);
    }

    @Test
    void aRoutineReadNamingNoTenantIsNotEmitted() {
        assertThatThrownBy(() -> FACTS.read("defects/unrouted-routine-read", graph -> RootQuery.read(graph.handle())))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Query.filmRows no connection, where it refuses a read no route reaches");
    }
}
