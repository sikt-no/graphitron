package no.sikt.graphitron.rewrite.maven;

/**
 * POM XML binding for the {@code <begin>} element of the {@code <outbox>} block. Its presence turns
 * begin messages on for every field with {@code @outbox}; an empty {@code <begin/>} turns them on
 * with the common payload only.
 *
 * <pre>{@code
 * <begin>
 *   <event>Context</event>
 *   <payload>actor: $session.userId</payload>
 * </begin>
 * }</pre>
 */
public class OutboxBeginBinding {
    /** The begin message's event; without it, the field's coordinate followed by {@code .begin}. */
    String event;
    /** The argMapping every begin message carries: {@code $session} and {@code $scope} sources only. */
    String payload;
}
