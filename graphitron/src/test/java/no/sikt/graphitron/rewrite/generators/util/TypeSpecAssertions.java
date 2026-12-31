package no.sikt.graphitron.rewrite.generators.util;

import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Structural assertions over generated {@link TypeSpec}s and
 * {@link no.sikt.graphitron.rewrite.generators.schema.FetcherRegistrationsEmitter} output.
 * Exists to replace the {@code assertThat(method.code().toString()).contains(...)} pattern
 * banned by CLAUDE.md — callers ask typed questions ("does {@code $project} project this field?",
 * "what kind of data fetcher is wired for this field?") instead of grepping raw rendered bodies.
 *
 * <p>Body-scan fragility is confined to this file. If the emitter's output shape changes, one
 * place needs updating instead of every call site.
 */
public final class TypeSpecAssertions {

    private TypeSpecAssertions() {}

    /** Categories of {@code .dataFetcher(…)} second argument emitted into a
     *  {@code GraphQLCodeRegistry.Builder} by the fetcher-registration emitter. */
    public enum DataFetcherKind {
        /** {@code new LightFetcher<>(Fetchers::field)} — a source-only read wrapped to keep the
         *  env-skipping light path. */
        COLUMN_FETCHER,
        /** {@code ClassName::methodName} — delegates to a generated fetcher method. */
        METHOD_REFERENCE,
        /** {@code env -> { … }} — inline lambda (e.g. single-cardinality multiset unwrap or backing-object cast). */
        LAMBDA,
        /** {@code PropertyDataFetcher.fetching(…)} — graphql-java reflective accessor for untyped POJO parents. */
        PROPERTY_FETCHER
    }

    /**
     * True when {@code type}'s projection unit's switch over the selection (the private {@code own}
     * method its {@code $project} delegates to) contains a switch arm for {@code fieldName}. The
     * switch arm is emitted as {@code case "fieldName" -> …} (JavaPoet renders with the quoted field
     * name); this helper searches for that literal.
     */
    public static boolean hasFieldsArm(TypeSpec type, String fieldName) {
        return projectionArms(type).contains("case \"" + fieldName + "\"");
    }

    /**
     * Returns the data-fetcher kind wired for ({@code typeName}, {@code fieldName}) in the
     * {@code registerFetchers} body, or empty when no
     * {@code .dataFetcher(FieldCoordinates.coordinates("typeName", "fieldName"), …)} call is
     * present. Throws when the shape of the value expression is unrecognised — a safety net that
     * surfaces emitter changes at test time rather than silently returning a misclassification.
     *
     * @param body     the {@code registerFetchers} body, e.g. from
     *                 {@link no.sikt.graphitron.rewrite.generators.schema.FetcherRegistrationsEmitter#emit(no.sikt.graphitron.rewrite.GraphitronSchema)}
     *                 (call {@code .toString()} on the returned {@link CodeBlock})
     */
    public static Optional<DataFetcherKind> wiringFor(String body, String typeName, String fieldName) {
        Pattern p = Pattern.compile(
            "\\.dataFetcher\\(\\s*(?:[\\w.]+\\.)?FieldCoordinates\\.coordinates\\(\\s*\""
                + Pattern.quote(typeName) + "\"\\s*,\\s*\""
                + Pattern.quote(fieldName) + "\"\\s*\\)\\s*,\\s*(.*?)\\s*\\)(?=\\s*\\n|\\s*;|\\s*\\.)",
            Pattern.DOTALL);
        var m = p.matcher(body);
        if (!m.find()) return Optional.empty();
        String second = m.group(1).trim();
        if (second.startsWith("new ") && second.contains("LightFetcher")) {
            return Optional.of(DataFetcherKind.COLUMN_FETCHER);
        }
        if (second.contains("PropertyDataFetcher")) {
            return Optional.of(DataFetcherKind.PROPERTY_FETCHER);
        }
        if (second.startsWith("(") && second.contains("env) ->")) {
            // typed lambda: `(DataFetchingEnvironment env) -> …`
            return Optional.of(DataFetcherKind.LAMBDA);
        }
        if (second.startsWith("env ->") || second.startsWith("env->")) {
            return Optional.of(DataFetcherKind.LAMBDA);
        }
        if (second.contains("::")) {
            return Optional.of(DataFetcherKind.METHOD_REFERENCE);
        }
        throw new AssertionError(
            "Unrecognised dataFetcher shape for '" + typeName + "." + fieldName + "': " + second
            + " — extend TypeSpecAssertions.DataFetcherKind and this classifier.");
    }

