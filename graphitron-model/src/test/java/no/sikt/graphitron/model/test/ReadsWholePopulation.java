package no.sikt.graphitron.model.test;

import org.junit.jupiter.api.Order;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A class that reads every fact document's graph, as a check over the whole population does. It
 * waits for every capture before its first case, so it runs after every other class, and a run
 * holding one starts the population's captures as the run starts ({@link WholePopulationLast}).
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Order(Integer.MAX_VALUE)
public @interface ReadsWholePopulation {}
