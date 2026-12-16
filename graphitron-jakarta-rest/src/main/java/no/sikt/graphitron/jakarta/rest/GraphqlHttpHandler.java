package no.sikt.graphitron.jakarta.rest;

import graphql.ErrorType;
import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQLError;
import graphql.language.Document;
import graphql.language.OperationDefinition;
import graphql.parser.Parser;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonException;
import jakarta.json.stream.JsonParser;
import jakarta.json.stream.JsonParserFactory;
import jakarta.json.bind.Jsonb;
import jakarta.json.bind.JsonbBuilder;
import jakarta.json.bind.JsonbConfig;
import jakarta.json.bind.JsonbException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

// The consumer example in the javadoc below writes its annotations as &#64; and sits in a bare <pre>
// rather than a {@code} block: javadoc reads an @ in a line's first column as a block tag even
// inside {@code}, and silently truncates the class description there. Keep the escapes.
/**
 * The GraphQL-over-HTTP execution pipeline as a mountable delegate: decode the request, decide
 * whether its operation may run, execute, encode the response. Every Jakarta REST input arrives as a
 * parameter rather than through {@code @Context} injection, so a consumer's own resource can mount
 * this at any path, under any authentication, with any operation policy.
 *
 * <p>Most consumers do not call this directly: {@link GraphqlEndpoint} wraps it, with GraphiQL, its
 * assets and the SDL, as a sub-resource a resource returns from a locator, and
 * {@link GraphqlResource} is the library's own mount of that at {@code /graphql}. A consumer that
 * wants the arms spelled out in its own resource, or only some of them, calls the delegate itself:
 *
 * <pre>
 * &#64;Path("/graphql/{callingEnvironment}")
 * public class EnvironmentGraphqlResource {
 *
 *     private static final OperationPolicy QUERIES_ONLY =
 *         OperationPolicy.queriesOnly(Response.Status.BAD_REQUEST);
 *
 *     &#64;Inject GraphqlHttpHandler handler;
 *     &#64;Inject Authenticator authenticator;
 *
 *     &#64;POST
 *     &#64;Consumes(MediaType.APPLICATION_JSON)
 *     &#64;Produces({GraphqlHttpHandler.GRAPHQL_RESPONSE_JSON, MediaType.APPLICATION_JSON})
 *     public Response post(&#64;PathParam("callingEnvironment") String environment,
 *                          String body,
 *                          &#64;Context HttpHeaders headers) {
 *         Environment env = Environment.parse(environment);          // 404 on an unknown value
 *         Supplier&lt;ExecutionInput.Builder&gt; input = () -&gt;       // runs when an operation executes
 *             Graphitron.newOwnedExecutionInput(sourceFor(authenticator.login(headers, env), env));
 *         return env.isProduction()
 *             ? handler.post(body, headers, input)                   // no policy: every operation
 *             : handler.post(body, headers, QUERIES_ONLY, input);    // 400 before execution
 *     }
 *
 *     &#64;GET
 *     &#64;Produces({GraphqlHttpHandler.GRAPHQL_RESPONSE_JSON, MediaType.APPLICATION_JSON})
 *     public Response get(&#64;PathParam("callingEnvironment") String environment,
 *                         &#64;QueryParam("query") String query,
 *                         &#64;QueryParam("operationName") String operationName,
 *                         &#64;QueryParam("variables") String variables,
 *                         &#64;QueryParam("extensions") String extensions,
 *                         &#64;Context HttpHeaders headers) {
 *         Environment env = Environment.parse(environment);
 *         Supplier&lt;ExecutionInput.Builder&gt; input = () -&gt;
 *             Graphitron.newOwnedExecutionInput(sourceFor(authenticator.login(headers, env), env));
 *         // Parameter order matches the four &#64;QueryParam names directly above. GET carries the
 *         // specification's queries-only rule (405 + Allow: POST), with no policy argument to pass.
 *         return handler.get(query, operationName, variables, extensions, headers, input);
 *     }
 * }
 * </pre>
 *
 * <p>The manual's HTTP endpoint reference states every rule below with its status and message.
 *
 * <p>Properties that sketch depends on:
 *
 * <ul>
 *   <li><b>The input supplier runs inside the guard.</b> It is called on the request thread only
 *       when an operation executes, after the policy has judged the operation, so a request
 *       answered earlier never calls it. What it builds carries the request's values, read where
 *       the request is in hand, so no request-scoped bean needs to carry them between the resource
 *       and the engine. The overloads without a supplier build the input with
 *       {@link GraphitronApplication#newExecutionInput()}, the built-in endpoint's seam.</li>
 *   <li><b>Client faults propagate.</b> A {@link WebApplicationException} thrown by the resource
 *       method, or by the supplier, reaches the container unredacted. That is the documented way to
 *       answer {@code 401} and {@code 403}. A rejected request (a rejected session identity, a failed
 *       voucher check) reaches {@link GraphitronApplication#rejectedRequest(Throwable)} with what
 *       rejected it,
 *       and {@link GraphitronApplication#clientFault(Throwable)} may answer any other escape the
 *       same way; the rest are redacted to a reference-only {@code 500}.</li>
 *   <li><b>Mounting under {@code /graphql/{...}} shadows the built-in sub-paths.</b> Jakarta REST
 *       sorts candidate root resource classes by literal-character count, and {@code /graphql/} has
 *       one more literal character than {@code /graphql}, so the templated class wins every request
 *       with two or more segments. {@code /graphql/schema} and {@code /graphql/assets/graphiql.js}
 *       then reach the consumer's class, whatever
 *       {@link GraphitronApplication#builtInEndpointEnabled()} says. A consumer mounting there
 *       serves the assets, and the SDL, from its own resource, which returning a
 *       {@link GraphqlEndpoint.Request} does without writing the arms.</li>
 *   <li><b>Numbers in {@code variables}, {@code extensions} and the document are bounded.</b> On
 *       either verb, a number whose plain decimal form has more than a hundred digits is answered
 *       {@code 422} ({@code 200} under legacy {@code application/json}) before the policy, the
 *       input supplier or the engine runs, and before anything parses the document. That is a
 *       JSON number and an integer or float token of the document: numeric text in a string, a
 *       variable or a string literal alike, is bounded where it is parsed (see
 *       {@code RequestNumbers}). A document is answered the same way when one of its integer or
 *       float tokens is written with more than a hundred characters, which the parser would refuse
 *       with an error of its own, and when its integer and float tokens are written with more than
 *       ten thousand characters between them: the parser's own limits do not bound them together,
 *       and it spends time on them out of proportion to the request.</li>
 *   <li><b>A request is exactly one JSON object.</b> A POST body, or a GET {@code variables} or
 *       {@code extensions} parameter, with anything but whitespace after its JSON object is
 *       answered {@code 422} as invalid JSON ({@code 200} under legacy {@code application/json}),
 *       and so is one whose top-level value is not an object: a JSON array of operations (a batch)
 *       is not run, not even its first element.</li>
 *   <li><b>A POST body is bounded by {@link GraphitronApplication#maxRequestBytes()}.</b> A larger
 *       body is answered {@code 413}, under legacy {@code application/json} too, before the
 *       policy, the input supplier or the engine runs.
 *       {@link GraphqlEndpoint.Request} reads the body as a stream and refuses it without reading
 *       past the limit, with or without {@code Content-Length}. The {@code post} methods here take
 *       the body as a {@code String}, which the container has already read into memory, so on
 *       them the limit gives the same answer but no memory protection: a consumer that needs the
 *       protection mounts {@link GraphqlEndpoint#request(Supplier)} instead, as in
 *       {@link GraphqlEndpoint}'s example.</li>
 *   <li><b>The two verbs carry their rules differently.</b> POST takes the policy the consumer
 *       selects per request; GET carries the specification's {@code 405} rule unconditionally. That
 *       is why there is one {@code get} and two {@code post}s per way of building the input, and no
 *       entry point that runs a pre-parsed request with no rule attached.</li>
 * </ul>
 */
