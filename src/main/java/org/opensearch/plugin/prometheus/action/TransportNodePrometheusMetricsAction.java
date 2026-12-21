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

package org.opensearch.plugin.prometheus.action;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.opensearch.plugin.prometheus.collector.PrometheusSettings;
import org.opensearch.OpenSearchException;
import org.opensearch.action.ActionRunnable;
import org.opensearch.action.admin.cluster.health.ClusterHealthRequest;
import org.opensearch.action.admin.cluster.health.ClusterHealthResponse;
import org.opensearch.action.admin.cluster.node.info.NodesInfoRequest;
import org.opensearch.action.admin.cluster.node.info.NodesInfoResponse;
import org.opensearch.action.admin.cluster.node.stats.NodeStats;
import org.opensearch.action.admin.cluster.node.stats.NodesStatsRequest;
import org.opensearch.action.admin.cluster.node.stats.NodesStatsResponse;
import org.opensearch.action.admin.cluster.state.ClusterStateRequest;
import org.opensearch.action.admin.cluster.state.ClusterStateResponse;
import org.opensearch.action.admin.cluster.stats.AnalysisStats;
import org.opensearch.action.admin.indices.stats.CommonStatsFlags;
import org.opensearch.cluster.service.ClusterService;
import org.opensearch.action.admin.indices.stats.IndicesStatsRequest;
import org.opensearch.action.admin.indices.stats.IndicesStatsResponse;
import org.opensearch.action.support.ActionFilters;
import org.opensearch.action.support.HandledTransportAction;
import org.opensearch.cluster.ClusterState;
import org.opensearch.cluster.metadata.Metadata;
import org.opensearch.transport.client.Client;
import org.opensearch.transport.client.Requests;
import org.opensearch.common.Nullable;
import org.opensearch.common.inject.Inject;
import org.opensearch.common.settings.ClusterSettings;
import org.opensearch.common.settings.Settings;
import org.opensearch.core.action.ActionListener;
import org.opensearch.tasks.Task;
import org.opensearch.threadpool.ThreadPool;
import org.opensearch.transport.Transports;
import org.opensearch.transport.TransportService;

import java.util.Arrays;
import java.util.List;

/**
 * Transport action class for Prometheus Exporter plugin.
 *
 * It performs several requests within the cluster to gather "cluster health", "local nodes info", "nodes stats", "indices stats"
 * and "cluster state" (i.e., cluster settings) info. Some of those requests are optional depending on plugin
 * settings.
 */
