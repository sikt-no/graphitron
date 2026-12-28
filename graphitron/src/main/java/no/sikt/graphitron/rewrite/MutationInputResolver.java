package no.sikt.graphitron.rewrite;

import graphql.language.EnumValue;
import graphql.schema.GraphQLFieldDefinition;
import no.sikt.graphitron.rewrite.model.DmlKind;

import static no.sikt.graphitron.rewrite.BuildContext.ARG_TYPE_NAME;
import static no.sikt.graphitron.rewrite.BuildContext.DIR_MUTATION;

/**
 * Reads the {@code @mutation(typeName:)} discriminator ({@link #parseDmlKind}), which the walk
 * reads to tell a mutation root INSERT, UPDATE or DELETE, the store's whole, from what it
 * classifies itself. An all-static utility.
 */
final class MutationInputResolver {

    /**
     * Outcome of {@link #parseDmlKind}. Two terminal arms:
     *
     * <ul>
     *   <li>{@link Absent}: {@code @mutation} or its {@code typeName:} argument is unset; the
     *       caller falls through to its surrounding "directive missing" rejection.</li>
     *   <li>{@link Kind}: the argument resolves to a {@link DmlKind}.</li>
     * </ul>
     *
     * <p>No arm carries an unknown value: the argument is typed {@code MutationType!}, whose
     * values match {@link DmlKind} one to one, so graphql-java refuses any other value before
     * the walk reads it.
     */
    sealed interface DmlKindResult {
        record Absent() implements DmlKindResult {}
        record Kind(DmlKind kind) implements DmlKindResult {}
    }

    private static final DmlKindResult ABSENT = new DmlKindResult.Absent();

    private MutationInputResolver() {
    }

    /**
     * Lifts the {@code @mutation(typeName:)} argument on {@code fieldDef} into a
     * {@link DmlKindResult}; see its arm docs.
     */
    static DmlKindResult parseDmlKind(GraphQLFieldDefinition fieldDef) {
        var dir = fieldDef.getAppliedDirective(DIR_MUTATION);
        if (dir == null) return ABSENT;
        var arg = dir.getArgument(ARG_TYPE_NAME);
        if (arg == null) return ABSENT;
        Object value = arg.getValue();
        String raw = value instanceof EnumValue ev ? ev.getName()
            : value instanceof String s ? s
            : null;
        if (raw == null) return ABSENT;
        return new DmlKindResult.Kind(DmlKind.valueOf(raw));
    }
}