@ApplicationScoped
public class GraphqlHttpHandler {

    /** The modern GraphQL-over-HTTP response media type. */
    public static final String GRAPHQL_RESPONSE_JSON = "application/graphql-response+json";

    private static final Logger LOGGER = LoggerFactory.getLogger(GraphqlHttpHandler.class);

    private static final MediaType GRAPHQL_RESPONSE_TYPE =
        new MediaType("application", "graphql-response+json");

    /**
     * The JSON binder, created once and shared (it is thread-safe and expensive to build). Resolved
     * from the JSON-B provider on the consumer's classpath via {@code ServiceLoader}; a Jakarta REST
     * runtime supplies one (Yasson on Jakarta EE servers; {@code quarkus-jsonb} in Quarkus).
     * {@code withNullValues(true)} keeps explicit nulls (a GraphQL field that resolves to {@code null}
     * must appear in {@code data}, not be dropped).
     */
    private static final Jsonb JSONB =
        JsonbBuilder.create(new JsonbConfig().withNullValues(true));

    /**
     * The JSON-P parsers that check a request's shape before {@link #JSONB} binds it, from the same
     * provider JSON-B resolves. Only their event stream is read, never a value: a JSON-P provider
     * may refuse to build a long number (Parsson caps one at 1,100 characters), and a long number is
     * {@code RequestNumbers}' to answer, after binding.
     */
    private static final JsonParserFactory JSON_PARSERS = Json.createParserFactory(Map.of());

