package no.sikt.graphitron.sakila.example.app;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.ValidatableResponse;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static io.restassured.RestAssured.given;
import static no.sikt.graphitron.sakila.example.app.FaultInjectingGraphitronApplication.MAX_REQUEST_BYTES_HEADER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;

/**
 * {@code GraphqlHttpHandler} admits a POST body only when it is exactly one JSON object no larger
 * than {@code GraphitronApplication.maxRequestBytes()}, and a GET {@code variables} or
 * {@code extensions} parameter only when it is exactly one JSON object.
 *
 * <p>Trailing data after the object, and an array or scalar in its place, are {@code 422} request
 * errors ({@code 200} under legacy {@code application/json}); a batch of operations is not run, not
 * even its first element. A body over the limit is {@code 413} in both modes, and the
 * connection stays usable. The built-in endpoint reads the body as a stream, so the bound holds whether the body
 * declares its length or arrives chunked; {@link PolicyMountedGraphqlResource} calls the handler's
 * {@code String} overloads, whose own check gives the same answer.
 *
 * <p>Most cases set a 1,000-byte limit per request through
 * {@link FaultInjectingGraphitronApplication#MAX_REQUEST_BYTES_HEADER}, so the bodies stay small;
 * one case runs at the 2 MiB default.
 */
@QuarkusTest
@QuarkusTestResource(SmokeTestPostgresResource.class)
@ResourceLock(QuarkusTestLock.KEY)
@ExecutionTier
class RequestBodyBoundsTest {

    private static final String APPLICATION_JSON = "application/json";
    private static final String GRAPHQL_RESPONSE_JSON = "application/graphql-response+json";
    private static final String NOT_JSON = "Request body is not valid JSON.";
    private static final String NOT_A_REQUEST = "The request body must be a JSON object with a 'query'.";
    private static final String PARAMETER_NOT_JSON = "The 'variables'/'extensions' parameter is not valid JSON.";
    private static final String TYPENAME = "{\"query\":\"{ __typename }\"}";
    private static final int LIMIT = 1000;
    /** {@link PolicyMountedGraphqlResource} authenticates before it delegates. */
    private static final String MOUNT_AUTHORIZATION = "Bearer test-token";

    @TestHTTPResource("/graphql")
    URI graphql;

