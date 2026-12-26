package no.sikt.graphitron.emit.stub;

/**
 * The connection key a routed frame acquires its connection by: here only the tenant or the vouched-for
 * set it names, which a body reads back off the context to say which connection its batch ran on.
 */
public record ConnectionKey(String names) {

    public static ConnectionKey forTenant(Integer tenant) {
        return new ConnectionKey("tenant " + tenant);
    }

    /** The key with an empty tenant part, for rows no tenant's scope holds. */
    public static ConnectionKey defaultSource() {
        return new ConnectionKey("default source");
    }
}
