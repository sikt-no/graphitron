-- The parent-row columns whose null makes a field under a nesting field absent, each such field a
-- COLUMNS member of graphitron_occurrence_provable_member, staged from these rows. A column field read
-- off the parent's row is absent where its column is null. A field reached down a path is absent
-- where any column of its first step's key on the parent's side is: a reference to a table-bound
-- object, single or list, and a scalar whose column lies down the path. No other field takes part:
-- an @externalField, a @service or routine producer, a polymorphic field, a @pivot, a path a routine
-- takes anywhere, and a reference whose first step joins by a condition alone. A node id read off
-- the parent's row is absent where any of its key columns is, as its encoder answers null on any null
-- key column: a foreign @nodeId's key columns, and a local one's, the last two arms, each keeping
-- only the columns of the row being read, the table of the type whose projection reads the field,
-- never a key carried from another table. Under a @construct each is the column its mapping fills
-- the slot from, as the bindings state it. A constructed node's own id binds no column: its columns are
-- graphitron_occurrence_absence_constructed_id_rule's.
SELECT m.graph_name,
       m.coordinate,
       oc.table_source_name,
       oc.table_schema,
       oc.table_name,
       oc.column_name,
       n.coordinate AS nesting_coordinate
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
  JOIN graphitron_field f ON f.graph_name = m.graph_name AND f.coordinate = m.element_coordinate
  JOIN graphitron_occurrence_column oc ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate
 WHERE n.graph_name = ?1 AND (m.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s
                    WHERE s.graph_name = m.graph_name AND s.coordinate = m.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_reader r
                    WHERE r.graph_name = m.graph_name AND r.coordinate = m.coordinate AND r.reads = 'EXPRESSION')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer op
                    WHERE op.graph_name = m.graph_name AND op.coordinate = m.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_result_pivot pv
                    WHERE pv.graph_name = f.graph_name AND pv.pivot_type_name = f.type_name
                      AND pv.pivot_field_name = f.field_name))
UNION
SELECT m.graph_name,
       m.coordinate,
       sc.from_source_name,
       sc.from_schema,
       sc.from_table,
       sc.from_column,
       n.coordinate AS nesting_coordinate
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
  JOIN graphitron_field f ON f.graph_name = m.graph_name AND f.coordinate = m.element_coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type
  JOIN graphitron_join_path_step_column sc
    ON sc.graph_name = m.graph_name AND sc.coordinate = m.coordinate AND sc.position = 0
 WHERE n.graph_name = ?1 AND (m.kind = 'FIELD'
   -- A table-bound object, or a scalar binding a column where its path lands; an interface or a
   -- union is polymorphic, and a node id binds no column.
   AND (t.kind = 'OBJECT'
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_column oc
                    WHERE oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate))
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                    WHERE sr.graph_name = m.graph_name AND sr.coordinate = m.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_reader r
                    WHERE r.graph_name = m.graph_name AND r.coordinate = m.coordinate AND r.reads = 'EXPRESSION')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer op
                    WHERE op.graph_name = m.graph_name AND op.coordinate = m.coordinate
                      AND op.kind IN ('SERVICE', 'ROUTINE'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_result_pivot pv
                    WHERE pv.graph_name = f.graph_name AND pv.pivot_type_name = f.type_name
                      AND pv.pivot_field_name = f.field_name))
UNION
SELECT m.graph_name,
       m.coordinate,
       fc.table_source_name,
       fc.table_schema,
       fc.table_name,
       fc.column_name,
       n.coordinate AS nesting_coordinate
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
  JOIN graphitron_occurrence_foreign_node_id_column fc
    ON fc.graph_name = m.graph_name AND fc.coordinate = m.coordinate
  JOIN graphitron_occurrence_projection pr ON pr.graph_name = m.graph_name AND pr.coordinate = m.coordinate
  JOIN graphitron_tabletype tt
    ON tt.graph_name = pr.graph_name AND tt.type_name = pr.type_name
   AND tt.table_source_name = fc.table_source_name AND tt.table_schema = fc.table_schema
   AND tt.table_name = fc.table_name
 WHERE n.graph_name = ?1 AND (m.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s
                    WHERE s.graph_name = m.graph_name AND s.coordinate = m.coordinate))
UNION
SELECT m.graph_name,
       m.coordinate,
       ni.table_source_name,
       ni.table_schema,
       ni.table_name,
       ni.column_name,
       n.coordinate AS nesting_coordinate
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
  JOIN graphitron_occurrence_node_id ni ON ni.graph_name = m.graph_name AND ni.coordinate = m.coordinate
  JOIN graphitron_occurrence_projection pr ON pr.graph_name = m.graph_name AND pr.coordinate = m.coordinate
  JOIN graphitron_tabletype tt
    ON tt.graph_name = pr.graph_name AND tt.type_name = pr.type_name
   AND tt.table_source_name = ni.table_source_name AND tt.table_schema = ni.table_schema
   AND tt.table_name = ni.table_name
 WHERE n.graph_name = ?1 AND (m.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s
                    WHERE s.graph_name = m.graph_name AND s.coordinate = m.coordinate))
