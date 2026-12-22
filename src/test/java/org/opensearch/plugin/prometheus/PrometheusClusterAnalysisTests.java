/*
 * Copyright OpenSearch Contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.prometheus;

import org.opensearch.Version;
import org.opensearch.action.admin.cluster.node.stats.NodeStats;
import org.opensearch.action.admin.cluster.stats.AnalysisStats;
import org.opensearch.cluster.ClusterName;
import org.opensearch.cluster.ClusterState;
import org.opensearch.cluster.metadata.IndexMetadata;
import org.opensearch.cluster.metadata.Metadata;
import org.opensearch.common.settings.Settings;
import org.opensearch.plugin.prometheus.collector.PrometheusMetricsCatalog;
import org.opensearch.plugin.prometheus.collector.PrometheusMetricsCollector;
import org.opensearch.test.OpenSearchTestCase;

import java.io.IOException;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Tests of the metrics that are built from the "indices.analysis" statistics of the cluster.
 */
public class PrometheusClusterAnalysisTests extends OpenSearchTestCase {

    private static final String USAGE = "cluster_analysis_usage_number";
    private static final String INDICES = "cluster_analysis_indices_number";

    public void testAnalysisComponentsAreExposed() throws IOException {
        String text = collect(AnalysisStats.of(state(first(), second(), plain())));

        assertComponent(text, "analyzer_type", "custom", 2, 2);
        assertComponent(text, "built_in_tokenizer", "standard", 2, 2);
        assertComponent(text, "built_in_char_filter", "html_strip", 1, 1);
        assertComponent(text, "built_in_filter", "lowercase", 1, 1);
        assertComponent(text, "built_in_filter", "stop", 1, 1);
        assertComponent(text, "filter_type", "stop", 1, 1);
        assertComponent(text, "built_in_analyzer", "english", 1, 1);
    }

    public void testUsageAndIndexCountsAreExportedSeparately() throws IOException {
        // "english" is used by one field of the first index and by two fields of the third one
        String text = collect(AnalysisStats.of(state(first(), third())));

        assertComponent(text, "built_in_analyzer", "english", 3, 2);
    }

    public void testComponentTypesThatIndicesDefineAreExposed() throws IOException {
        String text = collect(AnalysisStats.of(state(third())));

        assertComponent(text, "tokenizer_type", "ngram", 1, 1);
        assertComponent(text, "char_filter_type", "mapping", 1, 1);
        assertFalse(text, text.contains("name=\"my_tokenizer\""));
        assertFalse(text, text.contains("name=\"my_char_filter\""));
    }

    public void testNamesThatUsersGiveTheirComponentsAreNotExposed() throws IOException {
        String text = collect(AnalysisStats.of(state(first(), second(), plain())));

        // "my_analyzer" (referenced by a field of the first index) and "my_stop" are defined by the indices themselves
        assertFalse(text, text.contains("name=\"my_analyzer\""));
        assertFalse(text, text.contains("name=\"my_stop\""));
    }

    public void testComponentsThatAreNotUsedHaveNoSamples() throws IOException {
        String text = collect(AnalysisStats.of(state(first(), second(), plain())));

        assertTrue(text, samples(text, "opensearch_" + USAGE + "{").stream().noneMatch(line -> line.contains("kind=\"tokenizer_type\"")));
        assertTrue(text, samples(text, "opensearch_" + USAGE + "{").stream().noneMatch(line -> line.contains("kind=\"char_filter_type\"")));
    }

    public void testIndicesWithoutAnalysisSettingsHaveNoSamples() throws IOException {
        String text = collect(AnalysisStats.of(state(plain())));

        assertTrue(text, samples(text, "opensearch_" + USAGE + "{").isEmpty());
        assertTrue(text, samples(text, "opensearch_" + INDICES + "{").isEmpty());
    }

    public void testNothingIsExposedWithoutStatistics() throws IOException {
        String text = collect(null);

        // the metrics are registered, as the other optional groups, but there are no samples
        assertTrue(text, text.contains("# TYPE opensearch_" + USAGE + " gauge"));
        assertTrue(text, text.contains("# TYPE opensearch_" + INDICES + " gauge"));
        assertTrue(text, samples(text, "opensearch_" + USAGE + "{").isEmpty());
        assertTrue(text, samples(text, "opensearch_" + INDICES + "{").isEmpty());
    }

    public void testAllSamplesCarryTheClusterName() throws IOException {
        String text = collect(AnalysisStats.of(state(first(), second())));

        Set<String> usage = samples(text, "opensearch_" + USAGE + "{");
        assertFalse(usage.isEmpty());
        for (String sample : usage) {
            assertTrue(sample, sample.contains("cluster=\"test-cluster\""));
        }
    }

