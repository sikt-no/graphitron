-- Service source defect rule: the rows the occurrence-producers stage writes into graphitron_entry_defect.
-- A child @service whose source parameter collects a class that is neither a jOOQ table record nor
-- a jOOQ row or record of the key columns, or leaves its element unbounded, at the field: nothing says
-- how to put a parent's key into one, so there is no batch to hand it. The detail is the class, the
-- collection itself where its element is unbounded.
SELECT DISTINCT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_SOURCES_NOT_KEYS' AS code,
       mp.element_class AS detail,
       'occurrence-producers' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = p.graph_name AND cp.coordinate = p.coordinate AND cp.fill = 'SOURCE' AND cp.call_kind = 'SERVICE'
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = cp.graph_name AND cm.coordinate = cp.coordinate AND cm.call = cp.call
  JOIN code_method_parameter mp
    ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
   AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor AND mp.position = cp.position
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND p.start = 'CHILD' AND mp.element_class IS NOT NULL
   -- Keys in no container delivering many are the batch shape's.
   AND EXISTS (SELECT 1 FROM code_delivery_container dc
                WHERE dc.container_class = mp.erased_class AND dc.multiplies)
   AND NOT REGEXP_LIKE(mp.element_class, '^org\.jooq\.(Record|Row)[0-9]+$')
   AND NOT EXISTS (SELECT 1 FROM graphitron_call_parameter_table kt
                    WHERE kt.graph_name = p.graph_name AND kt.source_name = cm.method_source_name
                      AND kt.class_name = cm.method_class_name AND kt.method_name = cm.method_name
                      AND kt.descriptor = cm.method_descriptor AND kt.position = cp.position
                      AND kt.fit = 'RECORD')
UNION ALL
-- A child @service under a @table type whose source parameter collects records of another table, at
-- the field: the batch is the parent rows' keys, and nothing turns a row of the parent's table into a
-- record of another, so no lift is stated and the call has nothing to be handed. The detail is the
-- record class.
SELECT DISTINCT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_SOURCES_OTHER_TABLE',
       mp.element_class,
       'occurrence-producers',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN graphitron_tabletype tt ON tt.graph_name = f.graph_name AND tt.type_name = f.type_name
  JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = p.graph_name AND cp.coordinate = p.coordinate AND cp.fill = 'SOURCE' AND cp.call_kind = 'SERVICE'
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = cp.graph_name AND cm.coordinate = cp.coordinate AND cm.call = cp.call
  JOIN code_method_parameter mp
    ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
   AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor AND mp.position = cp.position
  JOIN graphitron_call_parameter_table kt
    ON kt.graph_name = p.graph_name AND kt.source_name = cm.method_source_name
   AND kt.class_name = cm.method_class_name AND kt.method_name = cm.method_name
   AND kt.descriptor = cm.method_descriptor AND kt.position = cp.position AND kt.fit = 'RECORD'
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND p.start = 'CHILD'
   AND NOT (kt.table_source_name = tt.table_source_name AND kt.table_schema = tt.table_schema
            AND kt.table_name = tt.table_name)
UNION ALL
-- A @service handing back records of a table with no primary key, at the field, at a root or under an
-- object: the records it answers are read back from their table by its primary key, so there is
-- nothing to read them back by. The detail is the table. A child's key table lacking one is the depth
-- defects stage's arm of the same rule.
SELECT DISTINCT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'KEY_TABLE_WITHOUT_PRIMARY_KEY',
       r.table_name,
       'occurrence-producers',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_producer_result r ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND r.table_name IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM sql_primary_key pk
                    WHERE pk.source_name = r.table_source_name AND pk.table_schema = r.table_schema
                      AND pk.table_name = r.table_name)
UNION ALL
-- A @service handing back records of a table whose primary key is too wide to lift them by, at the
-- field: the records are read back through a derived table holding each one's position, its parent's
-- and its key, a typed record of the key's columns and two more, and jOOQ types records up to the
-- widest RecordN only. The detail is the table.
SELECT DISTINCT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_KEY_TOO_WIDE_UNSUPPORTED',
       r.table_name,
       'occurrence-producers',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_producer_result r ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  JOIN sql_primary_key pk
    ON pk.source_name = r.table_source_name AND pk.table_schema = r.table_schema AND pk.table_name = r.table_name
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE'
   AND (SELECT COUNT(*) FROM sql_constraint_column kc
         WHERE kc.source_name = pk.source_name AND kc.table_schema = pk.table_schema
           AND kc.table_name = pk.table_name AND kc.constraint_name = pk.constraint_name) + 2
       > (SELECT MAX(t.degree) FROM code_tuple_class t WHERE t.kind = 'RECORD')
