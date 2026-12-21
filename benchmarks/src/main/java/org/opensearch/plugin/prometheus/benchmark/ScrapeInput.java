/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.prometheus.benchmark;

import org.opensearch.Build;
import org.opensearch.Version;
import org.opensearch.action.admin.cluster.health.ClusterHealthResponse;
import org.opensearch.action.admin.cluster.node.info.NodeInfo;
import org.opensearch.action.admin.cluster.node.info.NodesInfoResponse;
import org.opensearch.action.admin.cluster.node.stats.NodeStats;
import org.opensearch.action.admin.cluster.state.ClusterStateResponse;
import org.opensearch.action.admin.indices.stats.CommonStats;
import org.opensearch.action.admin.indices.stats.CommonStatsFlags;
import org.opensearch.action.admin.indices.stats.IndicesStatsResponse;
import org.opensearch.action.admin.indices.stats.ShardStats;
import org.opensearch.action.search.SearchRequestStats;
import org.opensearch.cluster.ClusterName;
import org.opensearch.cluster.ClusterState;
import org.opensearch.cluster.metadata.IndexMetadata;
import org.opensearch.cluster.metadata.Metadata;
import org.opensearch.cluster.node.DiscoveryNode;
import org.opensearch.cluster.node.DiscoveryNodeRole;
import org.opensearch.cluster.node.DiscoveryNodes;
import org.opensearch.cluster.routing.IndexRoutingTable;
import org.opensearch.cluster.routing.RecoverySource;
import org.opensearch.cluster.routing.RoutingTable;
import org.opensearch.cluster.routing.ShardRouting;
import org.opensearch.cluster.routing.UnassignedInfo;
import org.opensearch.cluster.service.ClusterManagerThrottlingStats;
import org.opensearch.common.io.stream.BytesStreamOutput;
import org.opensearch.common.settings.ClusterSettings;
import org.opensearch.common.settings.Settings;
import org.opensearch.core.common.transport.TransportAddress;
import org.opensearch.core.index.Index;
import org.opensearch.core.index.shard.ShardId;
import org.opensearch.core.indices.breaker.AllCircuitBreakerStats;
import org.opensearch.core.indices.breaker.CircuitBreakerStats;
import org.opensearch.http.HttpStats;
import org.opensearch.index.get.GetStats;
import org.opensearch.index.search.stats.SearchStats;
import org.opensearch.index.shard.DocsStats;
import org.opensearch.index.shard.IndexingStats;
import org.opensearch.index.shard.ShardPath;
import org.opensearch.index.store.StoreStats;
import org.opensearch.indices.NodeIndicesStats;
import org.opensearch.monitor.fs.FsInfo;
import org.opensearch.monitor.jvm.JvmStats;
import org.opensearch.monitor.os.OsProbe;
import org.opensearch.monitor.process.ProcessProbe;
import org.opensearch.plugin.prometheus.action.NodePrometheusMetricsResponse;
import org.opensearch.script.ScriptStats;
import org.opensearch.threadpool.ThreadPoolStats;
import org.opensearch.transport.TransportStats;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Generates the statistics that a scrape collects from the cluster, so that no cluster is needed.
 * Every index has one primary and one replica. The values are fixed for a scenario, except for the
 * JVM, OS and process statistics, which are those of the benchmark process.
 */
final class ScrapeInput {
    static final String CLUSTER_NAME = "benchmark-cluster";
    static final String CLUSTER_UUID = "benchmarkClusterUuid01";

    private static final int DATA_NODES = 3;
    private static final List<String> THREAD_POOLS = List.of("analyze", "fetch_shard_started", "fetch_shard_store", "flush",
            "force_merge", "generic", "get", "index_searcher", "listener", "management", "refresh", "remote_purge",
            "remote_refresh", "search", "search_throttled", "snapshot", "system_read", "system_write", "translog_transfer",
            "translog_sync", "warmer", "write");
    private static final List<String> BREAKERS = List.of("request", "fielddata", "in_flight_requests", "parent");

