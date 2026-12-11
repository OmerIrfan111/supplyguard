package io.supplyguard.analyzer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;

/** Reads the dependency sections of {@code package.json}. Input is untrusted. Thread-safe. */
public final class PackageJsonParser {
    private static final ObjectMapper JSON = new ObjectMapper();

    private PackageJsonParser() {}

    /**
     * Reads the declared dependencies.
     *
     * @param json content of a package.json file
     * @return version ranges by package name, from {@code dependencies} and {@code
     *     devDependencies}; empty if neither exists
     * @throws ParseFailure if json is not a JSON object, a section is not an object, or a range is
     *     not text
     * @requires json is not null
     * @ensures the result cannot be modified
     */
    public static Map<String, String> parse(String json) {
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (JsonProcessingException e) {
            throw new ParseFailure("package.json is not valid JSON");
        }
        if (root == null || !root.isObject()) {
            throw new ParseFailure("package.json must be a JSON object");
        }
        Map<String, String> ranges = new LinkedHashMap<>();
        for (String section : new String[] {"dependencies", "devDependencies"}) {
            JsonNode node = root.path(section);
            if (node.isMissingNode()) {
                continue;
            }
            if (!node.isObject()) {
                throw new ParseFailure(section + " must be an object");
            }
            node.properties()
                    .forEach(
                            e -> {
                                if (!e.getValue().isTextual()) {
                                    throw new ParseFailure(
                                            "Range of " + e.getKey() + " must be text");
                                }
                                ranges.put(e.getKey(), e.getValue().asText());
                            });
        }
        return Map.copyOf(ranges);
    }
}
