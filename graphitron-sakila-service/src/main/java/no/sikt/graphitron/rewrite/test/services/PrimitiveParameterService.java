package no.sikt.graphitron.rewrite.test.services;

/**
 * Services taking primitives, as a parameter and as a member of a bean built from an input object,
 * and their boxed near misses: a primitive has no null to take, so a value the client may leave out
 * cannot reach one.
 */
public final class PrimitiveParameterService {

    private PrimitiveParameterService() {}

    /** A count taken as an int. */
    public static String byCount(int count) {
        return "count:" + count;
    }

    /** A count taken as an Integer, which takes null. */
    public static String byBoxedCount(Integer count) {
        return "count:" + count;
    }

    /** A bean whose member is an int. */
    public record Counted(int count) {}

    /** A bean whose member is an int. */
    public static String byCounted(Counted counted) {
        return counted == null ? null : "count:" + counted.count();
    }
}
