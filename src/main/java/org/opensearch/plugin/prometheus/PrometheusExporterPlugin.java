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

package org.opensearch.plugin.prometheus;

import static java.util.Collections.singletonList;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.opensearch.plugin.prometheus.collector.PrometheusSettings;
import org.opensearch.action.ActionRequest;
import org.opensearch.action.support.ActionFilter;
import org.opensearch.common.settings.ClusterSettings;
import org.opensearch.common.settings.IndexScopedSettings;
import org.opensearch.common.settings.Setting;
import org.opensearch.common.settings.SettingsFilter;
import org.opensearch.core.action.ActionResponse;
import org.opensearch.plugin.prometheus.action.NodePrometheusMetricsAction;
import org.opensearch.plugin.prometheus.action.TransportNodePrometheusMetricsAction;
import org.opensearch.plugin.prometheus.filter.PrometheusActionFilter;
import org.opensearch.cluster.metadata.IndexNameExpressionResolver;
import org.opensearch.cluster.node.DiscoveryNodes;
import org.opensearch.plugins.ActionPlugin;
import org.opensearch.plugins.Plugin;
import org.opensearch.rest.RestController;
import org.opensearch.rest.RestHandler;
import org.opensearch.plugin.prometheus.rest.RestPrometheusMetricsAction;

import org.opensearch.cluster.service.ClusterService;
import org.opensearch.common.settings.Settings;
import org.opensearch.core.common.io.stream.NamedWriteableRegistry;
import org.opensearch.core.xcontent.NamedXContentRegistry;
import org.opensearch.env.Environment;
import org.opensearch.env.NodeEnvironment;
import org.opensearch.repositories.RepositoriesService;
import org.opensearch.script.ScriptService;
import org.opensearch.threadpool.ThreadPool;
import org.opensearch.transport.client.Client;
import org.opensearch.watcher.ResourceWatcherService;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

/**
 * Prometheus Exporter plugin main class.
 */
public class PrometheusExporterPlugin extends Plugin implements ActionPlugin {
    private static final Logger logger = LogManager.getLogger(PrometheusExporterPlugin.class);

    // The action filter accumulates metrics across requests, so a single instance is shared between the
    // filter chain that populates it and the REST handler that exposes it.
    private final PrometheusActionFilter actionFilter;

    // Set in createComponents, which the node invokes before it asks for the REST handlers.
    private volatile ClusterService clusterService;

    /**
     * A constructor.
     *
     * @param settings Settings
     */
    public PrometheusExporterPlugin(Settings settings) {
        logger.info("starting Prometheus exporter plugin");
        this.actionFilter = new PrometheusActionFilter(RestPrometheusMetricsAction.METRIC_PREFIX.get(settings));
    }

    @Override
    public Collection<Object> createComponents(Client client, ClusterService clusterService, ThreadPool threadPool,
                                               ResourceWatcherService resourceWatcherService, ScriptService scriptService,
                                               NamedXContentRegistry xContentRegistry, Environment environment,
                                               NodeEnvironment nodeEnvironment, NamedWriteableRegistry namedWriteableRegistry,
                                               IndexNameExpressionResolver indexNameExpressionResolver,
                                               Supplier<RepositoriesService> repositoriesServiceSupplier) {
        this.clusterService = clusterService;
        return Collections.emptyList();
    }

    @Override
    public List<ActionFilter> getActionFilters() {
        return singletonList(actionFilter);
    }

    @Override
    public List<ActionHandler<? extends ActionRequest, ? extends ActionResponse>> getActions() {
        return singletonList(
                new ActionHandler<>(NodePrometheusMetricsAction.INSTANCE, TransportNodePrometheusMetricsAction.class)
        );
    }

    @Override
    public List<RestHandler> getRestHandlers(Settings settings, RestController restController, ClusterSettings clusterSettings,
                                             IndexScopedSettings indexScopedSettings, SettingsFilter settingsFilter,
                                             IndexNameExpressionResolver indexNameExpressionResolver,
                                             Supplier<DiscoveryNodes> nodesInCluster) {
        return singletonList(
                new RestPrometheusMetricsAction(settings, clusterSettings, actionFilter,
                        () -> clusterService.state().metadata().clusterUUID())
        );
    }

    @Override
    public List<Setting<?>> getSettings() {
        List<Setting<?>> settings = Arrays.asList(
                PrometheusSettings.PROMETHEUS_CLUSTER_SETTINGS,
                PrometheusSettings.PROMETHEUS_INDICES,
                PrometheusSettings.PROMETHEUS_SHARDS,
                PrometheusSettings.PROMETHEUS_NODES_FILTER,
                PrometheusSettings.PROMETHEUS_SELECTED_INDICES,
                PrometheusSettings.PROMETHEUS_SELECTED_OPTION,
                RestPrometheusMetricsAction.METRIC_PREFIX
        );
        return Collections.unmodifiableList(settings);
    }
}
