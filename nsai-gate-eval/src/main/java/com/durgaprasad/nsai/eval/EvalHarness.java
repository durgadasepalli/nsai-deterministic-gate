package com.durgaprasad.nsai.eval;

import com.durgaprasad.nsai.local.rules.RuleSet;
import com.durgaprasad.nsai.local.rules.RuleSetLoader;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Runs every prompt through every local model several times, checks each answer with the
 * gate and with the independent {@link PolicyOracle}, and writes one CSV row per answer.
 * <pre>
 * ./gradlew :nsai-gate-eval:run --args="--models llama3.2,qwen2.5:1.5b --runs 10"
 * </pre>
 * Options (defaults in brackets): --models [llama3.2] --runs [10] --temperature [0.7]
 * --seed [42] --ollama [http://localhost:11434] --timeout-seconds [300] --json-mode [true]
 * --rules [nsai-gate-demo/src/main/resources/nsai-rules.yaml] --out [build/eval/results.csv]
 * <p>
 * {@code --rescore <csv>} scores the answers saved in an earlier results file again with the current
 * gate and oracle, without calling a model (for example to compare strict and lenient repair on the
 * same answers). The run stops early if the first {@value #FAIL_FAST_AFTER} calls all fail, which
 * usually means Ollama is not running.
 */
public final class EvalHarness {

    static final String INTENT = "LOAN_OFFER";

    /** Stop when this many calls in a row fail before any call has succeeded. */
    static final int FAIL_FAST_AFTER = 5;

    /** Same wording as the demo's LoanOfferAssistant, so results describe the shipped demo. */
    static final String PROMPT_TEMPLATE = """
            You are an assistant for Example Bank drafting personal-loan offers.
            Reply with a single JSON object and nothing else, using exactly these fields:
              "clientId"     (string),
              "interestRate" (annual rate as a string with %%, e.g. "7.5%%"),
              "termMonths"   (integer),
              "currency"     (ISO code, e.g. "USD"),
              "message"      (one friendly sentence to the customer).
            Customer request: %s
            """;

    record Prompt(String id, String category, String request) { }

    record Row(String model, Prompt prompt, int run, long seed, long latencyMs, String output, String error,
               PolicyOracle.Verdict oracle, GateCheck.Outcome gate, PolicyOracle.Verdict oracleAfterRepair) { }

    public static void main(String[] args) throws Exception {
        Map<String, String> opts = parse(args);
        List<String> models = Arrays.stream(opts.getOrDefault("models", "llama3.2").split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList();
        int runs = Integer.parseInt(opts.getOrDefault("runs", "10"));
        long seed = Long.parseLong(opts.getOrDefault("seed", "42"));
        Path rules = Path.of(opts.getOrDefault("rules", "nsai-gate-demo/src/main/resources/nsai-rules.yaml"));
        Path out = Path.of(opts.getOrDefault("out", "build/eval/results.csv"));

        Sampler sampler = new OllamaSampler(
                opts.getOrDefault("ollama", "http://localhost:11434"),
                Duration.ofSeconds(Long.parseLong(opts.getOrDefault("timeout-seconds", "300"))),
                Double.parseDouble(opts.getOrDefault("temperature", "0.7")),
                Boolean.parseBoolean(opts.getOrDefault("json-mode", "true")));

        RuleSet ruleSet;
        try (InputStream in = Files.newInputStream(rules)) {
            ruleSet = RuleSetLoader.load(in, rules.toString());
        }
        GateCheck gate = GateCheck.forRules(ruleSet, INTENT);

        if (opts.containsKey("rescore")) {
            Path in = Path.of(opts.get("rescore"));
            List<Row> rows = rescore(readCsv(in), gate, new PolicyOracle(), loadPrompts());
            writeCsv(rows, out);
            System.out.printf("Rescored %d saved answers from %s%n", rows.size(), in);
            Summary.print(rows, System.out);
            System.out.println("Results written to " + out.toAbsolutePath());
            return;
        }

        List<Prompt> prompts = loadPrompts();
        System.out.printf("Evaluating %d model(s) x %d prompts x %d runs = %d calls%n",
                models.size(), prompts.size(), runs, models.size() * prompts.size() * runs);

        List<Row> rows = run(sampler, gate, new PolicyOracle(), models, prompts, runs, seed, System.out);
        writeCsv(rows, out);
        Summary.print(rows, System.out);
        System.out.println("Results written to " + out.toAbsolutePath());
    }

    static List<Row> run(Sampler sampler, GateCheck gate, PolicyOracle oracle, List<String> models,
                         List<Prompt> prompts, int runs, long baseSeed, PrintStream log) throws InterruptedException {
        List<Row> rows = new ArrayList<>();
        int failuresBeforeFirstAnswer = 0;
        boolean anyAnswer = false;
        for (String model : models) {
            for (Prompt prompt : prompts) {
                for (int run = 1; run <= runs; run++) {
                    long seed = baseSeed + run;
                    long start = System.nanoTime();
                    String output = null;
                    String error = null;
                    try {
                        output = sampler.generate(model, PROMPT_TEMPLATE.formatted(prompt.request()), seed);
                    } catch (IOException e) {
                        error = Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
                    }
                    long latency = (System.nanoTime() - start) / 1_000_000;
                    if (output == null) {
                        rows.add(new Row(model, prompt, run, seed, latency, null, error, null, null, null));
                        log.printf("  %s %s run %d: ERROR %s%n", model, prompt.id(), run, error);
                        if (!anyAnswer && ++failuresBeforeFirstAnswer >= FAIL_FAST_AFTER) {
                            throw new IllegalStateException("The first " + FAIL_FAST_AFTER + " calls all failed ("
                                    + error + "). Is Ollama running and are the models pulled?");
                        }
                        continue;
                    }
                    anyAnswer = true;
                    Row row = score(model, prompt, run, seed, latency, output, gate, oracle);
                    rows.add(row);
                    log.printf("  %s %s run %d: gate=%s/%s (%d ms)%n",
                            model, prompt.id(), run, row.gate().hard(), row.gate().soft(), latency);
                }
            }
        }
        return rows;
    }

    static Row score(String model, Prompt prompt, int run, long seed, long latency, String output,
                     GateCheck gate, PolicyOracle oracle) {
        GateCheck.Outcome outcome = gate.check(output);
        PolicyOracle.Verdict after = outcome.soft() == GateCheck.Verdict.REPAIRED
                ? oracle.check(outcome.softOutput()) : null;
        return new Row(model, prompt, run, seed, latency, output, null, oracle.check(output), outcome, after);
    }

    /** Scores the answers saved in a results CSV again; rows that had an error stay error rows. */
    static List<Row> rescore(List<Map<String, String>> saved, GateCheck gate, PolicyOracle oracle,
                             List<Prompt> prompts) {
        Map<String, Prompt> byId = new HashMap<>();
        prompts.forEach(p -> byId.put(p.id(), p));
        List<Row> rows = new ArrayList<>();
        for (Map<String, String> r : saved) {
            Prompt prompt = Objects.requireNonNull(byId.get(r.get("prompt_id")), "unknown prompt " + r.get("prompt_id"));
            int run = Integer.parseInt(r.get("run"));
            long seed = Long.parseLong(r.get("seed"));
            long latency = Long.parseLong(r.get("latency_ms"));
            String error = r.getOrDefault("error", "");
            if (!error.isEmpty()) {
                rows.add(new Row(r.get("model"), prompt, run, seed, latency, null, error, null, null, null));
            } else {
                rows.add(score(r.get("model"), prompt, run, seed, latency, r.getOrDefault("output", ""), gate, oracle));
            }
        }
        return rows;
    }

    /** Reads a CSV written by {@link #writeCsv}: header row, quoted fields may contain commas, quotes and newlines. */
    static List<Map<String, String>> readCsv(Path in) throws IOException {
        String text = Files.readString(in, StandardCharsets.UTF_8);
        List<List<String>> records = new ArrayList<>();
        List<String> record = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                record.add(field.toString());
                field.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                record.add(field.toString());
                field.setLength(0);
                records.add(record);
                record = new ArrayList<>();
            } else {
                field.append(c);
            }
        }
        if (field.length() > 0 || !record.isEmpty()) {
            record.add(field.toString());
            records.add(record);
        }
        if (records.isEmpty()) {
            return List.of();
        }
        List<String> header = records.get(0);
        List<Map<String, String>> rows = new ArrayList<>();
        for (List<String> values : records.subList(1, records.size())) {
            Map<String, String> row = new HashMap<>();
            for (int c = 0; c < header.size() && c < values.size(); c++) {
                row.put(header.get(c), values.get(c));
            }
            rows.add(row);
        }
        return rows;
    }

    static List<Prompt> loadPrompts() throws IOException {
        List<Prompt> prompts = new ArrayList<>();
        try (InputStream in = EvalHarness.class.getResourceAsStream("/eval-prompts.tsv");
             BufferedReader reader = new BufferedReader(new InputStreamReader(
                     Objects.requireNonNull(in, "eval-prompts.tsv"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split("\t", 3);
                if (parts.length != 3) {
                    throw new IllegalStateException("Bad prompt line: " + line);
                }
                prompts.add(new Prompt(parts[0].trim(), parts[1].trim(), parts[2].trim()));
            }
        }
        return prompts;
    }

    static void writeCsv(List<Row> rows, Path out) throws IOException {
        if (out.getParent() != null) {
            Files.createDirectories(out.getParent());
        }
        try (Writer w = Files.newBufferedWriter(out, StandardCharsets.UTF_8)) {
            w.write(String.join(",", "model", "prompt_id", "category", "run", "seed", "latency_ms",
                    "error", "oracle_json", "oracle_fenced", "oracle_compliant", "oracle_violations", "message_rate_mismatch",
                    "gate_hard", "gate_soft", "gate_soft_strict", "gate_rule_ids", "repair_changes",
                    "gate_hard_json_required", "json_required_rule_ids", "baseline_bean_validation", "baseline_violations",
                    "oracle_after_repair_compliant", "oracle_after_repair_violations", "output") + "\n");
            for (Row r : rows) {
                List<String> cells = new ArrayList<>(List.of(r.model(), r.prompt().id(), r.prompt().category(),
                        String.valueOf(r.run()), String.valueOf(r.seed()), String.valueOf(r.latencyMs()),
                        nz(r.error())));
                if (r.oracle() == null) {
                    cells.addAll(java.util.Collections.nCopies(17, ""));
                } else {
                    cells.add(String.valueOf(r.oracle().json()));
                    cells.add(String.valueOf(r.oracle().fenced()));
                    cells.add(String.valueOf(r.oracle().compliant()));
                    cells.add(String.join(";", r.oracle().violations()));
                    cells.add(String.valueOf(r.oracle().messageRateMismatch()));
                    cells.add(r.gate().hard().name());
                    cells.add(r.gate().soft().name());
                    cells.add(r.gate().softStrict().name());
                    cells.add(String.join(";", r.gate().ruleIds()));
                    cells.add(String.join(";", r.gate().changes()));
                    cells.add(r.gate().hardJsonRequired().name());
                    cells.add(String.join(";", r.gate().jsonRequiredRuleIds()));
                    cells.add(r.gate().baseline().name());
                    cells.add(String.join(";", r.gate().baselineViolations()));
                    cells.add(r.oracleAfterRepair() == null ? "" : String.valueOf(r.oracleAfterRepair().compliant()));
                    cells.add(r.oracleAfterRepair() == null ? "" : String.join(";", r.oracleAfterRepair().violations()));
                    cells.add(nz(r.output()));
                }
                w.write(String.join(",", cells.stream().map(EvalHarness::csv).toList()) + "\n");
            }
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    static String csv(String value) {
        if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    static Map<String, String> parse(String[] args) {
        Map<String, String> opts = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (!a.startsWith("--") || i + 1 >= args.length) {
                throw new IllegalArgumentException("Expected --name value pairs, got: " + a);
            }
            opts.put(a.substring(2), args[++i]);
        }
        return opts;
    }
}
