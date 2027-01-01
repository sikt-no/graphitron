package no.sikt.graphitron.rewrite.test.services;

import graphql.schema.DataFetchingEnvironment;

/**
 * Pipeline fixture for fields with arguments read off an object: the getters a field's arguments
 * fill by name, as a {@code @service} method's parameters are filled.
 */
public final class GetterArgumentsService {

    private GetterArgumentsService() {}

    public static Greeting greeting() {
        return new Greeting("hello");
    }

    public static GreetingBean greetingBean() {
        return new GreetingBean();
    }

    public static KeyedBlurbs keyedBlurbs() {
        return new KeyedBlurbs();
    }

    /** A service method taking the request's environment, which graphitron does not hand to it. */
    public static String shouted(String name, DataFetchingEnvironment env) {
        return name;
    }
}
