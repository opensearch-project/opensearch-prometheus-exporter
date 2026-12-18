/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.prometheus;

import com.carrotsearch.randomizedtesting.annotations.ThreadLeakScope;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.opensearch.client.Request;
import org.opensearch.client.Response;
import org.opensearch.cluster.node.DiscoveryNodes;
import org.opensearch.common.settings.Settings;
import org.opensearch.plugins.Plugin;
import org.opensearch.test.OpenSearchIntegTestCase;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.opensearch.test.hamcrest.OpenSearchAssertions.assertAcked;

/**
 * Cluster manager tasks are throttled on the elected cluster manager, so only that node reports throttled tasks.
 */
@ThreadLeakScope(ThreadLeakScope.Scope.NONE)
// CS-SUPPRESS-SINGLE: RegexpSingleline supportsDedicatedMasters is an OpenSearch API with no alternative
@OpenSearchIntegTestCase.ClusterScope(scope = OpenSearchIntegTestCase.Scope.SUITE, numDataNodes = 2, numClientNodes = 0, supportsDedicatedMasters = false)
public class PrometheusClusterManagerThrottlingIT extends OpenSearchIntegTestCase {

    private static final String TOTAL = "opensearch_cluster_manager_throttling_total_throttled_tasks_count";
    private static final String PER_TASK_TYPE = "opensearch_cluster_manager_throttling_throttled_tasks_per_task_type_count";

    @Override
    protected Collection<Class<? extends Plugin>> nodePlugins() {
        return Arrays.asList(PrometheusExporterPlugin.class);
    }

    public void testOnlyTheClusterManagerReportsThrottledTasks() throws Exception {
        DiscoveryNodes nodes = client().admin().cluster().prepareState().clear().setNodes(true).get().getState().nodes();
        String clusterManagerId = nodes.getClusterManagerNodeId();

        assertAcked(prepareCreate("throttled"));
        // A threshold of 0 throttles every put-mapping task, so the test does not depend on timing.
        updateSettings(Settings.builder().put("cluster_manager.throttling.thresholds.put-mapping.value", 0)
                .put("prometheus.nodes.filter", "_all"));
        try {
            // The task is throttled on the cluster manager and retried until it times out.
            expectThrows(Exception.class, () -> client().admin().indices().preparePutMapping("throttled")
                    .setSource("field", "type=keyword").setClusterManagerNodeTimeout("1s").get());

            Response response = getRestClient().performRequest(new Request("GET", "_prometheus/metrics"));
            String body = EntityUtils.toString(response.getEntity(), StandardCharsets.UTF_8);

            double throttled = value(body, TOTAL, clusterManagerId);
            assertTrue("cluster manager throttled " + throttled + " tasks", throttled > 0);
            assertEquals(throttled, value(body, PER_TASK_TYPE, clusterManagerId, "task_type=\"put-mapping\""), 0.0);

            // Every other node that reports the metric has not throttled anything.
            List<String> otherNodes = body.lines()
                    .filter(line -> line.startsWith(TOTAL + "{") && line.contains("nodeid=\"" + clusterManagerId + "\"") == false)
                    .toList();
            assertFalse("no other node reports " + TOTAL, otherNodes.isEmpty());
            for (String line : otherNodes) {
                assertTrue(line, line.endsWith(" 0.0"));
            }
            assertEquals(1, body.lines().filter(line -> line.startsWith(PER_TASK_TYPE + "{")).count());
        } finally {
            updateSettings(Settings.builder().putNull("cluster_manager.throttling.thresholds.put-mapping.value")
                    .putNull("prometheus.nodes.filter"));
        }
    }

    private void updateSettings(Settings.Builder settings) {
        assertAcked(client().admin().cluster().prepareUpdateSettings().setTransientSettings(settings));
    }

    private static double value(String body, String metric, String nodeId, String... labels) {
        List<String> lines = body.lines()
                .filter(line -> line.startsWith(metric + "{") && line.contains("nodeid=\"" + nodeId + "\""))
                .filter(line -> Arrays.stream(labels).allMatch(line::contains))
                .toList();
        assertEquals(metric + " for node " + nodeId + " in " + lines, 1, lines.size());
        Matcher m = Pattern.compile(" (\\S+)$").matcher(lines.get(0));
        assertTrue(m.find());
        return Double.parseDouble(m.group(1));
    }
}
