package no.sikt.graphitron.rewrite.generators.schema;

import graphql.schema.GraphQLNamedType;
import graphql.schema.GraphQLSchema;

/**
 * The emitted schema's form of a type, which every schema-shape class and scalar registration
 * renders from: the store states which types the emitted schema publishes and with what, so a type
 * the run writes a class for and the emitted schema lacks is graphitron's own contradiction.
 */
final class EmittedForms {

    private EmittedForms() {}

    /** The {@code form} of {@code name} in {@code emitted}, failing where the schema has none. */
    static <T extends GraphQLNamedType> T of(GraphQLSchema emitted, String name, Class<T> form) {
        var type = emitted.getType(name);
        if (form.isInstance(type)) {
            return form.cast(type);
        }
        throw new IllegalStateException("Graphitron generator bug: type '" + name + "' is rendered as a "
            + form.getSimpleName() + ", and the emitted schema has "
            + (type == null ? "no type of that name" : "a " + type.getClass().getSimpleName() + " of that name"));
    }
}
