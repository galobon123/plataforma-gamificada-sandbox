package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.composition.WebStack;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The known stacks of the web stack contract, read from the embedded copy of
 * {@code test-fixtures/fullstack/web-stacks-v1.json}. The copy is byte for byte the fixture (pinned by a test), so a
 * stack id is valid for the api exactly when the contract lists it.
 */
public final class WebStackCatalog {

    /** Classpath location of the embedded contract copy. */
    public static final String RESOURCE = "/web-stacks-v1.json";

    /** The only contract version this reader understands. */
    private static final int CONTRACT_VERSION = 1;

    /** Reader of the contract file. */
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Stack id to stack. */
    private final Map<String, WebStack> stacks;

    /** Lazily loaded copy of the contract. */
    private static final class Holder {
        /** The parsed contract. */
        private static final WebStackCatalog CONTRACT = load();
    }

    private WebStackCatalog(final Map<String, WebStack> byId) {
        this.stacks = Map.copyOf(byId);
    }

    /**
     * @return the catalog of the embedded contract
     */
    public static WebStackCatalog contract() {
        return Holder.CONTRACT;
    }

    /**
     * @param stackId a stack id, as received
     * @return the stack, empty when the contract does not list that exact id
     */
    public Optional<WebStack> find(final String stackId) {
        return stackId == null ? Optional.empty() : Optional.ofNullable(stacks.get(stackId));
    }

    /**
     * @return every known stack id
     */
    public Set<String> ids() {
        return stacks.keySet();
    }

    /**
     * @param json the contract document
     * @return its catalog
     * @throws IllegalStateException when the document is not a version 1 contract
     */
    static WebStackCatalog parse(final String json) {
        final JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (IOException ex) {
            throw new UncheckedIOException("web stack contract is unreadable", ex);
        }
        if (root == null || root.path("contract_version").asInt(-1) != CONTRACT_VERSION
                || !root.path("stacks").isArray()) {
            throw new IllegalStateException("web stack contract: unsupported document");
        }
        final Map<String, WebStack> byId = new LinkedHashMap<>();
        for (final JsonNode node : root.path("stacks")) {
            final WebStack stack = toStack(node);
            if (byId.put(stack.id(), stack) != null) {
                throw new IllegalStateException("web stack contract: duplicate stack id " + stack.id());
            }
        }
        return new WebStackCatalog(byId);
    }

    private static WebStack toStack(final JsonNode node) {
        return new WebStack(node.path("id").asText(), node.path("technology_id").asText(),
                node.path("mode").asText(), node.path("grading_profile").asText(), node.path("status").asText());
    }

    private static WebStackCatalog load() {
        try (InputStream in = WebStackCatalog.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("web stack contract resource is missing: " + RESOURCE);
            }
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException ex) {
            throw new UncheckedIOException("web stack contract is unreadable", ex);
        }
    }
}
