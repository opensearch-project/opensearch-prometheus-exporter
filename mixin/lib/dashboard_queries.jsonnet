// Turns the queries of all dashboard panels into Prometheus recording rules, so that `promtool check rules`
// can check their syntax (Jsonnet handles the queries as plain text). The rules are not meant to be deployed.
//
// The dashboard variables are replaced by a value that is valid both as a label value and as a duration.
// A variable that the dashboard does not define is an error.
local dashboards = (import '../mixin.libsonnet').grafanaDashboards;

local builtInVariables = ['__interval', '__rate_interval', '__range'];
local value = '5m';

// Longer names first, so that $node does not replace the beginning of $node_name.
local variables(dashboard) = std.sort(
  builtInVariables + [v.name for v in dashboard.templating.list],
  function(name) -std.length(name)
);

local replaceVariables(expr, names) = std.foldl(
  function(e, name) std.strReplace(std.strReplace(e, '${' + name + '}', value), '$' + name, value),
  names,
  expr
);

// Collapsed rows contain their panels.
local allPanels(panels) = std.flatMap(function(p) [p] + allPanels(std.get(p, 'panels', [])), panels);

local query(panel, expr, names) =
  local result = replaceVariables(expr, names);
  if std.length(std.findSubstr('$', result)) > 0
  then error 'Unknown dashboard variable in panel "%s": %s' % [panel.title, expr]
  else result;

local groups(file, dashboard) =
  local panels = allPanels(dashboard.panels);
  [
    {
      name: '%s, panel %d: %s' % [file, i + 1, panels[i].title],
      rules: [
        { record: 'dashboard_query_%d' % j, expr: query(panels[i], panels[i].targets[j].expr, variables(dashboard)), labels: { panel: '%d' % (i + 1) } }
        for j in std.range(0, std.length(panels[i].targets) - 1)
      ],
    }
    for i in std.range(0, std.length(panels) - 1)
    if std.length(std.get(panels[i], 'targets', [])) > 0
  ];

std.manifestYamlDoc({
  groups: std.flatMap(function(file) groups(file, dashboards[file]), std.objectFields(dashboards)),
})