    /** The default for {@link GraphitronApplication#maxRequestBytes()}: 2 MiB. */
    static final int DEFAULT_MAX_REQUEST_BYTES = 2 * 1024 * 1024;

    private static final String NOT_JSON = "Request body is not valid JSON.";
    private static final String NOT_A_REQUEST = "The request body must be a JSON object with a 'query'.";

    @Inject GraphqlEngine engine;
    @Inject GraphitronApplication application;

    /**
     * Executes a POST body with no operation-type restriction: whatever the document resolves to
     * runs, subject to the schema. The input is built by {@link GraphitronApplication#newExecutionInput()}.
     *
     * @param body    the raw request body, expected to be a JSON object carrying {@code query}
     * @param headers this request's headers, read for {@code Accept} content negotiation
     * @return the GraphQL-over-HTTP response, status and media type included
     */
    public Response post(String body, HttpHeaders headers) {
        return doPost(body, headers, null, application::newExecutionInput);
    }

    /**
     * Executes a POST body under {@code policy}: a document resolving to an operation the policy
     * refuses is answered with the policy's status <em>before</em> execution begins. The input is
     * built by {@link GraphitronApplication#newExecutionInput()}.
     *
     * <p>Passing {@code null} is the unrestricted state and is exactly what
     * {@link #post(String, HttpHeaders)} does; write that instead, since a literal {@code null}
     * no longer compiles against the overloads that take an input supplier. It is not equivalent to
     * a policy that happens to permit every operation type: an unrestricted request is never
     * pre-parsed, so a syntactically invalid document reaches the engine and comes back as
     * graphql-java's {@code InvalidSyntax} result, where a policy-carrying request answers this
     * library's parse-failure request error. Both are {@code 400}; the bodies differ.
     *
     * @param body    the raw request body, expected to be a JSON object carrying {@code query}
     * @param headers this request's headers, read for {@code Accept} content negotiation
     * @param policy  the operation-type policy, or {@code null} for no restriction
     * @return the GraphQL-over-HTTP response, status and media type included
     */
    public Response post(String body, HttpHeaders headers, OperationPolicy policy) {
        return doPost(body, headers, policy, application::newExecutionInput);
    }

    /**
     * Executes a POST body with no operation-type restriction, building the input with
     * {@code input} instead of {@link GraphitronApplication#newExecutionInput()}. The supplier runs
     * on the request thread only when an operation executes, inside the guard that passes a
     * {@link WebApplicationException} through unredacted, so a request that is answered earlier
     * (an empty body, an unparseable request) never calls it.
     *
     * @param body    the raw request body, expected to be a JSON object carrying {@code query}
     * @param headers this request's headers, read for {@code Accept} content negotiation
     * @param input   builds this request's execution input; must not be {@code null}
     * @return the GraphQL-over-HTTP response, status and media type included
     */
    public Response post(String body, HttpHeaders headers, Supplier<ExecutionInput.Builder> input) {
        return doPost(body, headers, null, Objects.requireNonNull(input, "input"));
    }

    /**
     * Executes a POST body under {@code policy}, building the input with {@code input}; the
     * counterpart of {@link #post(String, HttpHeaders, Supplier)} for a restricted endpoint.
     *
     * @param body    the raw request body, expected to be a JSON object carrying {@code query}
     * @param headers this request's headers, read for {@code Accept} content negotiation
     * @param policy  the operation-type policy; must not be {@code null}
     * @param input   builds this request's execution input; must not be {@code null}
     * @return the GraphQL-over-HTTP response, status and media type included
     */
    public Response post(String body, HttpHeaders headers, OperationPolicy policy,
                          Supplier<ExecutionInput.Builder> input) {
        return doPost(body, headers, Objects.requireNonNull(policy, "policy"),
            Objects.requireNonNull(input, "input"));
    }

    private Response doPost(String body, HttpHeaders headers, OperationPolicy policy,
                            Supplier<ExecutionInput.Builder> input) {
        boolean legacy = isLegacy(headers);
        int limit = maxRequestBytes();
        // The body is already in memory here, so this bounds behaviour, not memory: a String overload
        // answers the same 413 the stream read in postBounded does.
        if (body != null && utf8Length(body) > limit) {
            return tooLarge(limit, legacy);
        }
        return decodeAndExecute(body, legacy, policy, input);
    }

