-- The node-legacy-key-shapes stage's own defects: the verdicts NodeLegacyKeyShapes wrote into
-- graphitron_node_legacy_key_defect, placed at the @node or @table the author edits.
-- A legacy key shape a @node states that breaks one of its rules, as NodeLegacyKeyShapes evaluated
-- them: the stage that anchors the shapes wrote the verdict, so the rules are applied once and this
-- arm only places the verdict at the application the author edits.
SELECT n.graph_name, n.source_name, n.source_line, n.source_column, d.code, d.detail, 'node-legacy-key-shapes' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_node_legacy_key_defect d
  JOIN graphql_directive_application n
    ON n.graph_name = d.graph_name AND n.coordinate = d.type_name
   AND n.directive_name = 'node' AND n.ordinal = 0
 WHERE d.graph_name = ?1 AND (d.site = 'NODE')
UNION ALL
-- The same for a shape a table class states, and for a type id a shape cannot belong to because
-- two tables or two current keys answer to it: reported at each type's @table, which every
-- contributor carries, on NODE_METADATA_UNREADABLE's terms.
SELECT t.graph_name, t.source_name, t.source_line, t.source_column, d.code, d.detail, 'node-legacy-key-shapes' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_node_legacy_key_defect d
  JOIN graphql_directive_application t
    ON t.graph_name = d.graph_name AND t.coordinate = d.type_name
   AND t.directive_name = 'table' AND t.ordinal = 0
 WHERE d.graph_name = ?1 AND (d.site = 'TABLE')
