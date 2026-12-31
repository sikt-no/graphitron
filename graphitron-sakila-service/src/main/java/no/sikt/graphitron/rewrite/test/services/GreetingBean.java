package no.sikt.graphitron.rewrite.test.services;

import graphql.schema.DataFetchingEnvironment;

/** A bean read through its getters, each taking a different set of parameters. */
public final class GreetingBean extends GreetingBase {

    /** Takes one argument, by its name. */
    public String getHello(String name) {
        return "hello " + name;
    }

    /** Takes two arguments, declared in the opposite order to the field's. */
    public String getPair(String second, String first) {
        return first + second;
    }

    /** Takes the request's environment, which graphitron does not hand to user code. */
    public String getShout(DataFetchingEnvironment env) {
        return "!";
    }

    /** No parameters, so it takes none of a field's arguments. */
    public String getPlain() {
        return "plain";
    }

    /** A parameter named after no argument. */
    public String getStray(String other) {
        return other;
    }

    /** A parameter of a class an Int does not arrive as. */
    public String getCount(String n) {
        return n;
    }

    /** Takes one of two arguments only. */
    public String getPart(String first) {
        return first;
    }

    /** Two overloads both taking what a field with one argument named name offers. */
    public String getTwice(String name) {
        return name;
    }

    public String getTwice(Integer name) {
        return String.valueOf(name);
    }
}
