-- What is wrong with the lint block of the graph: disabled ids naming neither a lint rule nor a
-- defect code, and disabled ids naming the code of an error. Each is one defect at the parameter, a
-- row per part of its detail: each id it is about, numbered by how many of the disabled ids of the
-- graph sort before it, so the parts read in name order. The ids that may be disabled are no part of
-- the defect; a reader names them where it renders one. The comment holds no apostrophe, as the rule
-- plan gate counts bind markers outside quotes over the whole text.
SELECT r.graph_name,
       'disabledRules' AS parameter,
       'DISABLED_RULE_UNKNOWN' AS code,
       'configuration' AS stage,
       COUNT(b.rule_id) AS part,
       r.rule_id AS detail
  FROM store_graph_lint_disabled_rule r
  LEFT JOIN store_graph_lint_disabled_rule b
    ON b.graph_name = r.graph_name AND b.rule_id < r.rule_id
 WHERE r.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM lint_rule l WHERE l.rule_id = r.rule_id)
   AND NOT EXISTS (SELECT 1 FROM graphitron_defect_type t WHERE t.code = r.rule_id)
 GROUP BY r.graph_name, r.rule_id
UNION ALL
SELECT r.graph_name,
       'disabledRules',
       'DISABLED_RULE_NAMES_ERROR',
       'configuration',
       COUNT(b.rule_id),
       r.rule_id
  FROM store_graph_lint_disabled_rule r
  JOIN graphitron_defect_type t ON t.code = r.rule_id
  LEFT JOIN store_graph_lint_disabled_rule b
    ON b.graph_name = r.graph_name AND b.rule_id < r.rule_id
 WHERE r.graph_name = ?1
   AND t.severity = 'error'
 GROUP BY r.graph_name, r.rule_id
