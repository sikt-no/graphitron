-- The occurrence-builds stage's per-member landing defects, the parts of their details: raised once at
-- the @nodeId from the members graphitron_occurrence_build_entry_defect_member_rule states, which the
-- stage stores first. A polymorphic id no member lands on, NODE_ID_LANDS_ON_TABLE, has the table its
-- field reads as its one part; a member joined to that table by several keys, ROUTE_AMBIGUOUS, has a
-- part per member and key, the member's name and the key's, in that order.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column,
       ROW_NUMBER() OVER (PARTITION BY d.graph_name, d.source_name, d.source_line, d.source_column, d.code
                          ORDER BY d.detail) - 1 AS position,
       d.code, 'occurrence-builds' AS stage, d.detail
  FROM (SELECT DISTINCT m.graph_name, m.source_name, m.source_line, m.source_column, m.code,
               CASE WHEN m.code = 'NODE_ID_LANDS_ON_TABLE' THEN n.start_schema || '.' || n.start_table
                    ELSE m.member_type_name || ' ' || rc.constraint_name END AS detail
          FROM graphitron_entry_defect_member m
          JOIN graphitron_directive_application_authored da
            ON da.graph_name = m.graph_name AND da.source_name = m.source_name
           AND da.source_line = m.source_line AND da.source_column = m.source_column
           AND da.directive_name = 'nodeId'
          JOIN graphitron_occurrence o ON o.graph_name = da.graph_name AND o.element_coordinate = da.coordinate
          JOIN graphitron_path_need_table n
            ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
           AND n.target_type = m.member_type_name AND n.rule = 'nodeIdMember'
          JOIN graphitron_tabletype mt ON mt.graph_name = n.graph_name AND mt.type_name = n.target_type
          LEFT JOIN sql_referential_constraint rc
            ON m.code = 'ROUTE_AMBIGUOUS'
           AND ((rc.source_name = n.start_source_name AND rc.table_schema = n.start_schema
                 AND rc.table_name = n.start_table AND rc.referenced_source_name = mt.table_source_name
                 AND rc.referenced_schema = mt.table_schema AND rc.referenced_table = mt.table_name)
             OR (rc.source_name = mt.table_source_name AND rc.table_schema = mt.table_schema
                 AND rc.table_name = mt.table_name AND rc.referenced_source_name = n.start_source_name
                 AND rc.referenced_schema = n.start_schema AND rc.referenced_table = n.start_table))
         WHERE m.graph_name = ?1 AND m.stage = 'occurrence-builds'
           AND m.code IN ('NODE_ID_LANDS_ON_TABLE', 'ROUTE_AMBIGUOUS')) d
