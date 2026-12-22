/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.prometheus.benchmark;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.opensearch.plugin.prometheus.action.NodePrometheusMetricsResponse;
import org.opensearch.plugin.prometheus.collector.PrometheusMetricsCatalog;
import org.opensearch.plugin.prometheus.collector.PrometheusMetricsCollector;
import org.opensearch.plugin.prometheus.filter.PrometheusActionFilter;
import org.opensearch.plugin.prometheus.rest.PrometheusMetricsResponseBuilder;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * Measures how the response of a scrape is built once the statistics have been collected from the cluster.
 * The phases are cumulative where a phase needs the previous one: the update costs {@code registerAndUpdate - register}.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Fork(value = 1, jvmArgsAppend = {"-Xms4g", "-Xmx4g", "-XX:+UseG1GC"})
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
public class ScrapeResponseBenchmark {
    private static final String PREFIX = "opensearch_";

    @Param({"SMALL", "MEDIUM", "LARGE", "NO_INDICES", "SHARDS", "ALL_NODES"})
    public Scenario scenario;

    private ScrapeInput input;
    private PrometheusMetricsResponseBuilder responseBuilder;
    private PrometheusMetricsCollector updated;

    @Setup
    public void setup() {
        input = new ScrapeInput(scenario);
        responseBuilder = new PrometheusMetricsResponseBuilder(PREFIX, new PrometheusActionFilter(PREFIX));
        updated = registerAndUpdate();
    }

    /** The whole response including its conversion to bytes, the same code as in a real scrape. */
    @Benchmark
    public Object full() throws IOException {
        return responseBuilder.build(input.newResponse(), scenario.indexMetrics, scenario.shardMetrics, true);
    }

    @Benchmark
    public PrometheusMetricsCollector register() {
        PrometheusMetricsCollector collector = new PrometheusMetricsCollector(
                new PrometheusMetricsCatalog(ScrapeInput.CLUSTER_NAME, ScrapeInput.CLUSTER_UUID, PREFIX),
                scenario.indexMetrics, scenario.shardMetrics, true);
        collector.registerMetrics();
        return collector;
    }

    @Benchmark
    public PrometheusMetricsCollector registerAndUpdate() {
        PrometheusMetricsCollector collector = register();
        NodePrometheusMetricsResponse response = input.newResponse();
        collector.updateMetrics("opensearch-node-0", "benchmarkNodeId0000000", response.getClusterHealth(), response.getNodeStats(),
                response.getIndicesStats(), response.getClusterStatsData(), response.getAnalysisStats());
        return collector;
    }

    /**
     * Renders metrics that are already updated, without the metrics of the action filter and the conversion to bytes.
     * The order of the metrics differs between JVMs, and so can the allocated memory; {@link #full()} averages over many orders.
     */
    @Benchmark
    public Object render() throws IOException {
        return updated.getTextContent();
    }
}
