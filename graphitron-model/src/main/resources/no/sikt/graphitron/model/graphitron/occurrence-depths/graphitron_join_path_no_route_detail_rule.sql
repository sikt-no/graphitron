-- Why an element naming a key moves nowhere from the table its path stands at, for the elements the
-- walk stopped at with no move: a foreign key leading from there to another table than the one the
-- element names beside it, a primary key one of whose columns the table left or the table reached
-- lacks, one with no table to land on, or one joining its own table's rows to themselves where that
-- is not taken. Read once every depth's steps and stops are merged. An element whose key leads from
-- elsewhere has no row. An element several fields' paths stop at, or both of whose tables lack a column,
-- has a row per reason, of which the reader takes the first in order.
SELECT el.source_name, el.element_line, el.element_column,
       rc.constraint_name || ' leads from ' || d.table_schema || '.' || d.table_name || ' to '
         || CASE WHEN rc.source_name = d.source_name AND rc.table_schema = d.table_schema
                      AND rc.table_name = d.table_name
                 THEN rc.referenced_schema || '.' || rc.referenced_table
                 ELSE rc.table_schema || '.' || rc.table_name END
         || ', not to ' || t.table_schema || '.' || t.table_name AS detail
  FROM graphitron_join_path_stop s
  JOIN graphitron_path_need_followed_claim fc
    ON fc.graph_name = s.graph_name AND fc.coordinate = s.coordinate AND fc.target_type = s.target_type
  JOIN graphitron_join_path_claim_element el
    ON el.graph_name = fc.graph_name AND el.claim_coordinate = fc.claim_coordinate
   AND el.claim_target_type = fc.claim_target_type AND el.position = s.position
  JOIN graphitron_path_need_table n
    ON n.graph_name = s.graph_name AND n.coordinate = s.coordinate AND n.target_type = s.target_type
  LEFT JOIN graphitron_join_path_step p
    ON p.graph_name = s.graph_name AND p.coordinate = s.coordinate AND p.target_type = s.target_type
   AND p.position = s.position - 1
  JOIN sql_table d
    ON d.source_name = COALESCE(p.to_source_name, n.start_source_name)
   AND d.table_schema = COALESCE(p.to_schema, n.start_schema)
   AND d.table_name = COALESCE(p.to_table, n.start_table)
  JOIN graphitron_path_element_table t
    ON t.graph_name = el.graph_name AND t.source_name = el.source_name
   AND t.source_line = el.element_line AND t.source_column = el.element_column
  JOIN graphitron_path_element_written_key k
    ON k.graph_name = el.graph_name AND k.source_name = el.source_name
   AND k.source_line = el.element_line AND k.source_column = el.element_column
  JOIN sql_referential_constraint rc
    ON rc.source_name = k.constraint_source_name AND rc.table_schema = k.constraint_schema
   AND rc.table_name = k.constraint_table AND rc.constraint_name = k.constraint_name
 WHERE s.graph_name = ?1 AND s.moves = 0
   AND (rc.source_name = d.source_name AND rc.table_schema = d.table_schema AND rc.table_name = d.table_name
        OR rc.referenced_source_name = d.source_name AND rc.referenced_schema = d.table_schema
           AND rc.referenced_table = d.table_name)
