package no.sikt.graphitron.model.run;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Where a generating run wrote. One value because the four travel together: they are present
 * together on any generating run and jointly answer one question, which is the family's grain
 * rule ("joint presence and joint meaning") rather than three loose components.
 */
public record OutputCoordinates(String outputPackage, String jooqPackage, Path outputDirectory,
                                Path resourcesDirectory) {
    public OutputCoordinates {
        Objects.requireNonNull(outputPackage, "outputPackage");
        Objects.requireNonNull(jooqPackage, "jooqPackage");
        Objects.requireNonNull(outputDirectory, "outputDirectory");
        Objects.requireNonNull(resourcesDirectory, "resourcesDirectory");
    }
}