    /** An index with a custom analyzer of the built-in tokenizer and filters, and fields that use a built-in and its own analyzer. */
    private static IndexMetadata first() throws IOException {
        Settings analysis = Settings.builder()
                .put("index.analysis.analyzer.my_analyzer.type", "custom")
                .put("index.analysis.analyzer.my_analyzer.tokenizer", "standard")
                .putList("index.analysis.analyzer.my_analyzer.filter", "lowercase", "stop")
                .build();
        return index("first", analysis,
                "{\"properties\":{\"title\":{\"type\":\"text\",\"analyzer\":\"english\"},"
                        + "\"body\":{\"type\":\"text\",\"analyzer\":\"my_analyzer\"}}}");
    }

    /** An index with a custom analyzer that uses a built-in character filter and a token filter that is defined by the index. */
    private static IndexMetadata second() throws IOException {
        Settings analysis = Settings.builder()
                .put("index.analysis.analyzer.other.type", "custom")
                .put("index.analysis.analyzer.other.tokenizer", "standard")
                .putList("index.analysis.analyzer.other.char_filter", "html_strip")
                .putList("index.analysis.analyzer.other.filter", "my_stop")
                .put("index.analysis.filter.my_stop.type", "stop")
                .build();
        return index("second", analysis, null);
    }

    /** An index with a tokenizer and a character filter that it defines itself, and two fields that use a built-in analyzer. */
    private static IndexMetadata third() throws IOException {
        Settings analysis = Settings.builder()
                .put("index.analysis.analyzer.grams.type", "custom")
                .put("index.analysis.analyzer.grams.tokenizer", "my_tokenizer")
                .putList("index.analysis.analyzer.grams.char_filter", "my_char_filter")
                .put("index.analysis.tokenizer.my_tokenizer.type", "ngram")
                .put("index.analysis.char_filter.my_char_filter.type", "mapping")
                .putList("index.analysis.char_filter.my_char_filter.mappings", "a => b")
                .build();
        return index("third", analysis,
                "{\"properties\":{\"title\":{\"type\":\"text\",\"analyzer\":\"english\"},"
                        + "\"summary\":{\"type\":\"text\",\"analyzer\":\"english\"}}}");
    }

    private static IndexMetadata plain() throws IOException {
        return index("plain", Settings.EMPTY, "{\"properties\":{\"id\":{\"type\":\"keyword\"}}}");
    }

    private static IndexMetadata index(String name, Settings analysis, String mapping) throws IOException {
        Settings settings = Settings.builder()
                .put(IndexMetadata.SETTING_VERSION_CREATED, Version.CURRENT)
                .put(IndexMetadata.SETTING_NUMBER_OF_SHARDS, 1)
                .put(IndexMetadata.SETTING_NUMBER_OF_REPLICAS, 0)
                .put(analysis)
                .build();
        IndexMetadata.Builder builder = IndexMetadata.builder(name).settings(settings);
        if (mapping != null) {
            builder.putMapping(mapping);
        }
        return builder.build();
    }

    private static ClusterState state(IndexMetadata... indices) {
        Metadata.Builder metadata = Metadata.builder();
        for (IndexMetadata index : indices) {
            metadata.put(index, false);
        }
        return ClusterState.builder(new ClusterName("test-cluster")).metadata(metadata).build();
    }

    private static String collect(AnalysisStats analysisStats) throws IOException {
        PrometheusMetricsCollector collector = new PrometheusMetricsCollector(
                new PrometheusMetricsCatalog("test-cluster", "test-cluster-uuid", "opensearch_"), false, false);
        collector.registerMetrics();
        collector.updateMetrics("origin", "origin-id", null, new NodeStats[0], null, null, analysisStats, null);
        return collector.getTextContent();
    }

    private static Set<String> samples(String text, String prefix) {
        return text.lines().filter(line -> line.startsWith(prefix)).collect(Collectors.toSet());
    }

    private static void assertComponent(String text, String kind, String name, double usage, double indices) {
        assertSample(text, USAGE, usage, kind, name);
        assertSample(text, INDICES, indices, kind, name);
    }

    private static void assertSample(String text, String metric, double expected, String kind, String name) {
        Set<String> matches = samples(text, "opensearch_" + metric + "{").stream()
                .filter(line -> line.contains("kind=\"" + kind + "\"") && line.contains("name=\"" + name + "\""))
                .collect(Collectors.toSet());
        assertEquals("Expected one sample for " + metric + " " + Arrays.asList(kind, name) + " in " + text, 1, matches.size());
        String sample = matches.iterator().next();
        assertEquals(sample, expected, Double.parseDouble(sample.substring(sample.lastIndexOf(' ') + 1)), 0.0);
        assertTrue(text.contains("# TYPE opensearch_" + metric + " gauge"));
    }
}
