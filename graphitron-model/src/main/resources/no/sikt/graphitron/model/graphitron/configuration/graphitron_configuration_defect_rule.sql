-- What is wrong with the lint block and the session of the graph, and the value of <begin><fields>:
-- disabled ids naming neither a lint rule nor a defect code, disabled ids naming the code of an
-- error, no <sessionState> at all, and a <begin><fields> naming no value it takes. Each is one defect
-- at its parameter, a row per part of its detail: each id it is about, numbered by how many of the
-- disabled ids of the graph sort before it, so the parts read in name order, and for the session the
-- remedy, the build having nothing else to say. The ids that may be disabled are no part of the
-- defect; a reader names them where it renders one. A generating run whose <jooqPackage> names no
-- catalog the graph holds, while a type says @table, is a defect at the package: every such table
-- is unresolved, and the rule at the @table says nothing where the graph holds no catalog at all.
-- The faults of the <outbox> block itself the
-- outbox stage raises, as it judges them. The comment holds no apostrophe, as the rule plan gate counts
-- bind markers outside quotes over the whole text.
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
UNION ALL
SELECT g.graph_name,
       'sessionState',
       'SESSION_STATE_MISSING',
       'configuration',
       0,
       'add <sessionState/> once the connection source sets identity on each connection it leases, or disable SESSION_STATE_MISSING where the API is meant to run without one'
  FROM store_graph g
 WHERE g.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM store_graph_session_supplied s WHERE s.graph_name = g.graph_name)
UNION ALL
-- A <begin><fields> naming neither WITH_OUTBOX nor EVERY_MUTATION, at the element, quoting it.
SELECT b.graph_name,
       'outboxBeginFields',
       'OUTBOX_BEGIN_FIELDS_INVALID',
       'configuration',
       0,
       b.fields
  FROM store_graph_outbox_begin b
 WHERE b.graph_name = ?1
   AND b.fields NOT IN ('WITH_OUTBOX', 'EVERY_MUTATION')
UNION ALL
SELECT o.graph_name,
       'jooqPackage',
       'JOOQ_CATALOG_UNREAD',
       'configuration',
       0,
       o.jooq_package
  FROM store_graph_output o
 WHERE o.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_table_shaped_type t WHERE t.graph_name = ?1)
   AND NOT EXISTS (SELECT 1 FROM sql_schema c
                    WHERE c.catalog_package = o.jooq_package
                      AND c.source_name IN (SELECT g.source_name FROM store_graph_source g
                                             WHERE g.graph_name = ?1))