    private final ClusterHealthResponse health;
    private final NodesInfoResponse nodesInfo;
    private final NodeStats[] nodeStats;
    private final ShardStats[] shardStats;
    private final ClusterStateResponse clusterState;
    private final ClusterSettings clusterSettings = new ClusterSettings(Settings.EMPTY, ClusterSettings.BUILT_IN_CLUSTER_SETTINGS);
    private final boolean indexMetrics;

    ScrapeInput(Scenario scenario) {
        List<DiscoveryNode> nodes = new ArrayList<>();
        DiscoveryNodes.Builder discoveryNodes = DiscoveryNodes.builder();
        for (int i = 0; i < DATA_NODES; i++) {
            DiscoveryNode node = new DiscoveryNode("opensearch-node-" + i, String.format(Locale.ROOT, "benchmarkNodeId%07d", i),
                    new TransportAddress(InetAddress.getLoopbackAddress(), 9300 + i), Map.of(),
                    Set.of(DiscoveryNodeRole.DATA_ROLE, DiscoveryNodeRole.INGEST_ROLE, DiscoveryNodeRole.CLUSTER_MANAGER_ROLE),
                    Version.CURRENT);
            nodes.add(node);
            discoveryNodes.add(node);
        }
        discoveryNodes.localNodeId(nodes.get(0).getId()).clusterManagerNodeId(nodes.get(0).getId());

        Metadata.Builder metadata = Metadata.builder().clusterUUID(CLUSTER_UUID);
        RoutingTable.Builder routingTable = RoutingTable.builder();
        String[] indexNames = new String[scenario.indices];
        shardStats = new ShardStats[scenario.indices * 2];
        for (int i = 0; i < scenario.indices; i++) {
            indexNames[i] = String.format(Locale.ROOT, "application-logs-%06d", i);
            Index index = new Index(indexNames[i], String.format(Locale.ROOT, "benchmarkIndex%08d", i));
            metadata.put(IndexMetadata.builder(index.getName())
                    .settings(Settings.builder()
                            .put(IndexMetadata.SETTING_VERSION_CREATED, Version.CURRENT)
                            .put(IndexMetadata.SETTING_INDEX_UUID, index.getUUID()))
                    .numberOfShards(1).numberOfReplicas(1));
            IndexRoutingTable.Builder indexRouting = IndexRoutingTable.builder(index);
            for (int copy = 0; copy < 2; copy++) {
                ShardRouting routing = shard(index, copy == 0, nodes.get((i + copy) % DATA_NODES).getId());
                indexRouting.addShard(routing);
                shardStats[2 * i + copy] = shardStats(routing, i);
            }
            routingTable.add(indexRouting);
        }
        ClusterName clusterName = new ClusterName(CLUSTER_NAME);
        ClusterState state = ClusterState.builder(clusterName)
                .metadata(metadata).routingTable(routingTable.build()).nodes(discoveryNodes).build();

        clusterState = new ClusterStateResponse(clusterName, state, false);
        health = new ClusterHealthResponse(CLUSTER_NAME, indexNames, state);
        nodesInfo = new NodesInfoResponse(clusterName,
                List.of(NodeInfo.builder(Version.CURRENT, Build.CURRENT, nodes.get(0)).build()), List.of());
        nodeStats = nodes.subList(0, scenario.nodes).stream().map(this::nodeStats).toArray(NodeStats[]::new);
        indexMetrics = scenario.indexMetrics;
    }

    /**
     * A new response, as if the statistics have just been collected. The responses of OpenSearch remember the totals per index
     * once they are computed, so a response must not be used for more than one scrape: the later ones would be too cheap.
     */
    NodePrometheusMetricsResponse newResponse() {
        IndicesStatsResponse indicesStats = indexMetrics
                ? new IndicesStatsResponse(shardStats, shardStats.length, shardStats.length, 0, List.of()) : null;
        return new NodePrometheusMetricsResponse(health, nodesInfo, nodeStats, indicesStats, clusterState, CLUSTER_UUID,
                Settings.EMPTY, clusterSettings, null);
    }

