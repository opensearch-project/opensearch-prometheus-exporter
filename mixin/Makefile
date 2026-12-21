DISTRIBUTION_FOLDER = distribution
JSONNET_FMT := jsonnetfmt -n 2 --max-blank-lines 2 --string-style s --comment-style s

.PHONY: all fmt lint check-queries clean dashboards prometheus_alerts.yaml prometheus_recording_rules.yaml refresh-jb

all: fmt dashboards prometheus_alerts.yaml prometheus_recording_rules.yaml lint

fmt:
	find . -name 'vendor' -prune -o -name '*.libsonnet' -print -o -name '*.jsonnet' -print | \
		xargs -n 1 -- $(JSONNET_FMT) -i

dashboards: mixin.libsonnet lib/dashboards.jsonnet dashboards/*.libsonnet
	@mkdir -p ${DISTRIBUTION_FOLDER}
	jsonnet -J vendor -m ${DISTRIBUTION_FOLDER} lib/dashboards.jsonnet

prometheus_alerts.yaml: mixin.libsonnet lib/alerts.jsonnet alerts/*.libsonnet
	@mkdir -p ${DISTRIBUTION_FOLDER}
	jsonnet -S lib/alerts.jsonnet > ${DISTRIBUTION_FOLDER}/$@

prometheus_recording_rules.yaml: mixin.libsonnet lib/rules.jsonnet rules/*.libsonnet
	@mkdir -p ${DISTRIBUTION_FOLDER}
	jsonnet -S lib/rules.jsonnet > ${DISTRIBUTION_FOLDER}/$@

# Check the syntax of the dashboard queries.
check-queries:
	@mkdir -p ${DISTRIBUTION_FOLDER}
	jsonnet -J vendor -S lib/dashboard_queries.jsonnet > ${DISTRIBUTION_FOLDER}/.dashboard_queries.yaml
	promtool check rules ${DISTRIBUTION_FOLDER}/.dashboard_queries.yaml

lint: prometheus_alerts.yaml prometheus_recording_rules.yaml check-queries
	find . -name 'vendor' -prune -o -name '*.libsonnet' -print -o -name '*.jsonnet' -print | \
		{ status=0; \
		while read f; do \
			$(JSONNET_FMT) "$$f" | diff -u "$$f" - || status=1; \
		done; \
		exit $$status; }

	promtool check rules ${DISTRIBUTION_FOLDER}/prometheus_recording_rules.yaml
	promtool check rules ${DISTRIBUTION_FOLDER}/prometheus_alerts.yaml

clean:
	rm -rf ${DISTRIBUTION_FOLDER}

# Refresh all jb dependencies.
# The versions are pinned in jsonnetfile.lock.json, which CI uses as well. Run this to update them and commit the changed file.
refresh-jb:
	rm -rf vendor
	rm -f jsonnetfile.lock.json
	jb install