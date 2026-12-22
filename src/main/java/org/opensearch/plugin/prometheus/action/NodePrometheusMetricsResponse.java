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

import org.opensearch.action.admin.cluster.health.ClusterHealthResponse;
import org.opensearch.action.admin.cluster.node.info.NodesInfoResponse;
import org.opensearch.action.admin.cluster.node.stats.NodeStats;
import org.opensearch.action.admin.cluster.state.ClusterStateResponse;
import org.opensearch.action.admin.cluster.stats.AnalysisStats;
import org.opensearch.action.admin.indices.stats.IndicesStatsResponse;
import org.opensearch.common.Nullable;
import org.opensearch.core.action.ActionResponse;
import org.opensearch.core.common.io.stream.StreamInput;
import org.opensearch.core.common.io.stream.StreamOutput;
import org.opensearch.common.settings.ClusterSettings;
import org.opensearch.common.settings.Settings;

import java.io.IOException;

/**
 * Action response class for Prometheus Exporter plugin.
 * This class is a container of other responses that are needed to construct a list of all required metrics. It knows how to
 * prepare all data for wire transport by writing it into the {@link StreamOutput}.
 * <p>
 * The response is produced and consumed on the node that serves the REST request: the REST handler executes the action through its local
 * client and nothing in the plugin sends the action to another node. Fields that were added to the stream after the first release
 * (the shard allocation setting of {@link ClusterStatsData}, the analysis statistics) are therefore written without a version check.
 * If the action is ever executed on other nodes, such fields must be guarded with the version in which they were added.
 */
public class NodePrometheusMetricsResponse extends ActionResponse {
    private final ClusterHealthResponse clusterHealth;
    private final NodesInfoResponse nodesInfoResponse;
    private final NodeStats[] nodeStats;
    @Nullable private final IndicesStatsResponse indicesStats;
    private final String clusterUUID;
    private ClusterStatsData clusterStatsData = null;
    @Nullable private final AnalysisStats analysisStats;
    @Nullable private final NodeShardsData nodeShardsData;

    /**
     * A constructor that materializes the instance from {@link StreamInput}.
     * @param in inputStream
     * @throws IOException if there is an exception reading from {@link StreamInput}
     */
    public NodePrometheusMetricsResponse(StreamInput in) throws IOException {
        super(in);
        clusterHealth = new ClusterHealthResponse(in);
        nodesInfoResponse = new NodesInfoResponse(in);
        nodeStats = in.readArray(NodeStats::new, NodeStats[]::new);
        indicesStats = in.readOptionalWriteable(IndicesStatsResponse::new);
        clusterUUID = in.readString();
        clusterStatsData = new ClusterStatsData(in);
        analysisStats = in.readOptionalWriteable(AnalysisStats::new);
        nodeShardsData = in.readOptionalWriteable(NodeShardsData::new);
    }

    /**
     * A constructor.
     * @param clusterHealth ClusterHealthResponse
     * @param localNodesInfoResponse NodesInfoResponse
     * @param nodesStats NodesStats
     * @param indicesStats IndicesStats
     * @param clusterStateResponse ClusterStateResponse
     * @param clusterUUID Cluster UUID as known by the local node
     * @param settings Settings
     * @param clusterSettings ClusterSettings
     * @param analysisStats The analysis statistics of the cluster, or null if they are not collected
     * @param nodeShardsData NodeShardsData of the selected nodes
     */
    public NodePrometheusMetricsResponse(ClusterHealthResponse clusterHealth,
                                         NodesInfoResponse localNodesInfoResponse,
                                         NodeStats[] nodesStats,
                                         @Nullable IndicesStatsResponse indicesStats,
                                         @Nullable ClusterStateResponse clusterStateResponse,
                                         String clusterUUID,
                                         Settings settings,
                                         ClusterSettings clusterSettings,
                                         @Nullable AnalysisStats analysisStats,
                                         @Nullable NodeShardsData nodeShardsData) {
        this.clusterHealth = clusterHealth;
        this.nodesInfoResponse = localNodesInfoResponse;
        this.nodeStats = nodesStats;
        this.indicesStats = indicesStats;
        this.clusterUUID = clusterUUID;
        this.analysisStats = analysisStats;
        this.nodeShardsData = nodeShardsData;
        if (clusterStateResponse != null) {
            this.clusterStatsData = new ClusterStatsData(clusterStateResponse, settings, clusterSettings);
        }
    }

    /**
     * Get internal {@link ClusterHealthResponse} object.
     * @return ClusterHealthResponse object
     */
    public ClusterHealthResponse getClusterHealth() {
        return this.clusterHealth;
    }

    /**
     * Get internal {@link NodesInfoResponse} object.
     * @return NodesInfoResponse object
     */
    public NodesInfoResponse getLocalNodesInfoResponse() { return this.nodesInfoResponse; }

    /**
     * Get internal {@link NodeStats} array.
     * @return NodeStats array
     */
    public NodeStats[] getNodeStats() {
        return this.nodeStats;
    }

    /**
     * Get internal {@link IndicesStatsResponse} object.
     * @return IndicesStatsResponse object
     */
    @Nullable
    public IndicesStatsResponse getIndicesStats() {
        return this.indicesStats;
    }

    /**
     * Get the cluster UUID as known by the local node, the same value as returned by {@code GET /}.
     * @return cluster UUID
     */
    public String getClusterUUID() {
        return this.clusterUUID;
    }

    /**
     * Get internal {@link ClusterStatsData} object.
     * @return ClusterStatsData object
     */
    @Nullable
    public ClusterStatsData getClusterStatsData() {
        return this.clusterStatsData;
    }

    /**
     * Get internal {@link AnalysisStats} object.
     * @return AnalysisStats object, or null if the analysis statistics are not collected
     */
    @Nullable
    public AnalysisStats getAnalysisStats() {
        return this.analysisStats;
    }

    /**
     * Get internal {@link NodeShardsData} object.
     * @return NodeShardsData object
     */
    @Nullable
    public NodeShardsData getNodeShardsData() {
        return this.nodeShardsData;
    }

    @Override
    public void writeTo(StreamOutput out) throws IOException {
        clusterHealth.writeTo(out);
        nodesInfoResponse.writeTo(out);
        out.writeArray(nodeStats);
        out.writeOptionalWriteable(indicesStats);
        out.writeString(clusterUUID);
        clusterStatsData.writeTo(out);
        out.writeOptionalWriteable(analysisStats);
        out.writeOptionalWriteable(nodeShardsData);
    }
}
