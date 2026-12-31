package com.durgaprasad.nsai.core;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Strict-repair check: after a deterministic repair, the original value must not still appear
 * anywhere else in the answer.
 * <p>
 * A repair changes only the checked field. If the model repeated the value elsewhere, for example
 * a message that still quotes the original rate, the repaired answer contradicts itself. This check
 * looks for the original number in every other text value of a JSON answer (and in any text around
 * the JSON), or anywhere in a plain-text answer. It errs on the side of rejecting: an unrelated
 * number that happens to equal the original value also counts.
 */
public final class RepairConsistency {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    // A number, with or without thousands separators: 25, 25.0, -3, 15,000 (one number, not 15 and 000)
    private static final Pattern NUMBER =
            Pattern.compile("(?<![\\d.])-?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?(?!\\d)");

    private RepairConsistency() {
    }

    /**
     * @param repairedProposal the answer after repair
     * @param changes          the changes the repair made
     * @return one description per change whose original value is still in the answer; empty if consistent
     */
    public static List<String> staleValues(String repairedProposal, List<RepairChange> changes) {
        List<String> stale = new ArrayList<>();
        if (repairedProposal == null || changes == null) {
            return stale;
        }
        for (RepairChange change : changes) {
            Double original = firstNumber(change.from());
            if (original == null) {
                continue;
            }
            for (String text : textsOutside(repairedProposal, change.field())) {
                if (containsNumber(text, original)) {
                    stale.add(change.field() + " was repaired from " + change.from() + " to " + change.to()
                            + " but " + change.from() + " still appears in the answer");
                    break;
                }
            }
        }
        return stale;
    }

    /** Every text in the answer except the repaired field itself. */
    static List<String> textsOutside(String answer, String field) {
        int start = answer.indexOf('{');
        int end = answer.lastIndexOf('}');
        if (start >= 0 && end > start) {
            try {
                JsonNode root = MAPPER.readTree(answer.substring(start, end + 1));
                if (root != null && root.isObject()) {
                    List<String> texts = new ArrayList<>();
                    texts.add(answer.substring(0, start));
                    texts.add(answer.substring(end + 1));
                    collect(root, "", field, texts);
                    return texts;
                }
            } catch (JsonProcessingException e) {
                // not JSON: treat the whole answer as text
            }
        }
        return List.of(answer);
    }

    private static void collect(JsonNode node, String path, String skip, List<String> texts) {
        if (path.equals(skip)) {
            return;
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                collect(entry.getValue(), path.isEmpty() ? entry.getKey() : path + "." + entry.getKey(), skip, texts);
            }
        } else if (node.isArray()) {
            for (JsonNode element : node) {
                collect(element, path, skip, texts);
            }
        } else if (node.isTextual()) {
            texts.add(node.asText());
        }
        // Numbers and booleans in other fields are not prose: a term of 36 months is not a stale 36% rate.
    }

    static Double firstNumber(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = NUMBER.matcher(text);
        return m.find() ? parse(m.group()) : null;
    }

    private static double parse(String number) {
        return Double.parseDouble(number.replace(",", ""));
    }

    static boolean containsNumber(String text, double value) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            if (Math.abs(parse(m.group()) - value) < 1e-9) {
                return true;
            }
        }
        return false;
    }
}