    /**
     * Executes a POST body read as a stream, never reading more than
     * {@link GraphitronApplication#maxRequestBytes()} plus one byte of it: a {@code Content-Length}
     * over the limit is refused before reading, and a body that runs past the limit without one
     * (chunked) is refused as soon as it does. Either refusal is a {@code 413}; what the client sends
     * after it is the container's to discard or refuse. {@link GraphqlEndpoint.Request} is the one
     * caller, so the bound holds on the built-in endpoint and on every {@link GraphqlEndpoint}
     * mount.
     *
     * <p>The body is decoded as UTF-8, JSON's encoding, whatever {@code charset} the request
     * declares; malformed UTF-8 is answered as invalid JSON.
     *
     * @param policy the operation-type policy, or {@code null} for no restriction
     */
    Response postBounded(InputStream body, HttpHeaders headers, OperationPolicy policy,
                         Supplier<ExecutionInput.Builder> input) {
        Objects.requireNonNull(input, "input");
        boolean legacy = isLegacy(headers);
        int limit = maxRequestBytes();
        if (declaredLengthOver(headers.getHeaderString(HttpHeaders.CONTENT_LENGTH), limit)) {
            return tooLarge(limit, legacy);
        }
        byte[] bytes;
        try {
            bytes = body.readNBytes(limit == Integer.MAX_VALUE ? limit : limit + 1);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (bytes.length > limit) {
            return tooLarge(limit, legacy);
        }
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
        } catch (CharacterCodingException e) {
            return requestError(422, NOT_JSON, legacy);
        }
        return decodeAndExecute(text, legacy, policy, input);
    }

    /** The POST pipeline after the size bound: shape check, bind, execute. */
    private Response decodeAndExecute(String body, boolean legacy, OperationPolicy policy,
                                      Supplier<ExecutionInput.Builder> input) {
        if (isBlank(body)) {
            // Empty/absent body is not a well-formed GraphQL-over-HTTP request -> 422 (and avoids
            // handing a null/blank document to the JSON binder).
            return requestError(422, NOT_A_REQUEST, legacy);
        }
        switch (shapeOf(body)) {
            case NOT_JSON:
                return requestError(422, NOT_JSON, legacy);
            case NOT_AN_OBJECT:
                // An array (a batch) or a scalar; the binder would take a batch's first element.
                return requestError(422, NOT_A_REQUEST, legacy);
            default:
                break;
        }
        GraphqlRequest request;
        try {
            request = JSONB.fromJson(body, GraphqlRequest.class);
        } catch (JsonbException | JsonException e) {
            // Not a well-formed GraphQL-over-HTTP request (body is not valid JSON) -> 422.
            return requestError(422, NOT_JSON, legacy);
        }
        if (request == null || isBlank(request.query())) {
            return requestError(422, "The request must include a 'query' string.", legacy);
        }
        return execute(request, policy, legacy, input);
    }

    /**
     * Executes a GET request from its query-string parameters. GET always carries the
     * GraphQL-over-HTTP specification's queries-only rule, answering {@code 405} with
     * {@code Allow: POST} for a document resolving to a mutation or subscription, so there is no
     * policy argument: letting a consumer weaken this would let a consumer break conformance. A
     * consumer that wants no GraphQL over GET declares no {@code @GET} method.
     *
     * <p>The four leading parameters are positional here where {@code @QueryParam} makes them
     * order-independent in a resource, so keep the forwarding call directly under the annotated
     * parameters it mirrors: a transposed {@code variables}/{@code extensions} pair compiles.
     *
     * @param query         the {@code query} parameter, the GraphQL document; required
     * @param operationName the {@code operationName} parameter; may be {@code null}
     * @param variables     the {@code variables} parameter, a JSON object; may be {@code null}
     * @param extensions    the {@code extensions} parameter, a JSON object; may be {@code null}
     * @param headers       this request's headers, read for {@code Accept} content negotiation
     * @return the GraphQL-over-HTTP response, status and media type included
     */
    public Response get(String query, String operationName, String variables, String extensions,
                        HttpHeaders headers) {
        return doGet(query, operationName, variables, extensions, headers, application::newExecutionInput);
    }

    /**
     * Executes a GET request as {@link #get(String, String, String, String, HttpHeaders)} does,
     * building the input with {@code input} instead of
     * {@link GraphitronApplication#newExecutionInput()}; the supplier runs only when an operation
     * executes. GET still carries the queries-only rule unconditionally.
     *
     * @param query         the {@code query} parameter, the GraphQL document; required
     * @param operationName the {@code operationName} parameter; may be {@code null}
     * @param variables     the {@code variables} parameter, a JSON object; may be {@code null}
     * @param extensions    the {@code extensions} parameter, a JSON object; may be {@code null}
     * @param headers       this request's headers, read for {@code Accept} content negotiation
     * @param input         builds this request's execution input; must not be {@code null}
     * @return the GraphQL-over-HTTP response, status and media type included
     */
    public Response get(String query, String operationName, String variables, String extensions,
                        HttpHeaders headers, Supplier<ExecutionInput.Builder> input) {
        return doGet(query, operationName, variables, extensions, headers,
            Objects.requireNonNull(input, "input"));
    }

