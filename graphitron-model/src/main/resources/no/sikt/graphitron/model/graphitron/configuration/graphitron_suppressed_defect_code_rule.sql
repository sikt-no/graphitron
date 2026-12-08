-- The disabled ids naming a warning's code. An id naming an error or nothing is a defect of this
-- stage's instead, and a lint rule's id silences a lint finding, which is no stored defect.
SELECT r.graph_name,
       r.rule_id AS code
  FROM store_graph_lint_disabled_rule r
  JOIN graphitron_defect_type t ON t.code = r.rule_id
 WHERE r.graph_name = ?1
   AND t.severity = 'warning'
