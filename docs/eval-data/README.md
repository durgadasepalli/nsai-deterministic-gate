# Evaluation data (release 1.8.0)

Raw model answers and their scores, so every number in [`docs/EVALUATION.md`](../EVALUATION.md)
can be recomputed. All requests are fictional; no personal data.

| File | What it is |
|---|---|
| `final-reviewed-json.csv` | 400 answers, JSON mode on, seeds 43–52 (collected 2026-11-24) |
| `final-reviewed-text.csv` | 200 answers, JSON mode off, seeds 43–47 |
| `final-heldout-json.csv` | 400 answers, JSON mode on, seeds 101–110 (collected 2026-12-31, rules frozen) |
| `final-heldout-text.csv` | 200 answers, JSON mode off, seeds 101–105 |
| `fixtures-functional.tsv` | the 22 labelled fixtures: expected and observed rule IDs, repairs |
| `fixtures-timing.csv` | the exploratory connector timing (5 JVMs × 12 rounds × 3 paths) |

Models: llama3.2:latest (`a80c4f17acd5`) and qwen2.5:1.5b (`65ec06548149`) via Ollama, CPU
only, temperature 0.7, run *n* uses seed base + *n*. The same 20 requests
(`nsai-gate-eval/src/main/resources/eval-prompts.tsv`) and prompt were used for both samples.

Each CSV row is one answer: model, prompt, seed and latency; the reference check's verdict
(`oracle_*`); the gate in hard, soft and strict-soft mode (`gate_hard`, `gate_soft`,
`gate_soft_strict`), its rule IDs and repairs; the same rules with `inputFormat: json`
(`gate_hard_json_required`); the Bean Validation baseline (`baseline_bean_validation`); the
reference check on the repaired answer; and the raw answer (`output`).

All four files were scored with release 1.8.0 from the saved answers, without calling a model:

```bash
./gradlew :nsai-gate-eval:run --args="--rescore docs/eval-data/final-heldout-json.csv --out build/eval/check.csv"
```

The data is licensed under the Apache License 2.0, like the rest of the repository.
