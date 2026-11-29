package no.sikt.graphitron.model.test;

import org.junit.jupiter.api.ClassOrderer;
import org.junit.jupiter.api.ClassOrdererContext;

/**
 * Orders classes by {@link org.junit.jupiter.api.Order}, which puts every
 * {@link ReadsWholePopulation} class last, and when it orders any such class starts the population's
 * captures on threads of their own. The classes before them then run on every worker while the
 * captures proceed, instead of every worker waiting on them.
 */
public final class WholePopulationLast implements ClassOrderer {

    @Override
    public void orderClasses(ClassOrdererContext context) {
        new ClassOrderer.OrderAnnotation().orderClasses(context);
        if (context.getClassDescriptors().stream().anyMatch(d -> d.isAnnotated(ReadsWholePopulation.class))) {
            FactGraphs.warmInBackground();
        }
    }
}
