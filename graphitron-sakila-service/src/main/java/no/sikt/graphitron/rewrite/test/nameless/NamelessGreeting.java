package no.sikt.graphitron.rewrite.test.nameless;

/**
 * A bean compiled without {@code -parameters}, whose getter takes an argument it has no name for, and
 * the service handing one back. Never called.
 */
public final class NamelessGreeting {

    public static NamelessGreeting of() {
        return new NamelessGreeting();
    }

    public String getHello(String name) {
        return "hello " + name;
    }
}