    private Response doGet(String query, String operationName, String variables, String extensions,
                           HttpHeaders headers, Supplier<ExecutionInput.Builder> input) {
        boolean legacy = isLegacy(headers);
        if (isBlank(query)) {
            return requestError(422, "The request must include a 'query' parameter.", legacy);
        }
        Map<String, Object> variableMap;
        Map<String, Object> extensionMap;
        try {
            variableMap = parseMapParam(variables);
            extensionMap = parseMapParam(extensions);
        } catch (JsonbException | JsonException e) {
            return requestError(422, "The 'variables'/'extensions' parameter is not valid JSON.", legacy);
        }
        return execute(new GraphqlRequest(query, operationName, variableMap, extensionMap),
            OperationPolicy.SPEC_GET, legacy, input);
    }

    /**
     * The schema as SDL, for an endpoint serving it as {@code text/plain}. Printed by
     * {@link GraphitronApplication#schemaSdl()} from the same {@link GraphitronApplication#schema()}
     * the engine executes, so the two cannot drift.
     *
     * @return the printed SDL
     */
    public String schema() {
        return application.schemaSdl();
    }

    /**
     * Which operation a document will run: the one named by {@code operationName} when one is
     * given, otherwise the first in the document. Public because it is a decision a consumer may
     * legitimately want to take for itself (metrics, logging, its own routing), and because the
     * pipeline applies the same bound and then the same resolution, so what a consumer observes is
     * what the guard judged.
     *
     * <p>The document's numbers are checked against their bounds before it is parsed, as the
     * pipeline checks them, so this is safe to call on a document nothing has looked at yet.
     *
     * <p>The resolved operation is the right unit for a policy precisely because the engine honours
     * {@code operationName}: a document carrying a query and a mutation runs whichever the request
     * selects, so judging the document as a whole would refuse a legitimate request. Every
     * unresolvable case ({@code null} below) is one graphql-java itself answers with a request
     * error before execution, so falling through to the engine cannot smuggle an operation past a
     * policy. {@code OperationGuardTest} pins each of those cases.
     *
     * <p>This is deliberately the library's own resolution rather than a call into graphql-java's:
     * the engine resolves through a type its authors annotate as internal, and this decision now
     * carries a consumer's trust boundary.
     *
     * @param query         the GraphQL document
     * @param operationName the requested operation name; may be {@code null} or blank
     * @return the resolved operation type, or {@code null} when none resolves (no operation
     *         definitions, or an {@code operationName} matching none)
     * @throws graphql.parser.InvalidSyntaxException if the document cannot be parsed
     * @throws IllegalArgumentException if the numbers in the document are out of bounds: one
     *         written with more than a hundred characters or with more than a hundred digits written
     *         out in full, or more than ten thousand characters of integer and float tokens in all
     */
    public static OperationDefinition.Operation resolveOperation(String query, String operationName) {
        String refusal = RequestNumbers.documentRefusal(query);
        if (refusal != null) {
            throw new IllegalArgumentException(refusal);
        }
        return operationOf(query, operationName);
    }

    /**
     * {@link #resolveOperation(String, String)} for a document whose numbers are already known to
     * be within bounds. Nothing else may parse a request's document.
     */
    private static OperationDefinition.Operation operationOf(String query, String operationName) {
        Document document = Parser.parse(query);
        List<OperationDefinition> operations = document.getDefinitionsOfType(OperationDefinition.class);
        if (operations.isEmpty()) {
            return null;
        }
        OperationDefinition chosen;
        if (!isBlank(operationName)) {
            chosen = operations.stream()
                .filter(operation -> operationName.equals(operation.getName()))
                .findFirst()
                .orElse(null);
        } else {
            chosen = operations.get(0);
        }
        return chosen == null ? null : chosen.getOperation();
    }

