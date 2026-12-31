package no.sikt.graphitron.model.run;

/**
 * A capture was refused under {@link HeldGraphName#REFUSE}: the store records the graph's name
 * against another directory. Nothing was written.
 */
public final class GraphNameHeldException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    GraphNameHeldException(String graphName, String heldBy, String asked) {
        super(("graphitron: the store already holds a graph named '%s', captured from %s, so capturing "
            + "%s under that name would replace it. Give one of them another <graphName>.")
            .formatted(graphName, heldBy, asked));
    }
}
