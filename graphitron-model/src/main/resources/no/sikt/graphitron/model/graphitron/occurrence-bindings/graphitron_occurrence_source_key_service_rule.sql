-- Source key service rule: the rows the occurrence-bindings stage writes into
-- graphitron_occurrence_source_key
-- for a service under a row or a record, keyed on the primary key of the table the row or record is
-- of. Under a row graphitron selected that is the declaring type's own table or the one a nesting
-- field above it reads off, never the table the service's own result is of; under a record handed
-- over, the record's. Its key parameter takes that table's records or, under a row graphitron
-- selected, its key columns. The batch holds the parent's keys, so the key is the source's even
-- where the service returns rows of the same table; a service hands its source key to its call and
-- starts no query, so it states no lift, its start and path NULL.
-- A key table with no primary key gives a row with no constraint, which
-- KEY_TABLE_WITHOUT_PRIMARY_KEY refuses at the field.
SELECT p.graph_name,
       p.coordinate,
       'COLUMNS' AS read,
       'ONE' AS arity,
       COALESCE(dtt.table_source_name, pst.table_source_name, st.table_source_name) AS key_source_name,
       COALESCE(dtt.table_schema, pst.table_schema, st.table_schema) AS key_schema,
       COALESCE(dtt.table_name, pst.table_name, st.table_name) AS key_table,
       k.constraint_name AS key_constraint,
       'SOURCE' AS key_of,
       CAST(NULL AS VARCHAR) AS path_target_type,
       CAST(NULL AS VARCHAR) AS start
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  LEFT JOIN graphitron_tabletype dtt ON dtt.graph_name = f.graph_name AND dtt.type_name = f.type_name
  LEFT JOIN graphitron_occurrence_nesting pn
    ON pn.graph_name = o.graph_name AND pn.coordinate = o.parent_coordinate AND dtt.type_name IS NULL
  LEFT JOIN graphitron_occurrence_source_table pst
    ON pst.graph_name = pn.graph_name AND pst.coordinate = pn.coordinate
  LEFT JOIN graphitron_occurrence_source_table st
    ON st.graph_name = p.graph_name AND st.coordinate = p.coordinate
   AND dtt.type_name IS NULL AND pn.coordinate IS NULL
  LEFT JOIN sql_constraint k
    ON k.source_name = COALESCE(dtt.table_source_name, pst.table_source_name, st.table_source_name)
   AND k.table_schema = COALESCE(dtt.table_schema, pst.table_schema, st.table_schema)
   AND k.table_name = COALESCE(dtt.table_name, pst.table_name, st.table_name)
   AND k.constraint_type = 'PRIMARY KEY'
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = p.graph_name AND cm.coordinate = p.coordinate AND cm.call = 'producer'
  JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = cm.graph_name AND cp.coordinate = cm.coordinate AND cp.call = cm.call
   AND cp.fill = 'SOURCE'
  JOIN code_method_parameter mp
    ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
   AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor
   AND mp.position = cp.position
 WHERE p.graph_name = ?1 AND p.start = 'CHILD' AND p.kind = 'SERVICE'
   AND COALESCE(dtt.table_name, pst.table_name, st.table_name) IS NOT NULL
   -- The rows the key is read off are of one table.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source os
                    WHERE os.graph_name = COALESCE(pst.graph_name, st.graph_name)
                      AND os.coordinate = COALESCE(pst.coordinate, st.coordinate)
                      AND os.tables = 'MANY')
   AND (EXISTS (SELECT 1 FROM graphitron_call_parameter_table kt
                 WHERE kt.graph_name = p.graph_name AND kt.fit = 'RECORD' AND kt.delivery IS NOT NULL
                   AND kt.source_name = mp.source_name AND kt.class_name = mp.class_name
                   AND kt.method_name = mp.method_name AND kt.descriptor = mp.descriptor
                   AND kt.position = mp.position
                   AND kt.table_source_name = COALESCE(dtt.table_source_name, pst.table_source_name, st.table_source_name)
                   AND kt.table_schema = COALESCE(dtt.table_schema, pst.table_schema, st.table_schema)
                   AND kt.table_name = COALESCE(dtt.table_name, pst.table_name, st.table_name))
        OR ((dtt.type_name IS NOT NULL OR pn.coordinate IS NOT NULL)
            AND (LEFT(mp.element_class, 15) = 'org.jooq.Record' OR LEFT(mp.element_class, 12) = 'org.jooq.Row')))
   -- Under a row of a table-bound type or a nesting field reading one, or a record its parent
   -- handed over.
   AND (dtt.type_name IS NOT NULL OR pn.coordinate IS NOT NULL
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                 WHERE pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate
                   AND pp.kind IN ('SERVICE', 'INSERT', 'UPDATE', 'DELETE', 'ROUTINE'))
        OR EXISTS (SELECT 1 FROM graphitron_occurrence po
                     JOIN graphitron_code_reference xr
                       ON xr.graph_name = po.graph_name AND xr.coordinate = po.element_coordinate
                      AND xr.directive_name = 'externalField' AND xr.kind = 'ROOT'
                     JOIN graphitron_code_reference_resolution xs
                       ON xs.graph_name = xr.graph_name AND xs.coordinate = xr.coordinate
                      AND xs.directive_name = xr.directive_name AND xs.ordinal = xr.ordinal
                      AND xs.owner = xr.owner
                    WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate))