public class TransportNodePrometheusMetricsAction extends HandledTransportAction<NodePrometheusMetricsRequest,
        NodePrometheusMetricsResponse> {
    private final Client client;
    private final Settings settings;
    private final ClusterSettings clusterSettings;
    private final ClusterService clusterService;
    private final PrometheusSettings prometheusSettings;
    private final ThreadPool threadPool;
    private final Logger logger = LogManager.getLogger(getClass());

    // The analysis statistics are computed from the metadata of all indices, which does not change between most of the scrapes.
    private volatile CachedAnalysisStats cachedAnalysisStats = null;

    /**
     * A constructor.
     * @param settings Settings
     * @param client Cluster client
     * @param transportService Transport service
     * @param actionFilters Action filters
     * @param clusterSettings Cluster settings
     * @param clusterService Cluster service
     */
    @Inject
    public TransportNodePrometheusMetricsAction(Settings settings, Client client,
                                                TransportService transportService, ActionFilters actionFilters,
                                                ClusterSettings clusterSettings, ClusterService clusterService) {
        super(NodePrometheusMetricsAction.NAME, transportService, actionFilters,
                NodePrometheusMetricsRequest::new);
        this.client = client;
        this.settings = settings;
        this.clusterSettings = clusterSettings;
        this.clusterService = clusterService;
        this.prometheusSettings = new PrometheusSettings(settings, clusterSettings);
        this.threadPool = transportService.getThreadPool();
    }

    @Override
    protected void doExecute(Task task, NodePrometheusMetricsRequest request,
                             ActionListener<NodePrometheusMetricsResponse> listener) {
        new AsyncAction(request, listener).start();
    }

    /**
     * Cluster health computed only to the level the metrics read: per-index metrics need shard level health, because
     * INDICES level reports a search-only index with unassigned search replicas as green.
     * @param perIndex whether per-index metrics are collected
     * @return the health request
     */
    static ClusterHealthRequest healthRequest(boolean perIndex) {
        ClusterHealthRequest request = Requests.clusterHealthRequest().local(true);
        request.level(perIndex ? ClusterHealthRequest.Level.SHARDS : ClusterHealthRequest.Level.CLUSTER);
        // Without this, level() only shapes the REST output and health is computed for every shard.
        request.setApplyLevelAtTransportLayer(true);
        return request;
    }

    private class AsyncAction {

        private final ActionListener<NodePrometheusMetricsResponse> listener;

        private final ClusterHealthRequest healthRequest;
        private final NodesInfoRequest localNodesInfoRequest;
        private final NodesStatsRequest nodesStatsRequest;
        private final IndicesStatsRequest indicesStatsRequest;
        private final ClusterStateRequest clusterStateRequest;

        private ClusterHealthResponse clusterHealthResponse = null;
        private NodesInfoResponse localNodesInfoResponse = null;
        private NodesStatsResponse nodesStatsResponse = null;
        private IndicesStatsResponse indicesStatsResponse = null;
        private ClusterStateResponse clusterStateResponse = null;

        // Read the state of prometheus dynamic settings only once at the beginning of the async request.
        // Request include can only narrow what the settings enable; request indices replaces the configured filter.
        private final boolean isPrometheusIndices;
        private final boolean isPrometheusClusterSettings;
        private final boolean isPrometheusClusterAnalysis;
        // Both the cluster settings and the analysis statistics are taken from the cluster state
        private final boolean isClusterStateNeeded;
        private final boolean isNodesStats;
        private final boolean isClusterHealth;

        // All the requests are executed in sequential non-blocking order.
        // It is implemented by wrapping each individual request with ActionListener
        // and chaining all of them into a sequence. The last member of the chain call method that gathers
        // all the responses from previous requests and passes them to outer listener (i.e., calling client).
        // Optional requests are skipped.
        //
        // In the future we might consider executing all requests in parallel if needed (CountDownLatch?),
        // however, some requests can impact cluster performance (especially if the cluster is already overloaded),
        // and in this situation it is better to execute all requests in predictable order so that collected metrics
        // stay consistent.
        private AsyncAction(NodePrometheusMetricsRequest request, ActionListener<NodePrometheusMetricsResponse> listener) {
            this.listener = listener;
            this.isPrometheusIndices = prometheusSettings.getPrometheusIndices() && request.includes("indices_stats");
            this.isPrometheusClusterSettings = prometheusSettings.getPrometheusClusterSettings() && request.includes("cluster_settings");
            this.isPrometheusClusterAnalysis = prometheusSettings.getPrometheusClusterAnalysis() && request.includes("cluster_analysis");
            this.isClusterStateNeeded = isPrometheusClusterSettings || isPrometheusClusterAnalysis;
            this.isNodesStats = request.includes("nodes_stats");
            // Per-index metrics need health too, for index status and shard counts.
            this.isClusterHealth = request.includes("cluster_health") || isPrometheusIndices;

            this.healthRequest = healthRequest(isPrometheusIndices);

            // We want to get only the most minimal static info from the local node (cluster name, node name and nodeID).
            this.localNodesInfoRequest = Requests.nodesInfoRequest("_local").clear();

            // Request only the sections the collector reads; all() also computes many it ignores.
            List<String> nodesStatsMetrics = request.nodesStatsMetrics();
            this.nodesStatsRequest = Requests.nodesStatsRequest(prometheusSettings.getNodesFilter()).clear()
                    .indices(nodesStatsMetrics.contains("indices"));
            for (String metric : nodesStatsMetrics) {
                if (!metric.equals("indices")) {
                    nodesStatsRequest.addMetric(metric);
                }
            }

            // Indices stats request is not "node-specific", it does not support any "_local" notion
            // it is broad-casted to all cluster nodes.
            if (isPrometheusIndices) {
                IndicesStatsRequest indicesStatsRequest = new IndicesStatsRequest();
                indicesStatsRequest.indices(request.indices() != null
                        ? request.indices() : prometheusSettings.getPrometheusSelectedIndices());
                indicesStatsRequest.indicesOptions(prometheusSettings.getIndicesOptions());
                if (request.indicesStatsMetrics() != null) {
                    CommonStatsFlags flags = new CommonStatsFlags().clear();
                    for (CommonStatsFlags.Flag flag : CommonStatsFlags.Flag.values()) {
                        flags.set(flag, Arrays.asList(request.indicesStatsMetrics()).contains(flag.getRestName()));
                    }
                    indicesStatsRequest.flags(flags);
                }
                this.indicesStatsRequest = indicesStatsRequest;
            } else {
                this.indicesStatsRequest = null;
            }

            // Cluster settings are pulled from the cluster manager node (hence local=false).
            this.clusterStateRequest = isClusterStateNeeded ? Requests.clusterStateRequest()
                    .clear().metadata(true).local(false) : null;
        }

        private void gatherRequests() {
            if (!isPrometheusClusterAnalysis || clusterStateResponse == null) {
                respond(null);
                return;
            }
            ClusterState state = clusterStateResponse.getState();
            AnalysisStats cached = cachedAnalysisStats(state.metadata());
            if (cached != null) {
                respond(cached);
                return;
            }
            // Computing the statistics parses the mapping of every index. The callback of the cluster state request runs on a
            // transport thread, which must not do that (core computes these statistics on the management thread pool as well).
            try {
                threadPool.executor(ThreadPool.Names.MANAGEMENT).execute(
                        ActionRunnable.wrap(listener, l -> respond(computeAnalysisStats(state))));
            } catch (Exception e) {
                // for example, the management thread pool rejected the task
                listener.onFailure(e);
            }
        }

        private void respond(@Nullable AnalysisStats analysisStats) {
            listener.onResponse(buildResponse(clusterHealthResponse, localNodesInfoResponse, nodesStatsResponse, indicesStatsResponse,
                    clusterStateResponse, analysisStats));
        }

        private final ActionListener<ClusterStateResponse> clusterStateResponseActionListener =
            new ActionListener<ClusterStateResponse>() {
                @Override
                public void onResponse(ClusterStateResponse response) {
                    clusterStateResponse = response;
                    gatherRequests();
                }

                @Override
                public void onFailure(Exception e) {
                    listener.onFailure(new OpenSearchException("Cluster state request failed", e));
                }
            };

        private final ActionListener<IndicesStatsResponse> indicesStatsResponseActionListener =
            new ActionListener<IndicesStatsResponse>() {
                @Override
                public void onResponse(IndicesStatsResponse response) {
                    indicesStatsResponse = response;
                    if (isClusterStateNeeded) {
                        client.admin().cluster().state(clusterStateRequest, clusterStateResponseActionListener);
                    } else {
                        gatherRequests();
                    }
                }

                @Override
                public void onFailure(Exception e) {
                    listener.onFailure(new OpenSearchException("Indices stats request failed", e));
                }
            };

        private final ActionListener<NodesStatsResponse> nodesStatsResponseActionListener =
            new ActionListener<NodesStatsResponse>() {
                @Override
                public void onResponse(NodesStatsResponse nodeStats) {
                    nodesStatsResponse = nodeStats;
                    if (isPrometheusIndices) {
                        client.admin().indices().stats(indicesStatsRequest, indicesStatsResponseActionListener);
                    } else {
                        indicesStatsResponseActionListener.onResponse(null);
                    }
                }

                @Override
                public void onFailure(Exception e) {
                    listener.onFailure(new OpenSearchException("Nodes stats request failed", e));
                }
            };

        private final ActionListener<NodesInfoResponse> localNodesInfoResponseActionListener =
            new ActionListener<NodesInfoResponse>() {
                @Override
                public void onResponse(NodesInfoResponse nodesInfoResponse) {
                    localNodesInfoResponse = nodesInfoResponse;
                    if (isNodesStats) {
                        client.admin().cluster().nodesStats(nodesStatsRequest, nodesStatsResponseActionListener);
                    } else {
                        nodesStatsResponseActionListener.onResponse(null);
                    }
                }

                @Override
                public void onFailure(Exception e) {
                    listener.onFailure(new OpenSearchException("Nodes info request failed for local node", e));
                }
            };

        private final ActionListener<ClusterHealthResponse> clusterHealthResponseActionListener =
            new ActionListener<ClusterHealthResponse>() {
                @Override
                public void onResponse(ClusterHealthResponse response) {
                    clusterHealthResponse = response;
                    client.admin().cluster().nodesInfo(localNodesInfoRequest, localNodesInfoResponseActionListener);
                }

                @Override
                public void onFailure(Exception e) {
                    listener.onFailure(new OpenSearchException("Cluster health request failed", e));
                }
            };

        private void start() {
            if (isClusterHealth) {
                client.admin().cluster().health(healthRequest, clusterHealthResponseActionListener);
            } else {
                clusterHealthResponseActionListener.onResponse(null);
            }
        }

        protected NodePrometheusMetricsResponse buildResponse(@Nullable ClusterHealthResponse clusterHealth,
                                                              NodesInfoResponse localNodesInfoResponse,
                                                              @Nullable NodesStatsResponse nodesStats,
                                                              @Nullable IndicesStatsResponse indicesStats,
                                                              @Nullable ClusterStateResponse clusterStateResponse,
                                                              @Nullable AnalysisStats analysisStats) {
            NodePrometheusMetricsResponse response = new NodePrometheusMetricsResponse(
                    clusterHealth,
                    localNodesInfoResponse,
                    nodesStats == null ? new NodeStats[0] : nodesStats.getNodes().toArray(new NodeStats[0]),
                    indicesStats, clusterStateResponse,
                    // Same source as the cluster_uuid returned by GET / on this node.
                    clusterService.state().metadata().clusterUUID(),
                    settings, clusterSettings, analysisStats);
            if (logger.isTraceEnabled()) {
                logger.trace("Return response: [{}]", response);
            }
            return response;
        }
    }

    /**
     * The analysis statistics of the cluster that have been computed for the same metadata, or null if there are none yet.
     */
    @Nullable
    private AnalysisStats cachedAnalysisStats(Metadata metadata) {
        CachedAnalysisStats cached = this.cachedAnalysisStats;
        return cached != null && cached.isFor(metadata) ? cached.stats : null;
    }

    /**
     * The analysis statistics of the cluster, the same as in the "indices.analysis" section of the cluster stats API.
     * They are computed from the metadata of all indices (including a parse of every mapping), so the result is kept
     * and reused as long as the metadata of the cluster does not change.
     */
    private AnalysisStats computeAnalysisStats(ClusterState state) {
        assert Transports.assertNotTransportThread("Computing the analysis statistics parses the mapping of every index"
                + " and is too slow for a transport thread");
        Metadata metadata = state.metadata();
        AnalysisStats stats = AnalysisStats.of(state);
        this.cachedAnalysisStats = new CachedAnalysisStats(metadata.clusterUUID(), metadata.version(), stats);
        return stats;
    }

    private static final class CachedAnalysisStats {
        private final String clusterUuid;
        private final long metadataVersion;
        private final AnalysisStats stats;

        private CachedAnalysisStats(String clusterUuid, long metadataVersion, AnalysisStats stats) {
            this.clusterUuid = clusterUuid;
            this.metadataVersion = metadataVersion;
            this.stats = stats;
        }

        private boolean isFor(Metadata metadata) {
            return metadataVersion == metadata.version() && clusterUuid.equals(metadata.clusterUUID());
        }
    }
}
