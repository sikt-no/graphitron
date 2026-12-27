-- The table side of the needs of the occurrences at the depth ?2, from the claims that take effect:
-- the claims of the rule of smallest priority value among the occurrence's claims, at any target type,
-- those no claim at the same occurrence outranks. An additive rule's claims, as nodeIdMember's for
-- each member of the interface or union a @nodeId names, take effect beside them and outrank none.
-- Each start references the occurrence's source table
-- this reading wrote, a start that is none of them keeping a null reference, and each landing the
-- catalog's table.
SELECT DISTINCT c.graph_name, c.coordinate, c.target_type, 'TABLE' AS start_kind,
       c.start_source_name, c.start_schema, c.start_table,
       c.landing_source_name, c.landing_schema, c.landing_table, c.rule,
       s.graph_name AS start_graph_ref, s.coordinate AS start_coordinate_ref,
       s.table_source_name AS start_source_ref, s.table_schema AS start_schema_ref,
       s.table_name AS start_table_ref,
       lt.source_name AS landing_source_ref, lt.table_schema AS landing_schema_ref,
       lt.table_name AS landing_table_ref
  FROM graphitron_path_need_claim c
  JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
  LEFT JOIN graphitron_occurrence_source_table s
    ON s.graph_name = c.graph_name AND s.coordinate = c.coordinate
   AND s.table_source_name = c.start_source_name AND s.table_schema = c.start_schema
   AND s.table_name = c.start_table
  LEFT JOIN sql_table lt
    ON lt.source_name = c.landing_source_name AND lt.table_schema = c.landing_schema
   AND lt.table_name = c.landing_table
 WHERE c.graph_name = ?1 AND o.depth = ?2
   AND (EXISTS (SELECT 1 FROM graphitron_path_need_precedence cp WHERE cp.rule = c.rule AND cp.additive)
        OR NOT EXISTS (SELECT 1 FROM graphitron_path_need_claim b
                         JOIN graphitron_path_need_precedence bp ON bp.rule = b.rule AND NOT bp.additive
                        WHERE b.graph_name = c.graph_name AND b.coordinate = c.coordinate
                          AND b.priority < c.priority))
