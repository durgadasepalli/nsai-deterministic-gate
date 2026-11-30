package com.durgaprasad.nsai.eval;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Summarises the per-batch timings: mean, median and nearest-rank P95 of batch means, and throughput. */
final class TimingSummary {

    record Stats(int batches, double meanMicros, double medianMicros, double p95Micros, double itemsPerSecond) { }

    static Map<String, Stats> summarise(List<String> lines) {
        Map<String, List<double[]>> byPath = new LinkedHashMap<>();
        for (String path : FixtureStudy.PATHS) {
            byPath.put(path, new ArrayList<>());
        }
        for (String line : lines) {
            if (line.isBlank() || line.startsWith("fork")) {
                continue;
            }
            String[] p = line.split(",");
            byPath.computeIfAbsent(p[2], k -> new ArrayList<>())
                    .add(new double[] {Double.parseDouble(p[3]), Double.parseDouble(p[4])});
        }
        Map<String, Stats> result = new LinkedHashMap<>();
        byPath.forEach((path, rows) -> {
            if (rows.isEmpty()) {
                return;
            }
            List<Double> means = new ArrayList<>();
            double items = 0, nanos = 0;
            for (double[] r : rows) {
                means.add(r[1] / r[0] / 1000.0);
                items += r[0];
                nanos += r[1];
            }
            means.sort(Double::compare);
            double mean = means.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            int n = means.size();
            double median = n % 2 == 1 ? means.get(n / 2) : (means.get(n / 2 - 1) + means.get(n / 2)) / 2;
            double p95 = means.get((int) Math.ceil(0.95 * n) - 1);
            result.put(path, new Stats(n, mean, median, p95, items / (nanos / 1e9)));
        });
        return result;
    }

    static void print(Path csv, PrintStream out) throws IOException {
        Map<String, Stats> stats = summarise(Files.readAllLines(csv, StandardCharsets.UTF_8));
        out.println("path | batches | mean us/item | median | P95 | items/s");
        stats.forEach((path, s) -> out.printf("%s | %d | %.3f | %.3f | %.3f | %.3g%n",
                path, s.batches(), s.meanMicros(), s.medianMicros(), s.p95Micros(), s.itemsPerSecond()));
    }
}
