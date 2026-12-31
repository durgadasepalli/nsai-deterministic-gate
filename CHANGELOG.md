# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project uses
[Semantic Versioning](https://semver.org/).

## [1.8.0] - 2026-12-31

### Added
- Strict repair, on by default (`nsai.gateway.enforcement.strict-repair=true`). In SOFT_REPAIR
  mode a repaired answer is rejected when the original value still appears elsewhere in it, for
  example a customer message that still quotes 25% after the rate field was clamped to 18%. The
  rejection is logged as `reason=stale-repair` and reported with the rule ID `repair-consistency`.
  The live evaluation found this in 19 of 75 repairs. Set the property to `false` for the 1.7
  behaviour.
- `RepairConsistency`, the check behind strict repair, usable by custom connectors.
- Evaluation harness: `--rescore <csv>` scores saved answers again without calling a model; the
  CSV and summary now include strict soft-mode results and end-to-end counts (answers returned
  to the caller that the reference check rejects). The fixture study reports stale repairs.
- The harness stops after the first 5 calls fail, instead of trying every call when Ollama is
  not running.
- `inputFormat: json` in a rule file: a JSON object is required (rule ID `json-required`) and
  there is no text-pattern fallback for fields missing from the JSON. The default, `any`, keeps
  the previous behaviour.
- Evaluation harness: every answer is also checked by the same rules with `inputFormat: json`
  and by a Bean Validation baseline (the lending policy as Jakarta Bean Validation annotations on
  a DTO), and the summary compares them with the gate, with Wilson 95% intervals.
- Evaluation data in `docs/eval-data/`: the 1,200 live answers (the 600 from November and a
  held-out sample of 600 with new seeds, collected after the rules were frozen), each scored by
  the gate, its variants, the baseline and the reference check, plus the fixture-study results.
- `CITATION.cff` and Zenodo metadata, so each release can be cited with a DOI.

## [1.7.0] - 2026-12-21

### Added
- Spring AI integration: `NsaiGateAdvisor`, a `ChatClient` advisor that makes the same decision as
  `@NSDeterministicGate`. It is registered automatically when Spring AI 1.1.x is on the classpath
  (Spring AI stays an optional dependency) and is set with `nsai.gateway.spring-ai.*`
  (`default-intent`, `source`, `allow-repair`, `register-default`, `enabled`). The intent is set per
  call with the `NsaiGateAdvisor.INTENT` parameter. The advisor fails closed on a missing intent,
  an empty answer or an unknown rule source, and streaming calls are rejected. See "Use with
  Spring AI" in the README.
- `AdvisorParityTest` in `nsai-gate-eval`: the 22 labelled fixtures give the same result through
  the annotation and through the advisor, in both enforcement modes.
- Demo profile `spring-ai`: the three sample requests through a Spring AI `ChatClient` with the
  advisor, using the demo's mock or Ollama LLM (run with `--spring.profiles.active=local,spring-ai`).

### Changed
- The gate's decision moved from `DeterministicGateAspect` into `GateEnforcer`, which the aspect
  and the advisor share. Behaviour, log lines (and their logger name) and exceptions are unchanged.

## [1.6.0] - 2026-12-08

### Added
- Evaluation harness (`nsai-gate-eval`, not published): sends a fixed set of 20 loan requests to
  local Ollama models several times each, checks every answer with the gate (both enforcement
  modes) and with an independent reference check of the policy, and writes one CSV row per answer.
  See `docs/EVALUATION.md`. Answers wrapped in a Markdown code fence are reported as a format
  problem (`oracle_fenced`), separately from policy violations.
- Labelled fixture study in the harness: 22 hand-written answers with expected rule IDs, run with
  `./gradlew :nsai-gate-eval:fixtureStudy`, plus an exploratory timing run in fresh JVMs
  (`fixtureTiming`).
- README section "What the gate covers, and what it doesn't": the gate checks a method's return
  value after the method has run, so side effects inside the method are not undone, retries are
  the caller's responsibility, and self-invocation bypasses the Spring proxy.

### Fixed
- A JSON field set to `null` (for example `"clientId": null`) now counts as missing. Before, the
  evaluator fell back to the field's text pattern, read the word "null" as the value, and let a
  missing required field pass. Found by the evaluation harness.
- The demo's `no-guaranteed-approval` rule (YAML and Neo4j seed) now also catches "approval
  guaranteed" and "you will definitely be approved", wordings local models produced that the
  previous pattern missed.

## [1.5.0] - 2026-10-25

### Added
- **Spring Boot starter** (`nsai-gate-spring-boot-starter`): adding the library to any Spring Boot 3
  application turns the gate on through auto-configuration; no component scanning of the library's
  packages is needed. Rule sources are chosen by properties.
- Maven Central publishing as `io.github.durgadasepalli:nsai-gate-spring-boot-starter`: signed
  artifacts with sources and javadoc, released from a version tag by a GitHub Actions workflow
  (see `RELEASING.md`).

### Changed
- The repository is split into two modules: the library (`nsai-gate-spring-boot-starter`) and the
  demo application (`nsai-gate-demo`). The Docker demos work as before.
- Rules loaded from Neo4j are cached in the library's own Caffeine cache instead of a Spring
  `CacheManager`, so the library no longer replaces the application's cache configuration.
- The Neo4j Java driver is now optional: applications that use graph mode add
  `org.neo4j.driver:neo4j-java-driver` themselves.
- `@NSDeterministicGate(symbolicSource)` now defaults to `LOCAL_RULES`; the old default pointed to a
  mock connector that has been removed.

### Deprecated
- `SymbolicConnector.logDiagnosticData(...)`: never called by the gate; every decision is already in
  the audit log.
- `@NSDeterministicGate(fallbackMethod = ...)`: never implemented; catch `ComplianceViolationException`
  to fall back.

### Removed
- The original startup demo (`DemoAiService`, `MockRdbmsConnector`), replaced by the local-mode demo.

## [1.4.0] - 2026-10-19

The gate can now be tried in five minutes with no cloud account, checks AI answers against
rules you can read, repairs what can be repaired deterministically, and reads rules from
YAML or Neo4j.

### Added
- **YAML rule engine** (`LOCAL_RULES`): `required`, `min`/`max`, `allowed`, `forbidden` and
  `message` per rule; fields read from JSON (dotted paths, arrays) or from free text with a regex,
  checking every occurrence. Safe YAML loading; unknown keys and invalid values stop the
  application at startup. (#20, #21)
- **Local mode**: `docker compose up` runs a loan-offer demo with a mock LLM, or a real local
  model through Ollama (`compose.ollama.yaml`). No cloud account, database or API key. (#23, #24)
- **Vendor-neutral `LlmClient`** with mock and Ollama implementations. (#23)
- **Deterministic repair** in `SOFT_REPAIR` mode: rules marked `repair: clamp` move an
  out-of-range number to the nearest bound; the result is validated again against all rules and
  logged as `verdict=REPAIRED` with each change. `@NSDeterministicGate(allowRepair = false)`
  turns it off per method. (#25)
- **Neo4j rule source** (`NEO4J_RULES`): rules stored as a graph, with intents inheriting the
  rules of other intents (nearest definition wins), the same rule keys and validation as YAML,
  and a per-intent cache (`nsai.gateway.graph.cache-ttl-seconds`). `compose.neo4j.yaml` runs the
  demo against a seeded Neo4j 5. (#28)
- `symbolicSource` accepts property placeholders, e.g. `${app.rule-source:LOCAL_RULES}`. (#28)
- Every gate decision is written as one audit log line:
  `intent=... source=... verdict=ALLOWED|BLOCKED|REPAIRED`. (#19)
- Apache 2.0 license, contributing guide, security policy, code of conduct and issue templates. (#5)
- CI on Java 17 and 21 with coverage, plus smoke tests of both Docker demos. (#6, #28)

### Changed
- **Fail closed**: a `symbolicSource` with no registered connector now throws instead of
  skipping validation (#19); intents with no rules are denied by default (`unknownIntent: deny`). (#20)
- Violations name every failed rule (`ComplianceViolationException.getViolations()`). (#19)
- In `SOFT_REPAIR` mode a proposal that cannot be repaired now throws
  `ComplianceViolationException`, as in `HARD_REJECT`, instead of returning a `"BLOCK: ..."` string. (#25)
- Spring Boot 3.3.0 → 3.5.16, Gradle 8.7 → 8.14.6. (#15, #16, #22)
- README rewritten to describe only what the code does; planned work moved to a roadmap. (#27)

### Deprecated
- `@NSDeterministicGate(enableMLDiagnostics = ...)`: use `allowRepair`. Still honored; will be
  removed in a later release. (#25)

### Removed
- The placeholder ML diagnostic layer (`MlDiagnosticLayer`), which returned a fixed value. (#25)
- The placeholder `Neo4jGraphConnector`, `ComplianceRuleNode` and `ComplianceRuleRepository`,
  and the Spring Data Neo4j dependency (replaced by the Neo4j Java driver). (#28)

### Fixed
- The cache test measured a Mockito stub instead of the cache; it now checks Caffeine's
  hit/miss counters on the real Spring proxy. (#6)

[1.8.0]: https://github.com/durgadasepalli/nsai-deterministic-gate/compare/v1.7.0...v1.8.0
[1.7.0]: https://github.com/durgadasepalli/nsai-deterministic-gate/compare/v1.6.0...v1.7.0
[1.6.0]: https://github.com/durgadasepalli/nsai-deterministic-gate/compare/v1.5.0...v1.6.0
[1.5.0]: https://github.com/durgadasepalli/nsai-deterministic-gate/compare/v1.4.0...v1.5.0
[1.4.0]: https://github.com/durgadasepalli/nsai-deterministic-gate/compare/v1.3.0...v1.4.0
