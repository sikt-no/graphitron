-- A voucher occurrence binds the voucher at the table its path lands on, the issuing type's own: its
-- value is the voucher Graphitron computes from the members' columns, never a column it failed to
-- find, so the column rule stands down for it and this rule binds it.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       COALESCE(jp.target_schema, n.landing_schema) || '.' || COALESCE(jp.target_table, n.landing_table) AS bound,
       'VOUCHER' AS kind,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_binding_claim x
    ON x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate AND x.kind = 'VOUCHER'
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = n.graph_name AND jp.coordinate = n.coordinate
   AND jp.target_type = n.target_type
 WHERE o.graph_name = ?1 AND (COALESCE(jp.target_table, n.landing_table) IS NOT NULL)
