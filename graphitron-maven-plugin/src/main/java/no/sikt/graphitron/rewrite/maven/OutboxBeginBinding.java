package no.sikt.graphitron.rewrite.maven;

/**
 * POM XML binding for the {@code <begin>} element of the {@code <outbox>} block. Its presence turns
 * begin messages on, for every field with {@code @outbox} or, with {@code <fields>EVERY_MUTATION</fields>},
 * for every top-level mutation field that can change rows; an empty {@code <begin/>} turns them on
 * with the common payload only.
 *
 * <pre>{@code
 * <begin>
 *   <fields>EVERY_MUTATION</fields>
 *   <event>Context</event>
 *   <payload>actor: $session.userId</payload>
 * </begin>
 * }</pre>
 */
public class OutboxBeginBinding {
    /**
     * Which fields write a begin message, as written: {@code WITH_OUTBOX}, the default, or
     * {@code EVERY_MUTATION}. Any other value is a defect at {@code <outbox><begin><fields>}.
     */
    String fields;
    /** The begin message's event; without it, the field's coordinate followed by {@code .begin}. */
    String event;
    /** The argMapping every begin message carries: {@code $session} and {@code $scope} sources only. */
    String payload;
}