    /** Convenience overload: resolves the body from {@code bodies.get(typeName)} (empty if absent). */
    public static Optional<DataFetcherKind> wiringFor(java.util.Map<String, CodeBlock> bodies,
            String typeName, String fieldName) {
        var block = bodies.get(typeName);
        return wiringFor(block == null ? "" : block.toString(), typeName, fieldName);
    }

    /**
     * True when {@code type}'s {@code $project} switch arm for {@code fieldName} projects the
     * jOOQ column named by its Java name (e.g. {@code "FILM_ID"}): the gated correlation-key
     * shape, {@code case "fieldName" -> ... fields.add(table.COL)}. The arm span is taken from
     * the arm's {@code case} label to the next {@code case} label (or the body end), which is
     * exact for the flat depth-0 arms the callers assert on.
     */
    public static boolean armProjectsColumn(TypeSpec type, String fieldName, String columnJavaName) {
        String body = projectionArms(type);
        int start = body.indexOf("case \"" + fieldName + "\"");
        if (start < 0) return false;
        int end = body.indexOf("case \"", start + 1);
        String arm = end < 0 ? body.substring(start) : body.substring(start, end);
        return arm.contains("fields.add(table." + columnJavaName + ")");
    }

    /**
     * True when the fetcher method {@code fieldName} in {@code fetcherType} extracts a
     * {@code SourceKey.Wrap.TableRecord} key with no runtime branch on the parent's shape: a
     * {@code key.set(...)} per key column and no {@code instanceof}. The PK-only contract is what
     * makes one read serve both parent arrival shapes, so the <em>absence</em> of the fork is the
     * observable. A shape assertion over the read family rather than a full code-string pin. See
     * {@code GeneratorUtils.buildKeyExtraction}.
     */
    public static boolean serviceChildKeyExtractionIsUnconditional(TypeSpec fetcherType, String fieldName) {
        String body = methodBody(fetcherType, fieldName).orElse("");
        return body.contains("key.set(") && !body.contains("instanceof");
    }

    /**
     * True when the {@code $project} switch arm for {@code fieldName} opens with the
     * occurrence argument-consistency guard
     * ({@code SelectionOccurrences.requireConsistentArguments(...)}). The arm span is taken from
     * the arm's {@code case "fieldName"} label to the next {@code case} label (or the body end),
     * which is exact for the flat depth-0 arms the callers assert on.
     */
    public static boolean armGuardsArgumentConsistency(TypeSpec type, String fieldName) {
        String body = projectionArms(type);
        int start = body.indexOf("case \"" + fieldName + "\"");
        if (start < 0) return false;
        int end = body.indexOf("case \"", start + 1);
        String arm = end < 0 ? body.substring(start) : body.substring(start, end);
        return arm.contains(".requireConsistentArguments(");
    }

    /**
     * True when some method body in {@code type} reads the mounted session handle through the
     * carrier's guarded accessor with {@code fieldCoordinate} baked in
     * ({@code OwnedConnections.sessionHandle(dsl, "Type.field")}) and no method body in the
     * class reads it through a bare {@code configuration().data(...)} cast, which would bind
     * null on an escape-hatch operation instead of throwing located.
     */
    public static boolean readsSessionHandleThroughGuard(TypeSpec type, String fieldCoordinate) {
        boolean guarded = type.methodSpecs().stream()
            .anyMatch(m -> m.code().toString()
                .contains("sessionHandle(dsl, \"" + fieldCoordinate + "\")"));
        boolean bareRead = type.methodSpecs().stream()
            .anyMatch(m -> m.code().toString().contains("configuration().data("));
        return guarded && !bareRead;
    }

    /** The switch over the selection a projection unit's {@code $project} delegates to, its {@code own} method. */
    private static String projectionArms(TypeSpec type) {
        return methodBody(type, "own").orElse("");
    }

    private static Optional<String> methodBody(TypeSpec type, String methodName) {
        return type.methodSpecs().stream()
            .filter(m -> m.name().equals(methodName))
            .findFirst()
            .map(MethodSpec::code)
            .map(Object::toString);
    }
}