    // ===== exactly one JSON object =====

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "{\"query\":\"{ __typename }\"} x",
        "{\"query\":\"{ __typename }\"}{\"query\":\"{ __typename }\"}",
        "{\"query\":\"{ __typename }\"",
    })
    @DisplayName("A POST body that is not well-formed JSON, trailing data included, is a 422 and is not run.")
    void malformedBodyIs422(String body) {
        post(body, GRAPHQL_RESPONSE_JSON)
            .statusCode(422)
            .body("errors[0].message", equalTo(NOT_JSON))
            .body("data", nullValue());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "[{\"query\":\"{ __typename }\"},{\"query\":\"{ __typename }\"}]",
        "[{\"query\":\"{ __typename }\"}]",
        "\"{ __typename }\"",
    })
    @DisplayName("A POST body whose top-level value is not an object, a batch included, is a 422 and is not run.")
    void nonObjectBodyIs422(String body) {
        post(body, GRAPHQL_RESPONSE_JSON)
            .statusCode(422)
            .body("errors[0].message", equalTo(NOT_A_REQUEST))
            .body("data", nullValue());
    }

    @Test
    @DisplayName("Whitespace after the object is not trailing data.")
    void trailingWhitespaceIsFine() {
        post(TYPENAME + " \n\t ", GRAPHQL_RESPONSE_JSON)
            .statusCode(200)
            .body("data.__typename", equalTo("Query"));
    }

    @Test
    @DisplayName("Under legacy application/json the refusals are 200 with the same error body.")
    void legacyRefusalsAre200() {
        post(TYPENAME + " x", APPLICATION_JSON)
            .statusCode(200)
            .body("errors[0].message", equalTo(NOT_JSON));
        post("[" + TYPENAME + "]", APPLICATION_JSON)
            .statusCode(200)
            .body("errors[0].message", equalTo(NOT_A_REQUEST));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"{\"a\":1} x", "{\"a\":1}{\"b\":2}", "[1,2]", "[{\"a\":1}]", "5"})
    @DisplayName("A GET variables or extensions parameter that is not exactly one JSON object is a 422.")
    void getParameterMustBeOneObject(String parameter) {
        get("variables", parameter)
            .statusCode(422)
            .body("errors[0].message", equalTo(PARAMETER_NOT_JSON));
        get("extensions", parameter)
            .statusCode(422)
            .body("errors[0].message", equalTo(PARAMETER_NOT_JSON));
    }

    @Test
    @DisplayName("A number too long for the JSON-P provider to build still reaches the number bound's own 422.")
    void longNumberReachesTheNumberBound() {
        // Parsson refuses to build a number of more than 1,100 characters; the shape check builds
        // none, so the binder reads this one and RequestNumbers answers it.
        String body = "{\"query\":\"query($n: Int) { __typename }\",\"variables\":{\"n\":1" + "0".repeat(5000) + "}}";
        post(body, GRAPHQL_RESPONSE_JSON)
            .statusCode(422)
            .body("errors[0].message", containsString("digits written out in full"));
    }

    @Test
    @DisplayName("Malformed UTF-8 is a 422 as invalid JSON, not replaced.")
    void malformedUtf8Is422() {
        byte[] body = "{\"query\":\"{ __typename }\",\"x\":\"\u0000\"}".getBytes(StandardCharsets.UTF_8);
        body[body.length - 3] = (byte) 0xC3; // a lead byte followed by '"', which is no continuation
        given()
            .contentType(APPLICATION_JSON)
            .accept(GRAPHQL_RESPONSE_JSON)
            .body(body)
            .post("/graphql")
            .then()
            .statusCode(422)
            .body("errors[0].message", equalTo(NOT_JSON));
    }

    @Test
    @DisplayName("An empty body is the blank-body 422.")
    void emptyBodyIs422() {
        post("", GRAPHQL_RESPONSE_JSON)
            .statusCode(422)
            .body("errors[0].message", equalTo(NOT_A_REQUEST));
    }

    // ===== the size bound, built-in endpoint =====

    @Test
    @DisplayName("A body at the limit runs; one byte over is a 413, before anything runs.")
    void boundIsTheLimit() {
        post(padded(LIMIT), GRAPHQL_RESPONSE_JSON, LIMIT)
            .statusCode(200)
            .body("data.__typename", equalTo("Query"));
        post(padded(LIMIT + 1), GRAPHQL_RESPONSE_JSON, LIMIT)
            .statusCode(413)
            .contentType(containsString(GRAPHQL_RESPONSE_JSON))
            .body("errors[0].message", equalTo("The request body is larger than 1000 bytes."))
            .body("data", nullValue());
    }

    @Test
    @DisplayName("The 413 stays a 413 under legacy application/json.")
    void legacyTooLargeIs413() {
        post(padded(LIMIT + 1), APPLICATION_JSON, LIMIT)
            .statusCode(413)
            .contentType(containsString(APPLICATION_JSON))
            .body("errors[0].message", equalTo("The request body is larger than 1000 bytes."));
    }

    @Test
    @DisplayName("The size check comes before the blank-body check: whitespace over the limit is a 413.")
    void whitespaceOverTheLimitIs413() {
        post(" ".repeat(LIMIT + 1), GRAPHQL_RESPONSE_JSON, LIMIT).statusCode(413);
    }

    @Test
    @DisplayName("A chunked body with no Content-Length is bounded by the stream read.")
    void chunkedBodyIsBounded() throws Exception {
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        HttpResponse<String> under = client.send(chunked(padded(LIMIT)), HttpResponse.BodyHandlers.ofString());
        assertThat(under.statusCode()).isEqualTo(200);
        HttpResponse<String> over = client.send(chunked(padded(LIMIT + 1)), HttpResponse.BodyHandlers.ofString());
        assertThat(over.statusCode()).isEqualTo(413);
        assertThat(over.body()).contains("The request body is larger than 1000 bytes.");
    }

    @Test
    @DisplayName("A Content-Length over the limit is refused before any of the body is sent, and the connection serves the next request.")
    void declaredLengthIsRefusedUnread() throws Exception {
        int declared = 1024 * 1024;
        try (Socket socket = new Socket(graphql.getHost(), graphql.getPort())) {
            socket.setSoTimeout(10_000);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();
            // Declares a mebibyte and sends none of it yet: only a refusal from the header can answer.
            out.write(("POST /graphql HTTP/1.1\r\nHost: " + graphql.getHost() + "\r\n"
                + "Content-Type: application/json\r\nAccept: " + GRAPHQL_RESPONSE_JSON + "\r\n"
                + MAX_REQUEST_BYTES_HEADER + ": " + LIMIT + "\r\n"
                + "Content-Length: " + declared + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            String head = readHead(in);
            assertThat(head).startsWith("HTTP/1.1 413");
            assertThat(head).doesNotContainIgnoringCase("connection: close");
            in.readNBytes(contentLength(head));
            // The container discards the declared body and keeps the connection.
            out.write(" ".repeat(declared).getBytes(StandardCharsets.US_ASCII));
            out.write(("POST /graphql HTTP/1.1\r\nHost: " + graphql.getHost() + "\r\n"
                + "Content-Type: application/json\r\nAccept: " + GRAPHQL_RESPONSE_JSON + "\r\n"
                + "Content-Length: " + TYPENAME.length() + "\r\n\r\n" + TYPENAME).getBytes(StandardCharsets.US_ASCII));
            out.flush();
            assertThat(readHead(in)).startsWith("HTTP/1.1 200");
        }
    }

    @Test
    @DisplayName("Without an override the limit is 2 MiB.")
    void defaultLimitIsTwoMebibytes() {
        int limit = 2 * 1024 * 1024;
        given().contentType(APPLICATION_JSON).accept(GRAPHQL_RESPONSE_JSON).body(padded(limit))
            .post("/graphql").then().statusCode(200);
        given().contentType(APPLICATION_JSON).accept(GRAPHQL_RESPONSE_JSON).body(padded(limit + 1))
            .post("/graphql").then()
            .statusCode(413)
            .body("errors[0].message", equalTo("The request body is larger than " + limit + " bytes."));
    }

    @ParameterizedTest(name = "maxRequestBytes() = {0}")
    @ValueSource(strings = {"throw", "0", "-1"})
    @DisplayName("An override that throws or returns a non-positive limit falls back to the default.")
    void brokenOverrideFallsBackToTheDefault(String override) {
        given().contentType(APPLICATION_JSON).accept(GRAPHQL_RESPONSE_JSON)
            .header(MAX_REQUEST_BYTES_HEADER, override)
            .body(padded(LIMIT * 10))
            .post("/graphql").then()
            .statusCode(200)
            .body("data.__typename", equalTo("Query"));
    }

    // ===== the size bound, the String overloads =====

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/env/production/graphql", "/env/test/graphql"})
    @DisplayName("A mount calling the handler's String overloads gets the same 413, in both modes.")
    void stringOverloadsAnswerTheSame413(String mount) {
        for (String accept : new String[] {GRAPHQL_RESPONSE_JSON, APPLICATION_JSON}) {
            given().contentType(APPLICATION_JSON).accept(accept)
                .header("Authorization", MOUNT_AUTHORIZATION)
                .header(MAX_REQUEST_BYTES_HEADER, LIMIT)
                .body(padded(LIMIT + 1))
                .post(mount).then()
                .statusCode(413)
                .body("errors[0].message", equalTo("The request body is larger than 1000 bytes."));
        }
        given().contentType(APPLICATION_JSON).accept(GRAPHQL_RESPONSE_JSON)
            .header("Authorization", MOUNT_AUTHORIZATION)
            .header(MAX_REQUEST_BYTES_HEADER, LIMIT)
            .body(padded(LIMIT))
            .post(mount).then()
            .statusCode(200);
    }

    // ===== helpers =====

    /** A {@code { __typename }} request padded with whitespace inside the object to exactly {@code bytes}. */
    private static String padded(int bytes) {
        String head = "{\"query\":\"{ __typename }\"";
        return head + " ".repeat(bytes - head.length() - 1) + "}";
    }

    private ValidatableResponse post(String body, String accept) {
        return given().contentType(APPLICATION_JSON).accept(accept).body(body).post("/graphql").then();
    }

    private ValidatableResponse post(String body, String accept, int limit) {
        return given().contentType(APPLICATION_JSON).accept(accept)
            .header(MAX_REQUEST_BYTES_HEADER, limit)
            .body(body).post("/graphql").then();
    }

    private ValidatableResponse get(String parameter, String value) {
        return given().accept(GRAPHQL_RESPONSE_JSON)
            .queryParam("query", "{ __typename }")
            .queryParam(parameter, value)
            .get("/graphql").then();
    }

    /** A POST whose body publisher has no known length, so the client sends it chunked. */
    private HttpRequest chunked(String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        return HttpRequest.newBuilder(graphql)
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", APPLICATION_JSON)
            .header("Accept", GRAPHQL_RESPONSE_JSON)
            .header(MAX_REQUEST_BYTES_HEADER, String.valueOf(LIMIT))
            .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes)))
            .build();
    }

    private static int contentLength(String head) {
        return head.lines()
            .filter(line -> line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:"))
            .findFirst()
            .map(line -> Integer.parseInt(line.substring("content-length:".length()).trim()))
            .orElse(0);
    }

    /** The status line and headers of an HTTP/1.1 response, up to the blank line. */
    private static String readHead(InputStream in) throws Exception {
        StringBuilder head = new StringBuilder();
        while (!head.toString().endsWith("\r\n\r\n")) {
            int b = in.read();
            if (b < 0) {
                break;
            }
            head.append((char) b);
        }
        return head.toString();
    }
}
