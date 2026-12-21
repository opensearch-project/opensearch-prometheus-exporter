/*
 * Copyright OpenSearch Contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.prometheus.collector;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.opensearch.test.OpenSearchTestCase;

/**
 * Checks that the plugin has all the metrics that the mixin (the Grafana dashboard, the alerts and the recording
 * rules in the <code>mixin</code> folder) uses. Only the names are checked, not the labels.
 */
public class MixinMetricNamesTests extends OpenSearchTestCase {

    private static final Pattern USED_METRIC = Pattern.compile("\\bopensearch_\\w+");
    private static final Pattern COMMENT_LINE = Pattern.compile("^\\s*(//|#).*$", Pattern.MULTILINE);
    private static final Pattern REGISTERED_METRIC = Pattern.compile("^# TYPE (\\S+) ", Pattern.MULTILINE);

    public void testMixinUsesOnlyExistingMetrics() throws IOException {
        PrometheusMetricsCatalog catalog = new PrometheusMetricsCatalog("cluster", "uuid", "opensearch_");
        new PrometheusMetricsCollector(catalog, true, true, true).registerMetrics();
        Set<String> registered = find(REGISTERED_METRIC, 1, catalog.toTextFormat());

        Set<String> used = find(USED_METRIC, 0, COMMENT_LINE.matcher(readMixin()).replaceAll(""));
        assertFalse("No metrics found in the mixin", used.isEmpty());
        used.removeAll(registered);
        assertTrue("The mixin uses metrics that the plugin does not have: " + used, used.isEmpty());
    }

    private static Set<String> find(Pattern pattern, int group, String text) {
        Set<String> found = new TreeSet<>();
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            found.add(matcher.group(group));
        }
        return found;
    }

    /** The build copies the mixin files to the test resources. */
    private String readMixin() throws IOException {
        StringBuilder text = new StringBuilder();
        try (Stream<Path> paths = Files.walk(getDataPath("/mixin"))) {
            for (Path file : paths.filter(Files::isRegularFile).collect(Collectors.toList())) {
                text.append(Files.readString(file)).append('\n');
            }
        }
        return text.toString();
    }
}