    private static ShardRouting shard(Index index, boolean primary, String nodeId) {
        RecoverySource source = primary ? RecoverySource.EmptyStoreRecoverySource.INSTANCE : RecoverySource.PeerRecoverySource.INSTANCE;
        return ShardRouting.newUnassigned(new ShardId(index, 0), primary, source,
                new UnassignedInfo(UnassignedInfo.Reason.INDEX_CREATED, "benchmark")).initialize(nodeId, null, 0L).moveToStarted();
    }

    private static ShardStats shardStats(ShardRouting routing, int seed) {
        Path path = Path.of("data", routing.index().getUUID(), "0").toAbsolutePath();
        return new ShardStats(routing, new ShardPath(false, path, path, routing.shardId()), commonStats(seed), null, null, null, null);
    }

    private static CommonStats commonStats(int seed) {
        long n = 1_000_000L + 7_919L * seed;
        CommonStats stats = new CommonStats(CommonStatsFlags.ALL);
        stats.docs = new DocsStats.Builder().count(n).deleted(n / 100).totalSizeInBytes(n * 512).build();
        stats.store = new StoreStats.Builder().sizeInBytes(n * 512).build();
        stats.indexing = new IndexingStats(new IndexingStats.Stats.Builder()
                .indexCount(n).indexTimeInMillis(n / 7).deleteCount(n / 100).deleteTimeInMillis(n / 700).build());
        stats.get = new GetStats.Builder()
                .existsCount(n / 3).existsTimeInMillis(n / 30).missingCount(n / 50).missingTimeInMillis(n / 500).build();
        stats.search = new SearchStats(new SearchStats.Stats.Builder()
                .queryCount(n / 2).queryTimeInMillis(n / 4).fetchCount(n / 5).fetchTimeInMillis(n / 11).build(), 0, Map.of());
        return stats;
    }

    private NodeStats nodeStats(DiscoveryNode node) {
        List<ThreadPoolStats.Stats> threadPools = THREAD_POOLS.stream().map(name -> new ThreadPoolStats.Stats.Builder()
                .name(name).threads(8).queue(1).active(2).rejected(0).largest(8).completed(123_456).build()).toList();
        CircuitBreakerStats[] breakers = BREAKERS.stream()
                .map(name -> new CircuitBreakerStats(name, 1L << 30, 1L << 20, 1.0, 0)).toArray(CircuitBreakerStats[]::new);
        FsInfo fs = new FsInfo(0, null, new FsInfo.Path[] {fsPath()});
        // The arguments are those of NodeStats in the OpenSearch version that the plugin is built with. Sections that
        // the plugin does not read are null.
        return new NodeStats(node, 0L,
                new NodeIndicesStats(commonStats(1), Map.of(), new SearchRequestStats(clusterSettings)),
                OsProbe.getInstance().osStats(), ProcessProbe.getInstance().processStats(), JvmStats.jvmStats(),
                new ThreadPoolStats(new ArrayList<>(threadPools)), fs,
                new TransportStats.Builder().serverOpen(13).totalOutboundConnections(26)
                        .rxCount(1_234_567).rxSize(1L << 32).txCount(1_234_567).txSize(1L << 32).build(),
                new HttpStats.Builder().serverOpen(5).totalOpen(12_345).build(),
                new AllCircuitBreakerStats(breakers), new ScriptStats(100, 0, 0),
                null, null, null, null, null, null, null, null, new ClusterManagerThrottlingStats(),
                null, null, null, null, null, null, null, null, null, null, null, null, null, 0L);
    }

    // The type of the file system can be set only by reading it from a stream
    private static FsInfo.Path fsPath() {
        try (BytesStreamOutput out = new BytesStreamOutput()) {
            out.writeOptionalString("/usr/share/opensearch/data/nodes/0");
            out.writeOptionalString("/ (overlay)");
            out.writeOptionalString("overlay");
            for (long value : new long[] {1L << 40, 1L << 39, 1L << 39, -1, 0}) {
                out.writeLong(value);
            }
            return new FsInfo.Path(out.bytes().streamInput());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
