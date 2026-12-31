-- A connection's node level, where its node type has no @table, reads the rows its field's path
-- reaches: the nodes field under the field @asConnection wraps, and the node under its edges field, are
-- each one of those rows, whose fields nestedCopy then carries the table down to, as the rows of a
-- routine the path calls. A node type with a @table restarts its own fields at that table, and its node
-- level is left unclaimed. The edges, cursor, page info and count read the page, not a row, and are
-- claimed by nothing here. A @service connection hands back what its method answers, so its path is
-- no table its nodes are read from.
SELECT DISTINCT o.graph_name, o.coordinate, 'connectionNode' AS rule, 'TABLE' AS kind,
       j.target_source_name AS table_source_name, j.target_schema AS table_schema, j.target_table AS table_name,
       'SELECTED' AS basis
  FROM graphitron_occurrence o
  JOIN graphitron_field cf ON cf.graph_name = o.graph_name AND cf.coordinate = o.element_coordinate
  JOIN graphitron_field_position cp
    ON cp.graph_name = cf.graph_name AND cp.type_name = cf.type_name AND cp.field_name = cf.field_name
  -- The occurrence under the connection: its parent for nodes, its grandparent for an edge's node.
  JOIN graphitron_occurrence e ON e.graph_name = o.graph_name AND e.coordinate = o.parent_coordinate
  JOIN graphitron_occurrence w
    ON w.graph_name = o.graph_name
   AND w.coordinate = CASE cp.position WHEN 'NODES' THEN o.parent_coordinate ELSE e.parent_coordinate END
  JOIN graphitron_field wf ON wf.graph_name = w.graph_name AND wf.coordinate = w.element_coordinate
  JOIN graphitron_field_target wt
    ON wt.graph_name = wf.graph_name AND wt.type_name = wf.type_name AND wt.field_name = wf.field_name
   AND wt.wrapper_type_name IS NOT NULL
  JOIN graphitron_join_path j
    ON j.graph_name = w.graph_name AND j.coordinate = w.coordinate AND j.target_type = wt.target_type_name
 WHERE o.graph_name = ?1 AND o.depth = ?2 AND (o.kind = 'FIELD' AND w.kind = 'FIELD'
   AND (cp.position = 'NODES'
        OR cp.position = 'NODE'
           AND EXISTS (SELECT 1 FROM graphitron_field ef
                         JOIN graphitron_field_position ep
                           ON ep.graph_name = ef.graph_name AND ep.type_name = ef.type_name
                          AND ep.field_name = ef.field_name AND ep.position = 'EDGES'
                        WHERE ef.graph_name = e.graph_name AND ef.coordinate = e.element_coordinate))
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type ts
                    WHERE ts.graph_name = wt.graph_name AND ts.type_name = wt.target_type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim wc
                    WHERE wc.graph_name = wf.graph_name AND wc.coordinate = wf.coordinate
                      AND wc.kind = 'SERVICE'))