UNION ALL
SELECT el.source_name, el.element_line, el.element_column,
       pk.constraint_name || ' joins on ' || kc.column_name || ', which ' || l.table_schema || '.'
         || l.table_name || ' does not have'
  FROM graphitron_join_path_stop s
  JOIN graphitron_path_need_followed_claim fc
    ON fc.graph_name = s.graph_name AND fc.coordinate = s.coordinate AND fc.target_type = s.target_type
  JOIN graphitron_join_path_claim c
    ON c.graph_name = fc.graph_name AND c.element_coordinate = fc.claim_coordinate
   AND c.target_type = fc.claim_target_type
  JOIN graphitron_join_path_claim_element el
    ON el.graph_name = fc.graph_name AND el.claim_coordinate = fc.claim_coordinate
   AND el.claim_target_type = fc.claim_target_type AND el.position = s.position
  JOIN graphitron_path_element_written_primary_key pk
    ON pk.graph_name = el.graph_name AND pk.source_name = el.source_name
   AND pk.source_line = el.element_line AND pk.source_column = el.element_column
  JOIN graphitron_path_need_table n
    ON n.graph_name = s.graph_name AND n.coordinate = s.coordinate AND n.target_type = s.target_type
  LEFT JOIN graphitron_join_path_step p
    ON p.graph_name = s.graph_name AND p.coordinate = s.coordinate AND p.target_type = s.target_type
   AND p.position = s.position - 1
  LEFT JOIN graphitron_path_element_table t
    ON t.graph_name = el.graph_name AND t.source_name = el.source_name
   AND t.source_line = el.element_line AND t.source_column = el.element_column
  LEFT JOIN graphitron_tabletype b
    ON b.graph_name = el.graph_name AND b.type_name = el.claim_target_type AND el.last_element
   AND c.claim_kind IN ('FIELD', 'REFERENCE_FOR')
  -- Each of the two tables: the one the path stands at, and the one the element lands on.
 CROSS JOIN (VALUES ('FROM'), ('TO')) AS sd (side)
  JOIN sql_table l
    ON l.source_name = CASE WHEN sd.side = 'FROM' THEN COALESCE(p.to_source_name, n.start_source_name)
                            ELSE COALESCE(t.table_source_name, b.table_source_name) END
   AND l.table_schema = CASE WHEN sd.side = 'FROM' THEN COALESCE(p.to_schema, n.start_schema)
                             ELSE COALESCE(t.table_schema, b.table_schema) END
   AND l.table_name = CASE WHEN sd.side = 'FROM' THEN COALESCE(p.to_table, n.start_table)
                           ELSE COALESCE(t.table_name, b.table_name) END
  JOIN sql_constraint_column kc
    ON kc.source_name = pk.constraint_source_name AND kc.table_schema = pk.constraint_schema
   AND kc.table_name = pk.constraint_table AND kc.constraint_name = pk.constraint_name
 WHERE s.graph_name = ?1 AND s.moves = 0
   AND NOT EXISTS (SELECT 1 FROM sql_column lc
                    WHERE lc.source_name = l.source_name AND lc.table_schema = l.table_schema
                      AND lc.table_name = l.table_name AND lc.column_name_upper = UPPER(kc.column_name))
UNION ALL
SELECT el.source_name, el.element_line, el.element_column,
       CASE WHEN COALESCE(t.table_name, b.table_name) IS NULL
            THEN pk.constraint_name || ' is a primary key, which does not say where the path goes; write the table beside it'
            ELSE pk.constraint_name || ' joins each row of ' || pk.constraint_schema || '.' || pk.constraint_table
              || ' to itself, which only a path of one element on a field returning one row of a type bound to a table does'
             END
  FROM graphitron_join_path_stop s
  JOIN graphitron_path_need_followed_claim fc
    ON fc.graph_name = s.graph_name AND fc.coordinate = s.coordinate AND fc.target_type = s.target_type
  JOIN graphitron_join_path_claim c
    ON c.graph_name = fc.graph_name AND c.element_coordinate = fc.claim_coordinate
   AND c.target_type = fc.claim_target_type
  JOIN graphitron_join_path_claim_element el
    ON el.graph_name = fc.graph_name AND el.claim_coordinate = fc.claim_coordinate
   AND el.claim_target_type = fc.claim_target_type AND el.position = s.position
  JOIN graphitron_path_element_written_primary_key pk
    ON pk.graph_name = el.graph_name AND pk.source_name = el.source_name
   AND pk.source_line = el.element_line AND pk.source_column = el.element_column
  JOIN graphitron_path_need_table n
    ON n.graph_name = s.graph_name AND n.coordinate = s.coordinate AND n.target_type = s.target_type
  LEFT JOIN graphitron_join_path_step p
    ON p.graph_name = s.graph_name AND p.coordinate = s.coordinate AND p.target_type = s.target_type
   AND p.position = s.position - 1
  LEFT JOIN graphitron_path_element_table t
    ON t.graph_name = el.graph_name AND t.source_name = el.source_name
   AND t.source_line = el.element_line AND t.source_column = el.element_column
  LEFT JOIN graphitron_tabletype b
    ON b.graph_name = el.graph_name AND b.type_name = el.claim_target_type AND el.last_element
   AND c.claim_kind IN ('FIELD', 'REFERENCE_FOR')
 WHERE s.graph_name = ?1 AND s.moves = 0
   AND (COALESCE(t.table_name, b.table_name) IS NULL
        OR COALESCE(t.table_source_name, b.table_source_name) = pk.constraint_source_name
           AND COALESCE(t.table_schema, b.table_schema) = pk.constraint_schema
           AND COALESCE(t.table_name, b.table_name) = pk.constraint_table
           AND COALESCE(p.to_source_name, n.start_source_name) = pk.constraint_source_name
           AND COALESCE(p.to_schema, n.start_schema) = pk.constraint_schema
           AND COALESCE(p.to_table, n.start_table) = pk.constraint_table)
