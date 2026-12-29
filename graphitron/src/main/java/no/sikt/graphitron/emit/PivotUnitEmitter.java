package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;

import javax.lang.model.element.Modifier;

/**
 * The unit of one {@code @pivot} field: a class whose {@code $project} answers the selected slots'
 * aggregates ({@link PivotAggregate}) over the pivot's table, for a statement that reads the pivot
 * apart from its parent's row.
 */
public final class PivotUnitEmitter {

    private static final ClassName LIST = ClassName.get("java.util", "List");
    private static final ClassName MAP = ClassName.get("java.util", "Map");
    private static final ClassName LINKED_HASH_MAP = ClassName.get("java.util", "LinkedHashMap");
    private static final ClassName FIELD = ClassName.get("org.jooq", "Field");
    private static final ClassName SELECTED_FIELD = ClassName.get("graphql.schema", "SelectedField");
    private static final ClassName ENV = ClassName.get("graphql.schema", "DataFetchingEnvironment");

    private PivotUnitEmitter() {}

    /** {@code pivot}'s unit, a class named {@code name}. */
    public static TypeSpec render(PivotQuery.Pivot pivot, String name) {
        return TypeSpec.classBuilder(name)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
            .addMethod(MethodSpec.methodBuilder("$project")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(ParameterizedTypeName.get(LIST, fieldWildcard()))
                .addParameter(ParameterizedTypeName.get(MAP, ClassName.get(String.class),
                    ParameterizedTypeName.get(LIST, SELECTED_FIELD)), "grouped")
                .addParameter(ClassName.bestGuess(pivot.tableClassName()), "table")
                .addParameter(ENV, "env")
                .addCode(selected(pivot, "table", CodeBlock.of("grouped")))
                .addStatement("return $T.copyOf(slots.values())", LIST)
                .build())
            .build();
    }

    /**
     * Declares {@code slots}, the aggregates over the table local {@code table} by slot, off the
     * selection {@code grouped} by result key. A slot selected under several result keys is read once,
     * its reader reading it by name, and a selection of no slot aggregates too, so its row is there to
     * read.
     */
    static CodeBlock selected(PivotQuery.Pivot pivot, String table, CodeBlock grouped) {
        var body = CodeBlock.builder()
            .addStatement("$T<String, $T> slots = new $T<>()", MAP, fieldWildcard(), LINKED_HASH_MAP)
            .beginControlFlow("for ($T<$T> slot : $L.values())", LIST, SELECTED_FIELD, grouped)
            .beginControlFlow("switch (slot.get(0).getName())");
        for (var slot : pivot.slots()) {
            body.addStatement("case $S -> slots.put($S, $L)", slot.field(), slot.field(), PivotAggregate.of(table,
                pivot.value(), pivot.valueType(), pivot.valueDatabaseType(), pivot.on(), slot.token(),
                slot.readName()));
        }
        return body.add("default -> { }\n")
            .endControlFlow()
            .endControlFlow()
            .beginControlFlow("if (slots.isEmpty())")
            .addStatement("slots.put(\"\", $L)", PivotAggregate.present())
            .endControlFlow()
            .build();
    }

    private static TypeName fieldWildcard() {
        return ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
    }
}
