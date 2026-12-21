/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.prometheus.benchmark;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class CompareResultsTests {

    @Test
    public void testSeparatedRoundsAreAChange() {
        assertEquals("**lower**", CompareResults.verdict(List.of(10.0, 11.0, 12.0), List.of(7.0, 8.0, 9.0), false));
        assertEquals("**higher**", CompareResults.verdict(List.of(7.0, 8.0, 9.0), List.of(10.0, 11.0, 12.0), false));
    }

    @Test
    public void testOverlappingRoundsAreNoise() {
        assertEquals("no clear change", CompareResults.verdict(List.of(10.0, 11.0, 12.0), List.of(8.0, 9.0, 10.5), false));
    }

    @Test
    public void testTinyDifferenceIsNoChange() {
        assertEquals("no clear change",
                CompareResults.verdict(List.of(100.0, 100.0, 100.0), List.of(100.5, 100.5, 100.5), false));
    }

    @Test
    public void testTooFewRounds() {
        assertEquals("too few rounds", CompareResults.verdict(List.of(10.0, 11.0), List.of(1.0, 2.0), false));
        assertEquals("**lower**", CompareResults.verdict(List.of(10.0), List.of(5.0), true));
    }

    @Test
    public void testReport() {
        String report = CompareResults.report(
                Map.of("SMALL | full | time, ms", List.of(10.0, 11.0, 12.0)),
                Map.of("SMALL | full | time, ms", List.of(5.0, 5.5, 6.0)));
        assertTrue(report, report.contains("| SMALL | full | time, ms | 11.00 | 5.50 | -50.0% | 18.2% | **lower** |"));
    }

    @Test
    public void testClusterResults() throws IOException {
        Path dir = Files.createTempDirectory("compare-results");
        Path file = dir.resolve("base-cluster-1.json");
        try {
            Files.writeString(file, "{\"workload-params\": {\"indices\": 100}, \"results\": {\"op_metrics\": ["
                    + "{\"task\": \"scrape\", \"error_rate\": 0, \"service_time\": {\"50_0\": 70, \"90_0\": 80}, \"latency\": {\"50_0\": 1, \"90_0\": 1}},"
                    + "{\"task\": \"search-alone\", \"error_rate\": 0.05, \"service_time\": {\"50_0\": 1, \"99_0\": 1}, \"latency\": {\"50_0\": 5, \"99_0\": 20}},"
                    + "{\"task\": \"search-while-scraping\", \"error_rate\": 0.5, \"latency\": {\"50_0\": 1, \"99_0\": 1}},"
                    + "{\"task\": \"warmup-search\"}]}}");
            assertEquals(Map.of(
                    "100 indices | scrape | median, ms", List.of(70.0), "100 indices | scrape | p90, ms", List.of(80.0),
                    "100 indices | scrape | failed, %", List.of(0.0), "100 indices | search-alone | failed, %", List.of(5.0),
                    "100 indices | search-while-scraping | failed, %", List.of(50.0),
                    "100 indices | search-alone | median, ms", List.of(5.0), "100 indices | search-alone | p99, ms", List.of(20.0)),
                    CompareResults.read(dir, "base"));
        } finally {
            Files.deleteIfExists(file);
            Files.delete(dir);
        }
    }

    @Test
    public void testErrorRates() {
        List<Double> none = List.of(0.0, 0.0, 0.0);
        List<Double> some = List.of(1.0, 2.0, 3.0);
        assertEquals("**lower**", CompareResults.verdict(some, none, false));
        assertEquals("**higher**", CompareResults.verdict(none, some, false));
        String key = "100 indices | search-while-scraping | failed, %";
        String report = CompareResults.report(Map.of(key, some), Map.of(key, none));
        assertTrue(report, report.contains("| 2.00 | 0.00 | -100.0% | - | **lower** |"));
        report = CompareResults.report(Map.of(key, none), Map.of(key, some));
        assertTrue(report, report.contains("| 0.00 | 2.00 | - | - | **higher** |"));
        assertTrue(CompareResults.report(Map.of(key, none), Map.of(key, none)).endsWith("| --- |\n"));
    }
}
