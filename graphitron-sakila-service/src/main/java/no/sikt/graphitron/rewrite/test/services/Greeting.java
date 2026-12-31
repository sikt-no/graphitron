package no.sikt.graphitron.rewrite.test.services;

/**
 * A record read through its components, whose {@code text} component is overloaded by an
 * accessor taking the argument of a field with one.
 */
public record Greeting(String text) {
    public String text(String name) {
        return text + " " + name;
    }
}
