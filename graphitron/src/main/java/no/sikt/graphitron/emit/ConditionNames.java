package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;

/**
 * The names of the {@code <Parent>Conditions} classes and of the methods they hold, and the one way a
 * read calls such a method. {@link ConditionEmitter}'s methods are declared under these names and
 * every read calls them by the same ones: a root read, a child's keyed page, a discriminated page and
 * a projection unit's correlated read alike.
 */
public final class ConditionNames {

    private ConditionNames() {}

    /** The subpackage of the output package the conditions classes land in. */
    public static final String PACKAGE = "conditions";

    /** The class the conditions of {@code parentType}'s fields are held in, in {@code outputPackage}. */
    public static ClassName conditionsClass(String outputPackage, String parentType) {
        return ClassName.get(outputPackage + "." + PACKAGE, parentType + "Conditions");
    }

    /** The method a field's condition is rendered as, the fold every read of the field calls. */
    public static String method(String fieldName) {
        return fieldName + "Condition";
    }

    /** The method a faceted field's filters are rendered as with every facet's own predicate left out. */
    public static String facetBase(String fieldName) {
        return fieldName + "FacetBaseCondition";
    }

    /** The method one facet's own predicate is rendered as, alone. */
    public static String facet(String fieldName, String facet) {
        return fieldName + "Facet_" + facet + "Condition";
    }

    /**
     * The method a field's condition is rendered as for the rows of one participant, told apart by its
     * table, of the type the field returns.
     */
    public static String participant(String fieldName, String participantType) {
        return fieldName + "Participant_" + participantType + "Condition";
    }

    /**
     * {@code <Parent>Conditions.<method>(<table>, <arguments>[, env][, dsl][, <keys>])}: a condition
     * method called on the table local {@code table} with the argument map {@code arguments}, then
     * what {@code signature} says it takes beside them: the environment, the executing context, and,
     * where {@code keys} is not null, the batch's keys. Every call site's locals are named so that
     * {@code env} and {@code dsl} are in scope where the signature asks for them.
     */
    public static CodeBlock call(String outputPackage, String parentType, String method, RootQuery.Signature signature,
                                 CodeBlock arguments, String table, CodeBlock keys) {
        var call = CodeBlock.builder().add("$T.$L($L, $L", conditionsClass(outputPackage, parentType), method, table,
            arguments);
        if (signature.takesContext()) {
            call.add(", env");
        }
        if (signature.takesSession()) {
            call.add(", dsl");
        }
        if (keys != null) {
            call.add(", $L", keys);
        }
        return call.add(")").build();
    }
}
