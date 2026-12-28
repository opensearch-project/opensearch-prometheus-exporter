/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

/*
 * Copyright [2016] [Vincent VAN HOLLEBEKE]
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

/*
 * Modifications Copyright OpenSearch Contributors. See
 * GitHub history for details.
 */

package org.opensearch.plugin.prometheus.rest;

import static org.opensearch.plugin.prometheus.action.NodePrometheusMetricsAction.INSTANCE;
import static org.opensearch.rest.RestRequest.Method.GET;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.opensearch.action.admin.cluster.node.info.NodeInfo;
import org.opensearch.plugin.prometheus.collector.ExporterBuildInfo;
import org.opensearch.plugin.prometheus.collector.PrometheusMetricsCatalog;
import org.opensearch.plugin.prometheus.collector.PrometheusMetricsCollector;
import org.opensearch.plugin.prometheus.collector.PrometheusSettings;
import org.opensearch.plugin.prometheus.action.NodePrometheusMetricsRequest;
import org.opensearch.plugin.prometheus.action.NodePrometheusMetricsResponse;
import org.opensearch.plugin.prometheus.filter.PrometheusActionFilter;
import org.opensearch.rest.BaseRestHandler;
import org.opensearch.rest.BytesRestResponse;
import org.opensearch.rest.RestRequest;
import org.opensearch.rest.RestResponse;
import org.opensearch.transport.client.node.NodeClient;
import org.opensearch.common.network.NetworkAddress;
import org.opensearch.common.settings.ClusterSettings;
import org.opensearch.common.settings.Setting;
import org.opensearch.common.settings.Settings;
import org.opensearch.core.rest.RestStatus;
import org.opensearch.rest.action.RestResponseListener;

import io.prometheus.client.exporter.common.TextFormat;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.util.List;
import java.util.Locale;

/**
 * REST action class for Prometheus Exporter plugin.
 */
public class RestPrometheusMetricsAction extends BaseRestHandler {

    static String METRIC_PREFIX_KEY = "prometheus.metric_name.prefix";
    static Setting.Validator<String> indexPrefixValidator = value -> {
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException(
                METRIC_PREFIX_KEY + " value ["+value+"] is not valid"
            );
        }
    };

    /**
     * A metric prefix. Can be configured in opensearch.yml file under key {@link #METRIC_PREFIX_KEY}.
     */
    public static final Setting<String> METRIC_PREFIX = Setting.simpleString(METRIC_PREFIX_KEY, "opensearch_", indexPrefixValidator, Setting.Property.NodeScope);


    private final String metricPrefix;
    private final PrometheusSettings prometheusSettings;
    private final PrometheusActionFilter actionFilter;
    private final Logger logger = LogManager.getLogger(getClass());

    /**
     * A constructor.
     * @param settings Settings
     * @param clusterSettings Cluster settings
     * @param actionFilter The filter holding the latency metrics accumulated on this node
     */
    public RestPrometheusMetricsAction(Settings settings, ClusterSettings clusterSettings,
                                       PrometheusActionFilter actionFilter) {
        this.prometheusSettings = new PrometheusSettings(settings, clusterSettings);
        this.metricPrefix = METRIC_PREFIX.get(settings);
        this.actionFilter = actionFilter;
        if (logger.isTraceEnabled()) {
            logger.trace("Prometheus metric prefix set to [{}]", this.metricPrefix);
        }
    }

    @Override
    public List<Route> routes() {
        return List.of(
                new Route(GET, "/_prometheus/metrics"));
    }

    @Override
    public String getName() {
        return "prometheus_metrics_action";
    }

    @Override
    protected RestChannelConsumer prepareRequest(RestRequest request, NodeClient client) {
        if (logger.isTraceEnabled()) {
            String remoteAddress = NetworkAddress.format(request.getHttpChannel().getRemoteAddress());
            logger.trace(String.format(Locale.ENGLISH, "Received request for Prometheus metrics from %s",
                    remoteAddress));
        }

        NodePrometheusMetricsRequest metricsRequest = new NodePrometheusMetricsRequest()
                .include(request.paramAsStringArray("include", null))
                .nodesStatsMetrics(request.paramAsStringArray("nodes_stats_metrics", null))
                .indicesStatsMetrics(request.paramAsStringArray("indices_stats_metrics", null))
                .indices(request.paramAsStringArray("indices", null));

        return channel -> client.execute(INSTANCE, metricsRequest,
                new RestResponseListener<NodePrometheusMetricsResponse>(channel) {

                    @Override
                    public RestResponse buildResponse(NodePrometheusMetricsResponse response) throws Exception {

                        String clusterName = response.getLocalNodesInfoResponse().getClusterName().value();
                        String clusterUuid = response.getClusterUUID();
                        assert response.getLocalNodesInfoResponse().getNodes().size() == 1;
                        String nodeName = response.getLocalNodesInfoResponse().getNodes().get(0).getNode().getName();
                        String nodeId = response.getLocalNodesInfoResponse().getNodes().get(0).getNode().getId();

                        if (logger.isTraceEnabled()) {
                            logger.trace("Preparing metrics output on node: [{}], [{}]", nodeName, nodeId);
                        }
                        PrometheusMetricsCollector collector;
                        String textContent;
                        try {
                            PrometheusMetricsCatalog catalog = new PrometheusMetricsCatalog(clusterName, clusterUuid, metricPrefix);
                            collector = new PrometheusMetricsCollector(
                                    catalog,
                                    prometheusSettings.getPrometheusIndices() && metricsRequest.includes("indices_stats"),
                                    prometheusSettings.getPrometheusShards() && metricsRequest.includes("indices_stats"),
                                    prometheusSettings.getPrometheusClusterSettings() && metricsRequest.includes("cluster_settings"),
                                    metricsRequest.includes("cluster_health")
                            );
                            collector.registerMetrics();
                            collector.updateMetrics(
                                    nodeName, nodeId, response.getClusterHealth(), response.getNodeStats(),
                                    response.getIndicesStats(), response.getClusterStatsData(), response.getAnalysisStats());
                            NodeInfo localNodeInfo = response.getLocalNodesInfoResponse().getNodes().get(0);
                            collector.updateVersionMetrics(nodeName, nodeId,
                                    localNodeInfo.getVersion(), localNodeInfo.getBuild());
                            collector.updateExporterBuildMetrics(nodeName, nodeId, ExporterBuildInfo.current());
                            textContent = collector.getTextContent();
                            if (metricsRequest.includes("action_metrics")) {
                                textContent += actionMetricsTextContent(clusterName, clusterUuid, nodeName, nodeId);
                            }
                        } catch (Exception ex) {
                            // We use try-catch block to catch exception from Prometheus catalog and collector processing
                            // and dump it into the log, otherwise client needs to know how to configure logging to output
                            // exceptions that are thrown from
                            // "RestResponseListener.buildResponse(Response response) throws Exception".
                            // This is useful when metric_prefix value is not valid or when metric collector fails
                            // generating text content. We may be able to get rid of this try-catch pattern
                            // once we implement robust verification of custom metric prefix.
                            // See https://github.com/opensearch-project/opensearch-prometheus-exporter/issues/11
                            logger.debug("Prometheus metric catalog processing failed", ex);
                            throw ex;
                        }
                        // Prometheus' metrics are exposed similarly the Pushgateway example except no real gateway
                        // is used and the metrics are exposed directly via OpenSearch HTTP API instead.
                        // See https://github.com/prometheus/client_java#exporting-to-a-pushgateway
                        return new BytesRestResponse(RestStatus.OK, textContent);
                    }
                });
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
