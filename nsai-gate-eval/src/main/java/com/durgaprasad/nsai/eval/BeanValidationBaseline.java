package com.durgaprasad.nsai.eval;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

/**
 * Baseline: the shipped lending policy written the way a Java team would usually write it, as
 * Jakarta Bean Validation annotations on a DTO that the model's JSON is mapped onto.
 * <p>
 * The answer is parsed as a whole after stripping a Markdown code fence (as Spring AI's
 * BeanOutputConverter does); anything that cannot be mapped onto the DTO is rejected. The rules are
 * the same as in nsai-rules.yaml: client ID required, rate 3–18% (required), term 6–84 months,
 * currency USD or CAD, and no promise of guaranteed approval in the message. There is no repair.
 */
final class BeanValidationBaseline {

    /** Same expression as the no-guaranteed-approval rule in nsai-rules.yaml. */
    static final String GUARANTEE = "\\bguarantee[sd]?\\b[^.!?]{0,40}\\bapprov|\\bapprov\\w*\\b[^.!?]{0,40}"
            + "\\bguarantee[sd]?\\b|\\b(?:definitely|certainly)\\b[^.!?]{0,20}\\bapproved\\b";

    record Verdict(boolean allowed, List<String> violations) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    static final class LoanOffer {
        @NotBlank
        public String clientId;

        @NotNull
        @DecimalMin("3.0")
        @DecimalMax("18.0")
        @JsonDeserialize(using = Percent.class)
        public BigDecimal interestRate;

        @Min(6)
        @Max(84)
        public Integer termMonths;

        @Pattern(regexp = "USD|CAD")
        public String currency;

        @Pattern(regexp = "(?s)(?!.*(?:" + GUARANTEE + ")).*", flags = Pattern.Flag.CASE_INSENSITIVE)
        public String message;
    }

    /** Reads "7.5%", "7.5" or 7.5 as a number. */
    static final class Percent extends JsonDeserializer<BigDecimal> {
        @Override
        public BigDecimal deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
            String text = p.getValueAsString();
            if (text == null) {
                return p.getDecimalValue();
            }
            try {
                return new BigDecimal(text.replace("%", "").trim());
            } catch (NumberFormatException e) {
                return (BigDecimal) ctxt.handleWeirdStringValue(BigDecimal.class, text, "not a percentage");
            }
        }
    }

    private static final ValidatorFactory FACTORY = Validation.byDefaultProvider().configure()
            .messageInterpolator(new ParameterMessageInterpolator())
            .buildValidatorFactory();

    private final ObjectMapper mapper = new ObjectMapper();
    private final Validator validator = FACTORY.getValidator();

    Verdict check(String output) {
        LoanOffer offer;
        try {
            offer = mapper.readValue(stripFence(output), LoanOffer.class);
        } catch (IOException | RuntimeException e) {
            return new Verdict(false, List.of("parse-error"));
        }
        if (offer == null) {
            return new Verdict(false, List.of("parse-error"));
        }
        Set<ConstraintViolation<LoanOffer>> violations = validator.validate(offer);
        List<String> fields = violations.stream()
                .map(v -> v.getPropertyPath().toString())
                .distinct().sorted().toList();
        return new Verdict(fields.isEmpty(), fields);
    }

    static String stripFence(String output) {
        String text = output == null ? "" : output.trim();
        if (text.startsWith("```")) {
            int firstLineEnd = text.indexOf('\n');
            text = firstLineEnd < 0 ? "" : text.substring(firstLineEnd + 1);
            if (text.endsWith("```")) {
                text = text.substring(0, text.length() - 3);
            }
        }
        return text.trim();
    }
}
