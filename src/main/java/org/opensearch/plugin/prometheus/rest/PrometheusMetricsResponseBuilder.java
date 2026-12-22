/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.prometheus.rest;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.opensearch.action.admin.cluster.node.info.NodeInfo;
import org.opensearch.core.rest.RestStatus;
import org.opensearch.plugin.prometheus.action.NodePrometheusMetricsResponse;
import org.opensearch.plugin.prometheus.collector.ExporterBuildInfo;
import org.opensearch.plugin.prometheus.collector.PrometheusMetricsCatalog;
import org.opensearch.plugin.prometheus.collector.PrometheusMetricsCollector;
import org.opensearch.plugin.prometheus.filter.PrometheusActionFilter;
import org.opensearch.rest.BytesRestResponse;
import org.opensearch.rest.RestResponse;

import io.prometheus.client.exporter.common.TextFormat;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;

/**
 * Builds the response of a scrape from the statistics that were collected from the cluster.
 * It is separate from the REST handler so that the benchmarks run the same code as a real scrape.
 */
public class PrometheusMetricsResponseBuilder {
    private static final Logger logger = LogManager.getLogger(PrometheusMetricsResponseBuilder.class);

    private final String metricPrefix;
    private final PrometheusActionFilter actionFilter;

    /**
     * A constructor.
     * @param metricPrefix Prefix of all metric names
     * @param actionFilter The filter holding the latency metrics accumulated on this node
     */
    public PrometheusMetricsResponseBuilder(String metricPrefix, PrometheusActionFilter actionFilter) {
        this.metricPrefix = metricPrefix;
        this.actionFilter = actionFilter;
    }

    /**
     * Builds the response of a scrape.
     * @param response The collected statistics
     * @param isPrometheusIndices Whether index level metrics are enabled
     * @param isPrometheusShards Whether shard level metrics are enabled
     * @param isPrometheusClusterSettings Whether cluster settings metrics are enabled
     * @return All metrics in the Prometheus text format
     * @throws IOException If creating the text representation goes wrong
     */
    public RestResponse build(NodePrometheusMetricsResponse response, boolean isPrometheusIndices,
                              boolean isPrometheusShards, boolean isPrometheusClusterSettings) throws IOException {
        String clusterName = response.getLocalNodesInfoResponse().getClusterName().value();
        String clusterUuid = response.getClusterUUID();
        assert response.getLocalNodesInfoResponse().getNodes().size() == 1;
        NodeInfo localNodeInfo = response.getLocalNodesInfoResponse().getNodes().get(0);
        String nodeName = localNodeInfo.getNode().getName();
        String nodeId = localNodeInfo.getNode().getId();

        if (logger.isTraceEnabled()) {
            logger.trace("Preparing metrics output on node: [{}], [{}]", nodeName, nodeId);
        }
        PrometheusMetricsCatalog catalog = new PrometheusMetricsCatalog(clusterName, clusterUuid, metricPrefix);
        PrometheusMetricsCollector collector = new PrometheusMetricsCollector(
                catalog, isPrometheusIndices, isPrometheusShards, isPrometheusClusterSettings);
        collector.registerMetrics();
        collector.updateMetrics(
                nodeName, nodeId, response.getClusterHealth(), response.getNodeStats(),
                response.getIndicesStats(), response.getClusterStatsData(), response.getAnalysisStats());
        collector.updateVersionMetrics(nodeName, nodeId, localNodeInfo.getVersion(), localNodeInfo.getBuild());
        collector.updateExporterBuildMetrics(nodeName, nodeId, ExporterBuildInfo.current());
        // Prometheus' metrics are exposed similarly the Pushgateway example except no real gateway
        // is used and the metrics are exposed directly via OpenSearch HTTP API instead.
        // See https://github.com/prometheus/client_java#exporting-to-a-pushgateway
        return new BytesRestResponse(RestStatus.OK,
                collector.getTextContent() + actionMetricsTextContent(clusterName, clusterUuid, nodeName, nodeId));
    }

    // The action filter accumulates its metrics across requests, so it keeps its own long-lived registry
    // rather than the per-request one owned by the catalog. Both are rendered in the same text format
    // response; concatenating is safe because the two registries do not share metric names.
    private String actionMetricsTextContent(String clusterName, String clusterUuid, String nodeName,
                                            String nodeId) throws IOException {
        Writer writer = new StringWriter();
        TextFormat.write004(writer, actionFilter.metricFamilySamples(clusterName, clusterUuid, nodeName, nodeId));
        return writer.toString();
    }
}