    /**
     * The single execution path for both verbs: apply the operation guard when there is one, build
     * the input via the seam, execute, and shape the response (status + media type + serialised
     * body).
     *
     * <p>{@code guard} is nullable and only the library constructs the argument, which is what keeps
     * "no rule attached" unreachable from a consumer: GET is routed here with
     * {@link OperationPolicy#SPEC_GET} and POST with whatever the consumer chose or nothing.
     */
    private Response execute(GraphqlRequest request, OperationPolicy guard, boolean legacy,
                             Supplier<ExecutionInput.Builder> input) {
        // Both verbs decode variables and extensions into arbitrary-precision numbers; bound them
        // here, before anything downstream can expand one. Numeric text is not a number here, and
        // its sink bounds it (see RequestNumbers).
        if (!RequestNumbers.withinBounds(request.variables())
                || !RequestNumbers.withinBounds(request.extensions())) {
            return requestError(422, "A number in 'variables' or 'extensions' has more than "
                + RequestNumbers.MAX_DIGITS + " digits written out in full.", legacy);
        }
        // The engine's parser builds a number for every integer and float token of the document, so
        // those are bounded by the same rule before anything parses it, the operation policy included.
        String refusal = RequestNumbers.documentRefusal(request.query());
        if (refusal != null) {
            return requestError(422, refusal, legacy);
        }
        if (guard != null) {
            OperationDefinition.Operation operation;
            try {
                operation = operationOf(request.query(), request.operationName());
            } catch (Exception parseFailure) {
                // The GraphQL document cannot be parsed -> 400.
                return requestError(400, "The GraphQL document could not be parsed.", legacy);
            }
            if (operation != null && !guard.permits(operation)) {
                // Not downgraded under legacy application/json: this is an HTTP-level rule, not a
                // GraphQL request error. Only the body's media type follows negotiation.
                OperationPolicy.Rejection rejection = guard.rejectionFor(operation);
                Response.ResponseBuilder rejected =
                    httpError(rejection.status(), rejection.message(), legacy);
                rejection.headers().forEach(rejected::header);
                return rejected.build();
            }
        }

        // The input-building seam (the supplier: the application's newExecutionInput(), or the one a
        // resource hands over per request) and the engine execution both run under one ordered
        // two-arm guard. The
        // arm order is load-bearing: WebApplicationException is a RuntimeException, so the broad
        // second arm would otherwise swallow it (see the WebApplicationException passthrough below).
        try {
            ExecutionInput.Builder builder = Objects.requireNonNull(input.get(), "the input supplier returned null")
                .query(request.query())
                .operationName(request.operationName());
            if (request.variables() != null) {
                builder.variables(request.variables());
            }
            if (request.extensions() != null) {
                builder.extensions(request.extensions());
            }

            ExecutionResult result = engine.get().execute(builder.build());
            int status = legacy ? 200 : statusFor(result);
            return Response.status(status)
                .type(responseType(legacy))
                .entity(serialise(result.toSpecification()))
                .build();
        } catch (WebApplicationException clientFault) {
            // The auth-seeded seam, or the consumer's own resource method, can throw a
            // WebApplicationException (e.g. NotAuthorizedException -> 401, ForbiddenException ->
            // 403) to signal a client-facing 4xx. Re-throw it unredacted: this catch runs inside
            // the pipeline, so JAX-RS only maps the status the consumer chose if the exception
            // propagates out. The seam, not a swallow, carries the 4xx.
            throw clientFault;
        } catch (Exception thrown) {
            // A rejected request reaches the application's rejectedRequest first, with what rejected
            // it; then clientFault may answer any escape as a client fault, the shape the arm above
            // passes through (a 401, say). Nothing is logged when either does.
            Optional<WebApplicationException> rejected = rejectedRequest(thrown);
            if (rejected.isPresent()) {
                throw rejected.get();
            }
            Optional<WebApplicationException> clientFault = clientFault(thrown);
            if (clientFault.isPresent()) {
                throw clientFault.get();
            }
            // Any other escape is a genuine internal fault (the observed case: the seam forcing a
            // JDBC connection with the database down). This handler-level guard is the structural
            // complement to the generated ErrorRouter's per-fetcher redaction: newExecutionInput()
            // runs before graphql-java execution begins, so neither ErrorRouter nor graphql-java's
            // own exception handling can ever see a fault thrown here. Redact to the same
            // reference-only wire shape ErrorRouter.redact emits, so both sites present one contract:
            // log the real cause under a reference, return no exception message/class/stack. The
            // application chooses the reference and the text, as FetcherErrorResponse does for a
            // fetcher; a failure of either override falls back to the default.
            String reference = newReference(thrown);
            LOGGER.error("Uncaught exception building/executing GraphQL request; correlation id = {}",
                reference, thrown);
            return Response.status(legacy ? 200 : 500)
                .type(responseType(legacy))
                .entity(serialise(errorBody(redactedMessage(thrown, reference))))
                .build();
        }
    }

    /**
     * {@link GraphitronApplication#requestRejection(Throwable)} then
     * {@link GraphitronApplication#rejectedRequest(Throwable)}, contained: empty (so redaction or
     * {@code clientFault}) when there is no request rejection or either override fails.
     */
    private Optional<WebApplicationException> rejectedRequest(Throwable thrown) {
        Optional<Throwable> cause;
        try {
            cause = application.requestRejection(thrown);
        } catch (Throwable failure) {
            logOverrideFailure("requestRejection", failure, "redacting");
            return Optional.empty();
        }
        if (cause == null) {
            logOverrideFailure("requestRejection", null, "redacting");
            return Optional.empty();
        }
        if (cause.isEmpty()) {
            return Optional.empty();
        }
        Optional<WebApplicationException> answer;
        try {
            answer = application.rejectedRequest(cause.get());
        } catch (Throwable failure) {
            logOverrideFailure("rejectedRequest", failure, "redacting");
            return Optional.empty();
        }
        if (answer == null) {
            logOverrideFailure("rejectedRequest", null, "redacting");
            return Optional.empty();
        }
        return answer;
    }

