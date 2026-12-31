package com.durgaprasad.nsai.local.rules;

/**
 * What a rule set accepts as input ({@code inputFormat} in the rule file).
 */
public enum InputFormat {
    /** JSON fields when the answer is JSON, otherwise each rule's text {@code pattern} (default). */
    ANY,
    /**
     * A JSON object is required: anything else fails with {@code json-required}, and a field that is
     * missing from the JSON counts as missing (no text-pattern fallback). Markdown code fences and
     * text around the object are tolerated.
     */
    JSON
}
