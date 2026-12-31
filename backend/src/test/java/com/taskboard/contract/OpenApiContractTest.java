package com.taskboard.contract;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Guards {@code openapi.yaml} against drift.
 *
 * <p>The spec is maintained by hand on purpose: it records things no generator can infer — which
 * endpoints can return 409/503 (that depends on {@code @Version} and on {@code findByIdForUpdate}
 * inside the <em>service</em>), why a board the caller cannot see yields 403 while an unknown list
 * id yields 404, and prose like "position is clamped, not rejected". A generated document would be
 * poorer, not richer.
 *
 * <p>What a generator <em>is</em> good at is noticing that an endpoint exists in code but not in
 * the document. So springdoc is on the test classpath only, and this test diffs the document it
 * builds from the live controllers against the committed file — structure only: which operations
 * exist, and which parameters each takes. Status codes, descriptions and schema prose are
 * deliberately out of scope, because that is the part humans curate.
 *
 * <p>Scope is limited to {@code /api/v1/**}: {@code /actuator/**} and {@code /error} are framework
 * surface the spec covers in prose, and {@code /ws/**} is STOMP, not REST.
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("openapi.yaml matches the live controller surface")
class OpenApiContractTest {

    private static final String API_PREFIX = "/api/v1/";
    private static final Set<String> HTTP_METHODS =
            Set.of("get", "put", "post", "delete", "patch", "head", "options", "trace");

    @Autowired
    private WebApplicationContext context;

    /** Built without the security filter chain, so {@code /v3/api-docs} is reachable unauthenticated. */
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    @DisplayName("every controller operation is documented, and nothing is documented that does not exist")
    void operationsMatch() throws Exception {
        Set<String> live = operations(generatedSpec());
        Set<String> committed = operations(committedSpec());

        Set<String> undocumented = new TreeSet<>(live);
        undocumented.removeAll(committed);

        Set<String> phantom = new TreeSet<>(committed);
        phantom.removeAll(live);

        // Soft, so a run that drifts in both directions reports both rather than only the first.
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(undocumented)
                    .as("Operations the controllers serve but openapi.yaml does not document. Add them "
                        + "to the spec, status codes and prose included, rather than deleting this assertion.")
                    .isEmpty();

            softly.assertThat(phantom)
                    .as("Operations openapi.yaml documents but no controller serves. Either the endpoint "
                        + "was removed and the spec was not updated, or the documented path is wrong.")
                    .isEmpty();
        });
    }

    @Test
    @DisplayName("each documented operation takes the parameters the controller declares")
    void parametersMatch() throws Exception {
        Map<String, Set<String>> live = parameters(generatedSpec());
        Map<String, Set<String>> documented = parameters(committedSpec());

        Map<String, String> mismatches = new TreeMap<>();
        live.forEach((operation, actual) -> {
            Set<String> expected = documented.get(operation);
            if (expected == null) {
                return; // operationsMatch() owns that failure; do not report it twice
            }
            if (!expected.equals(actual)) {
                mismatches.put(operation,
                        "controller=" + new TreeSet<>(actual) + " spec=" + new TreeSet<>(expected));
            }
        });

        assertThat(mismatches)
                .as("Parameter names differ between the controllers and openapi.yaml")
                .isEmpty();
    }

    // ── spec sources ──────────────────────────────────────────────────────

    private Map<String, Object> generatedSpec() throws Exception {
        String json = mockMvc.perform(get("/v3/api-docs"))
                .andReturn().getResponse().getContentAsString();
        assertThat(json).as("springdoc returned nothing for /v3/api-docs").isNotBlank();
        return new ObjectMapper().readValue(json, new TypeReference<Map<String, Object>>() {});
    }

    private Map<String, Object> committedSpec() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("openapi.yaml")) {
            assertThat(in).as("openapi.yaml is not on the classpath").isNotNull();
            return new Yaml().load(in);
        }
    }

    // ── extraction ────────────────────────────────────────────────────────

    /** {@code "GET /api/v1/boards"} for every REST operation in the document. */
    private Set<String> operations(Map<String, Object> spec) {
        Set<String> result = new TreeSet<>();
        forEachOperation(spec, (method, path) -> result.add(method.toUpperCase() + " " + path));
        return result;
    }

    /** Operation key to the parameter names it declares, with path-level parameters merged in. */
    private Map<String, Set<String>> parameters(Map<String, Object> spec) {
        Map<String, Set<String>> result = new LinkedHashMap<>();

        section(spec, "paths").forEach((path, value) -> {
            if (!path.startsWith(API_PREFIX)) {
                return;
            }
            Map<String, Object> item = asMap(value);
            Set<String> shared = parameterNames(spec, item.get("parameters"));

            item.forEach((key, operation) -> {
                if (!HTTP_METHODS.contains(key)) {
                    return;
                }
                Set<String> names = new LinkedHashSet<>(shared);
                names.addAll(parameterNames(spec, asMap(operation).get("parameters")));
                result.put(key.toUpperCase() + " " + path, names);
            });
        });
        return result;
    }

    /** Resolves {@code $ref} pointers into components as well as inline parameter objects. */
    private Set<String> parameterNames(Map<String, Object> spec, Object parameters) {
        Set<String> names = new LinkedHashSet<>();
        if (!(parameters instanceof List<?> list)) {
            return names;
        }
        for (Object element : list) {
            Map<String, Object> parameter = asMap(element);
            if (parameter.get("$ref") instanceof String pointer) {
                parameter = resolve(spec, pointer);
            }
            Object name = parameter.get("name");
            if (name != null) {
                names.add(name.toString());
            }
        }
        return names;
    }

    private Map<String, Object> resolve(Map<String, Object> spec, String pointer) {
        Object current = spec;
        for (String segment : pointer.replaceFirst("^#/", "").split("/")) {
            current = asMap(current).get(segment);
            if (current == null) {
                return Map.of();
            }
        }
        return asMap(current);
    }

    private void forEachOperation(Map<String, Object> spec, OperationVisitor visitor) {
        section(spec, "paths").forEach((path, value) -> {
            if (!path.startsWith(API_PREFIX)) {
                return;
            }
            asMap(value).forEach((key, operation) -> {
                if (HTTP_METHODS.contains(key)) {
                    visitor.visit(key, path);
                }
            });
        });
    }

    private Map<String, Object> section(Map<String, Object> spec, String name) {
        return asMap(spec.get(name));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : Map.of();
    }

    @FunctionalInterface
    private interface OperationVisitor {
        void visit(String method, String path);
    }
}