    /** {@link GraphitronApplication#clientFault(Throwable)}, contained: redaction on failure. */
    private Optional<WebApplicationException> clientFault(Throwable thrown) {
        Optional<WebApplicationException> answer;
        try {
            answer = application.clientFault(thrown);
        } catch (Throwable failure) {
            logOverrideFailure("clientFault", failure, "redacting");
            return Optional.empty();
        }
        if (answer == null) {
            logOverrideFailure("clientFault", null, "redacting");
            return Optional.empty();
        }
        return answer;
    }

    /** {@link GraphitronApplication#newReference(Throwable)}, contained: the default on failure. */
    private String newReference(Throwable thrown) {
        String reference;
        try {
            reference = application.newReference(thrown);
        } catch (Throwable failure) {
            logOverrideFailure("newReference", failure, "no reference yet");
            return RedactionDefaults.reference();
        }
        if (reference == null) {
            logOverrideFailure("newReference", null, "no reference yet");
            return RedactionDefaults.reference();
        }
        return reference;
    }

    /** {@link GraphitronApplication#redactedMessage(Throwable, String)}, contained: the default on failure. */
    private String redactedMessage(Throwable thrown, String reference) {
        String message;
        try {
            message = application.redactedMessage(thrown, reference);
        } catch (Throwable failure) {
            logOverrideFailure("redactedMessage", failure, "reference = " + reference);
            return RedactionDefaults.message(reference);
        }
        if (message == null) {
            logOverrideFailure("redactedMessage", null, "reference = " + reference);
            return RedactionDefaults.message(reference);
        }
        return message;
    }

    /**
     * The one ERROR line for an override that threw ({@code failure}) or returned {@code null}
     * ({@code failure == null}), naming the application's class and the class of what it threw,
     * without either exception's message; only a {@link VirtualMachineError} propagates.
     */
    private void logOverrideFailure(String method, Throwable failure, String subject) {
        if (failure instanceof VirtualMachineError) {
            throw (VirtualMachineError) failure;
        }
        if (failure == null) {
            LOGGER.error("{}.{} returned null; {}", application.getClass().getName(), method, subject);
        } else {
            LOGGER.error("{}.{} threw {}; {}", application.getClass().getName(), method,
                failure.getClass().getName(), subject);
        }
    }

