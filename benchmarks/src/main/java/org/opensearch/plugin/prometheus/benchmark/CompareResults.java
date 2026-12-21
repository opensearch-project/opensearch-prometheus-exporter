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
 * for each version, {@code base-size.txt} and {@code change-size.txt}.
 */
public final class CompareResults {
    /** Differences below this are not reported as a change, even if they are larger than the noise. */
    static final double MIN_DIFFERENCE = 0.01;
    private static final int MIN_ROUNDS = 3;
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
            if (c == null) {
                continue;
            }
            // Sizes are the same in every round, so there is no noise to compare with
            boolean exact = entry.getKey().contains("| response |");
            out.append(String.format(Locale.ROOT, "| %s | %s | %s | %+.1f%% | %s | %s |%n", entry.getKey(),
                    format(median(b)), format(median(c)), 100 * difference(b, c),
                    exact ? "-" : String.format(Locale.ROOT, "%.1f%%", 100 * Math.max(spread(b), spread(c))),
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
        return median(change) / median(base) - 1;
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
        for (String line : Files.readAllLines(dir.resolve(version + "-size.txt"))) {
            String[] size = line.split(" ");
            add(results, size[0] + " | response | series", Double.parseDouble(size[1]));
            add(results, size[0] + " | response | size, MB", Double.parseDouble(size[2]) / 1e6);
        }
        return results;
    }

    private static void add(Map<String, List<Double>> results, String key, double value) {
        results.computeIfAbsent(key, k -> new ArrayList<>()).add(value);
    }

    private static double score(Object metric) {
        return ((Number) ((Map<?, ?>) metric).get("score")).doubleValue();
    }

    private static List<Object> parse(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file);
             XContentParser parser = JsonXContent.jsonXContent.createParser(NamedXContentRegistry.EMPTY,
                     DeprecationHandler.THROW_UNSUPPORTED_OPERATION, in)) {
            return parser.list();
        }
    }
}
