package no.sikt.graphitron.rewrite.test.services;

/**
 * A base whose getter taking an argument {@link GreetingBean} inherits, so a
 * field with an argument is read by a getter its class offers without declaring it. Never called.
 */
public class GreetingBase {

    public String getWelcome(String name) {
        return "welcome " + name;
    }
}