    /**
     * The media-type-driven status code for a produced {@link ExecutionResult} in modern mode.
     * <ul>
     *   <li>No errors, or execution began (data present, field errors only) -> {@code 200}.</li>
     *   <li>A request error prevented execution: unparseable document -> {@code 400}; any other
     *       request error (validation, variable coercion) -> {@code 422}.</li>
     * </ul>
     */
    private static int statusFor(ExecutionResult result) {
        if (result.getErrors().isEmpty() || result.isDataPresent()) {
            return 200;
        }
        for (GraphQLError error : result.getErrors()) {
            if (error.getErrorType() == ErrorType.InvalidSyntax) {
                return 400;
            }
        }
        return 422;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseMapParam(String json) {
        if (isBlank(json)) {
            return null;
        }
        if (shapeOf(json) != Shape.OBJECT) {
            // The binder would read an array into a map keyed by null, and ignore trailing data.
            throw new JsonException("not exactly one JSON object");
        }
        return JSONB.fromJson(json, Map.class);
    }

    /** What {@link #shapeOf(String)} found at the top level of a request's JSON. */
    private enum Shape { OBJECT, NOT_AN_OBJECT, NOT_JSON }

    /**
     * Whether {@code json} is exactly one JSON object with nothing but whitespace after it. Reads
     * only the parser's events, building no value, so the binder afterwards sees what it saw before
     * and a long number still reaches {@code RequestNumbers}. Syntax errors anywhere, trailing data
     * included, are {@link Shape#NOT_JSON}; a well-formed array or scalar in place of the object is
     * {@link Shape#NOT_AN_OBJECT}.
     */
    private static Shape shapeOf(String json) {
        try (JsonParser parser = JSON_PARSERS.createParser(new StringReader(json))) {
            JsonParser.Event first = parser.next();
            if (first == JsonParser.Event.START_OBJECT || first == JsonParser.Event.START_ARRAY) {
                skipToEnd(parser);
            }
            // Parsson throws on anything but whitespace here; another provider may answer true.
            if (parser.hasNext()) {
                return Shape.NOT_JSON;
            }
            return first == JsonParser.Event.START_OBJECT ? Shape.OBJECT : Shape.NOT_AN_OBJECT;
        } catch (JsonException | NoSuchElementException e) {
            return Shape.NOT_JSON;
        }
    }

    /** Advances past the end of the object or array whose start the parser has just read. */
    private static void skipToEnd(JsonParser parser) {
        int depth = 1;
        while (depth > 0) {
            switch (parser.next()) {
                case START_OBJECT:
                case START_ARRAY:
                    depth++;
                    break;
                case END_OBJECT:
                case END_ARRAY:
                    depth--;
                    break;
                default:
                    break;
            }
        }
    }

    private Response requestError(int modernStatus, String message, boolean legacy) {
        return Response.status(legacy ? 200 : modernStatus)
            .type(responseType(legacy))
            .entity(serialise(errorBody(message)))
            .build();
    }

    /**
     * An error answered at the HTTP level, before anything executes: its status holds under legacy
     * {@code application/json} too, where {@link #requestError} answers a GraphQL request error as
     * {@code 200}. Only the body's media type follows negotiation. An operation-policy rejection and
     * a body over the size limit are such errors.
     */
    private static Response.ResponseBuilder httpError(Response.StatusType status, String message,
                                                      boolean legacy) {
        return Response.status(status)
            .type(responseType(legacy))
            .entity(serialise(errorBody(message)));
    }

    /**
     * The {@code 413} for a body over {@code limit}, an {@link #httpError}. It asks for no
     * {@code Connection: close}: the connection is the container's, and closing while the client
     * is still sending risks the client seeing a reset instead of this answer. Quarkus (measured
     * on 3.39 and 3.40) ignores the header from an application anyway, reads and discards the rest
     * of the body without holding it, and keeps the connection for the client's next request.
     */
    private static Response tooLarge(int limit, boolean legacy) {
        return httpError(Response.Status.REQUEST_ENTITY_TOO_LARGE,
            "The request body is larger than " + limit + " bytes.", legacy).build();
    }

    /** {@link GraphitronApplication#maxRequestBytes()}, contained: the default on failure. */
    private int maxRequestBytes() {
        int limit;
        try {
            limit = application.maxRequestBytes();
        } catch (Throwable failure) {
            logOverrideFailure("maxRequestBytes", failure, "using " + DEFAULT_MAX_REQUEST_BYTES);
            return DEFAULT_MAX_REQUEST_BYTES;
        }
        if (limit < 1) {
            LOGGER.error("{}.maxRequestBytes returned {}; using {}", application.getClass().getName(),
                limit, DEFAULT_MAX_REQUEST_BYTES);
            return DEFAULT_MAX_REQUEST_BYTES;
        }
        return limit;
    }

    /** Whether a {@code Content-Length} value declares more than {@code limit} bytes. */
    private static boolean declaredLengthOver(String contentLength, int limit) {
        if (contentLength == null) {
            return false;
        }
        try {
            return Long.parseLong(contentLength.trim()) > limit;
        } catch (NumberFormatException malformed) {
            // The container answers a malformed header; the stream read bounds the body regardless.
            return false;
        }
    }

    /** The UTF-8 length of {@code text}, counted without encoding it; a lone surrogate counts 3. */
    private static long utf8Length(String text) {
        long length = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x80) {
                length += 1;
            } else if (c < 0x800) {
                length += 2;
            } else if (Character.isHighSurrogate(c) && i + 1 < text.length()
                    && Character.isLowSurrogate(text.charAt(i + 1))) {
                length += 4;
                i++;
            } else {
                length += 3;
            }
        }
        return length;
    }

    private static String serialise(Object payload) {
        return JSONB.toJson(payload);
    }

    private static Object errorBody(String message) {
        return Map.of("errors", List.of(Map.of("message", message)));
    }

    private static String responseType(boolean legacy) {
        return legacy ? MediaType.APPLICATION_JSON : GRAPHQL_RESPONSE_JSON;
    }

    /**
     * Legacy clients accept {@code application/json} but not {@code application/graphql-response+json}.
     * A wildcard ({@code *}/{@code *}) or an explicit {@code application/graphql-response+json}, and the
     * no-{@code Accept} default, are all treated as modern.
     */
    private static boolean isLegacy(HttpHeaders headers) {
        List<MediaType> accepted = headers.getAcceptableMediaTypes();
        boolean modern = accepted.stream().anyMatch(m -> m.isCompatible(GRAPHQL_RESPONSE_TYPE));
        if (modern) {
            return false;
        }
        return accepted.stream().anyMatch(m -> m.isCompatible(MediaType.APPLICATION_JSON_TYPE));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
