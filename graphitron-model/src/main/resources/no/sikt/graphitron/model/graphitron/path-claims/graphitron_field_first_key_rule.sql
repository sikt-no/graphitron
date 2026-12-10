-- A field's own claim whose first element offers written foreign keys and no primary key, with the key moves
-- leaving the declaring type's table there.
SELECT c.graph_name,
       c.element_coordinate,
       c.target_type,
       'WRITTEN' AS origin,
       MIN(m.constraint_source_name) AS constraint_source_name,
       MIN(m.constraint_schema) AS constraint_schema,
       MIN(m.constraint_table) AS constraint_table,
       MIN(m.constraint_name) AS constraint_name,
       CASE WHEN MIN(CASE WHEN m.fk_on_from THEN 1 ELSE 0 END) = 1 THEN TRUE ELSE FALSE END AS fk_on_from
  FROM graphitron_join_path_claim c
  JOIN graphitron_field f ON f.graph_name = c.graph_name AND f.coordinate = c.element_coordinate
  JOIN graphitron_tabletype dt ON dt.graph_name = f.graph_name AND dt.type_name = f.type_name
  JOIN graphitron_join_path_key_move m
    ON m.graph_name = c.graph_name AND m.claim_coordinate = c.element_coordinate
   AND m.claim_target_type = c.target_type AND m.position = 0 AND m.key_kind = 'WRITTEN'
  JOIN sql_referential_constraint rc
    ON rc.source_name = m.constraint_source_name AND rc.table_schema = m.constraint_schema
   AND rc.table_name = m.constraint_table AND rc.constraint_name = m.constraint_name
 WHERE c.graph_name = ?1 AND (c.claim_kind IN ('FIELD', 'REFERENCE_FOR')
   AND CASE WHEN m.fk_on_from
            THEN rc.source_name = dt.table_source_name AND rc.table_schema = dt.table_schema
                 AND rc.table_name = dt.table_name
            ELSE rc.referenced_source_name = dt.table_source_name
                 AND rc.referenced_schema = dt.table_schema AND rc.referenced_table = dt.table_name END
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_path_entry e
                     JOIN graphitron_path_element_written_primary_key pk
                       ON pk.graph_name = e.graph_name AND pk.source_name = e.source_name
                      AND pk.source_line = e.element_line AND pk.source_column = e.element_column
                    WHERE e.graph_name = c.graph_name AND e.source_name = c.source_name
                      AND e.anchor_line = c.source_line AND e.anchor_column = c.source_column
                      AND e.place = c.first_place))
 GROUP BY c.graph_name, c.element_coordinate, c.target_type
HAVING COUNT(*) = 1
UNION ALL
SELECT graph_name,
       element_coordinate,
       target_type,
       'INFERRED' AS origin,
       MIN(source_name) AS constraint_source_name,
       MIN(table_schema) AS constraint_schema,
       MIN(table_name) AS constraint_table,
       MIN(constraint_name) AS constraint_name,
       CASE WHEN MIN(CASE WHEN fk_on_from THEN 1 ELSE 0 END) = 1 THEN TRUE ELSE FALSE END AS fk_on_from
       -- An output field between two table-bound types that neither it nor an interface's same-named
       -- field claims a path for, with the keys joining its declaring table and its target's.
  FROM (SELECT DISTINCT f.graph_name, f.coordinate, ft.target_type_name, rc.source_name, rc.table_schema,
                        rc.table_name, rc.constraint_name,
                        -- Away from the declaring table where it holds the key; a key from a table to
                        -- itself by whether the field reads one row.
                        CASE WHEN dt.table_source_name = tt.table_source_name
                                  AND dt.table_schema = tt.table_schema AND dt.table_name = tt.table_name
                             THEN ft.single_valued
                             ELSE CASE WHEN rc.source_name = dt.table_source_name
                                            AND rc.table_schema = dt.table_schema
                                            AND rc.table_name = dt.table_name THEN TRUE ELSE FALSE END END
          FROM graphitron_field f
          JOIN graphitron_tabletype dt ON dt.graph_name = f.graph_name AND dt.type_name = f.type_name
          JOIN graphitron_field_target ft
            ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
          JOIN graphitron_tabletype tt ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
          JOIN sql_referential_constraint rc
            ON (rc.source_name = dt.table_source_name AND rc.table_schema = dt.table_schema
                AND rc.table_name = dt.table_name AND rc.referenced_source_name = tt.table_source_name
                AND rc.referenced_schema = tt.table_schema AND rc.referenced_table = tt.table_name)
            OR (rc.source_name = tt.table_source_name AND rc.table_schema = tt.table_schema
                AND rc.table_name = tt.table_name AND rc.referenced_source_name = dt.table_source_name
                AND rc.referenced_schema = dt.table_schema AND rc.referenced_table = dt.table_name)
         WHERE f.graph_name = ?1
           AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_claim own
                            WHERE own.graph_name = f.graph_name AND own.element_coordinate = f.coordinate)
           AND NOT EXISTS (SELECT 1 FROM graphql_implements_interface ii
                             JOIN graphitron_field inf
                               ON inf.graph_name = ii.graph_name AND inf.type_name = ii.interface_name
                              AND inf.field_name = f.field_name
                             JOIN graphitron_join_path_claim ic
                               ON ic.graph_name = inf.graph_name AND ic.element_coordinate = inf.coordinate
                            WHERE ii.graph_name = f.graph_name AND ii.type_name = f.type_name))
       i (graph_name, element_coordinate, target_type, source_name, table_schema, table_name,
          constraint_name, fk_on_from)
 WHERE i.graph_name = ?1
 GROUP BY graph_name, element_coordinate, target_type
HAVING COUNT(*) = 1 AND MIN(CASE WHEN fk_on_from IS NULL THEN 0 ELSE 1 END) = 1
