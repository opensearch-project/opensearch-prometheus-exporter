/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.prometheus.benchmark;

import org.opensearch.common.SuppressForbidden;
import org.opensearch.common.xcontent.json.JsonXContent;
import org.opensearch.core.xcontent.DeprecationHandler;
import org.opensearch.core.xcontent.NamedXContentRegistry;
import org.opensearch.core.xcontent.XContentParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Compares two versions of the plugin and prints a Markdown table. The directory given as the argument contains one JMH
 * result per round and version, {@code base-1.json}, {@code change-1.json} and so on, and the output of {@link ResponseSize}
 * for each version, {@code base-size.txt} and {@code change-size.txt}. Results of OpenSearch Benchmark are used if the directory
 * contains {@code base-cluster-1.json}, {@code change-cluster-1.json} and so on.
 */
public final class CompareResults {
    /** Differences below this are not reported as a change, even if they are larger than the noise. */
    static final double MIN_DIFFERENCE = 0.01;
    private static final int MIN_ROUNDS = 3;
    /** If more requests of a round fail, its times are left out: a rejected request is very fast. */
    private static final double MAX_FAILED = 0.1;
    private static final String ALLOCATION = "gc.alloc.rate.norm";

    private CompareResults() {
    }

    @SuppressForbidden(reason = "command line tool")
    public static void main(String[] args) throws IOException {
        Path dir = Path.of(args[0]);
        System.out.print(report(read(dir, "base"), read(dir, "change")));
    }

    static String report(Map<String, List<Double>> base, Map<String, List<Double>> change) {
        StringBuilder out = new StringBuilder("| Scenario | Benchmark | Result | Base | Change | Difference | Noise | Verdict |\n"
                + "| --- | --- | --- | ---: | ---: | ---: | ---: | --- |\n");
        for (Map.Entry<String, List<Double>> entry : base.entrySet()) {
            List<Double> b = entry.getValue();
            List<Double> c = change.get(entry.getKey());
            if (c == null || Collections.max(b) == 0 && Collections.max(c) == 0) {
                continue;
            }
            // Sizes are the same in every round, so there is no noise to compare with
            boolean exact = entry.getKey().contains("| response |");
            boolean relative = !exact && median(b) > 0 && median(c) > 0;
            out.append(String.format(Locale.ROOT, "| %s | %s | %s | %s | %s | %s |%n", entry.getKey(),
                    format(median(b)), format(median(c)),
                    median(b) > 0 ? String.format(Locale.ROOT, "%+.1f%%", 100 * difference(b, c)) : "-",
                    !relative ? "-" : String.format(Locale.ROOT, "%.1f%%", 100 * Math.max(spread(b), spread(c))),
                    verdict(b, c, exact)));
        }
        return out.toString();
    }

    /** A change is reported only if the results of the two versions do not overlap in any round. */
    static String verdict(List<Double> base, List<Double> change, boolean exact) {
        if (!exact && Math.min(base.size(), change.size()) < MIN_ROUNDS) {
            return "too few rounds";
        }
        boolean lower = Collections.max(change) < Collections.min(base);
        boolean higher = Collections.min(change) > Collections.max(base);
        if (Math.abs(difference(base, change)) < MIN_DIFFERENCE || !lower && !higher) {
            return "no clear change";
        }
        return lower ? "**lower**" : "**higher**";
    }

    static double difference(List<Double> base, List<Double> change) {
        return median(base) == median(change) ? 0 : median(change) / median(base) - 1;
    }

    /** The distance between the lowest and the highest round, relative to the median. */
    static double spread(List<Double> values) {
        return (Collections.max(values) - Collections.min(values)) / median(values);
    }

    static double median(List<Double> values) {
        List<Double> sorted = values.stream().sorted().toList();
        int middle = sorted.size() / 2;
        return sorted.size() % 2 == 1 ? sorted.get(middle) : (sorted.get(middle - 1) + sorted.get(middle)) / 2;
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, value < 100 ? "%.2f" : "%,.0f", value);
    }

    static Map<String, List<Double>> read(Path dir, String version) throws IOException {
        Map<String, List<Double>> results = new TreeMap<>();
        for (int round = 1; Files.exists(dir.resolve(version + "-cluster-" + round + ".json")); round++) {
            readCluster(results, dir.resolve(version + "-cluster-" + round + ".json"));
        }
        for (int round = 1; Files.exists(dir.resolve(version + "-" + round + ".json")); round++) {
            for (Object item : parse(dir.resolve(version + "-" + round + ".json"))) {
                Map<?, ?> run = (Map<?, ?>) item;
                String benchmark = (String) run.get("benchmark");
                String key = ((Map<?, ?>) run.get("params")).get("scenario") + " | "
                        + benchmark.substring(benchmark.lastIndexOf('.') + 1) + " | ";
                add(results, key + "time, ms", score(run.get("primaryMetric")));
                Object allocation = ((Map<?, ?>) run.get("secondaryMetrics")).get(ALLOCATION);
                if (allocation != null) {
                    add(results, key + "allocated, MB", score(allocation) / 1e6);
                }
            }
        }
        Path sizes = dir.resolve(version + "-size.txt");
        for (String line : Files.exists(sizes) ? Files.readAllLines(sizes) : List.<String>of()) {
            String[] size = line.split(" ");
            add(results, size[0] + " | response | series", Double.parseDouble(size[1]));
            add(results, size[0] + " | response | size, MB", Double.parseDouble(size[2]) / 1e6);
        }
        return results;
    }

    /** Scrapes are reported without, searches with the time that a request had to wait for its turn. */
    private static void readCluster(Map<String, List<Double>> results, Path file) throws IOException {
        Map<?, ?> run;
        try (InputStream in = Files.newInputStream(file); XContentParser parser = parser(in)) {
            run = parser.map();
        }
        String indices = ((Map<?, ?>) run.get("workload-params")).get("indices") + " indices | ";
        for (Object item : (List<?>) ((Map<?, ?>) run.get("results")).get("op_metrics")) {
            Map<?, ?> operation = (Map<?, ?>) item;
            String task = (String) operation.get("task");
            boolean scrape = task.startsWith("scrape");
            if (!scrape && !task.startsWith("search")) {
                continue;
            }
            double failed = ((Number) operation.get("error_rate")).doubleValue();
            add(results, indices + task + " | failed, %", 100 * failed);
            if (failed > MAX_FAILED) {
                continue;
            }
            Map<?, ?> times = (Map<?, ?>) operation.get(scrape ? "service_time" : "latency");
            add(results, indices + task + " | median, ms", ((Number) times.get("50_0")).doubleValue());
            // There are too few scrapes for a higher percentile
            String high = scrape ? "90" : "99";
            add(results, indices + task + " | p" + high + ", ms", ((Number) times.get(high + "_0")).doubleValue());
        }
    }

    private static void add(Map<String, List<Double>> results, String key, double value) {
        results.computeIfAbsent(key, k -> new ArrayList<>()).add(value);
    }

    private static double score(Object metric) {
        return ((Number) ((Map<?, ?>) metric).get("score")).doubleValue();
    }

    private static List<Object> parse(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file); XContentParser parser = parser(in)) {
            return parser.list();
        }
    }

    private static XContentParser parser(InputStream in) throws IOException {
        return JsonXContent.jsonXContent.createParser(NamedXContentRegistry.EMPTY,
                DeprecationHandler.THROW_UNSUPPORTED_OPERATION, in);
    }
}
