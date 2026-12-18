-- A field under records handed over claims the table they are records of, HANDED. A service or a
-- write hands what graphitron_occurrence_producer_result states for its occurrence: records of its
-- table where it names one, a write's of the table it writes under a payload as under a table-bound
-- type, else records of every table whose record is the class it names. A field no producer answers,
-- an @externalField's, hands the record its Field carries, as graphitron_field_handed_record states it.
SELECT o.graph_name, o.coordinate, 'record' AS rule, 'TABLE' AS kind, r.table_source_name, r.table_schema,
       r.table_name, 'HANDED' AS basis
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence p ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
  JOIN graphitron_occurrence_producer pp ON pp.graph_name = p.graph_name AND pp.coordinate = p.coordinate
   AND pp.kind IN ('SERVICE', 'INSERT', 'UPDATE', 'DELETE')
  JOIN graphitron_occurrence_producer_result r
    ON r.graph_name = pp.graph_name AND r.coordinate = pp.coordinate AND r.table_name IS NOT NULL
  JOIN graphitron_field cf ON cf.graph_name = o.graph_name AND cf.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?2 AND (o.kind = 'FIELD' AND p.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source po
                     WHERE po.graph_name = p.graph_name AND po.coordinate = p.coordinate AND po.kind = 'OBJECT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field ef
                     WHERE ef.graph_name = cf.graph_name AND ef.type_name = cf.type_name
                       AND ef.field_name = cf.field_name))
UNION
SELECT o.graph_name, o.coordinate, 'record' AS rule, 'TABLE' AS kind, h.source_name AS table_source_name, h.table_schema,
       h.table_name, 'HANDED' AS basis
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence p ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
  JOIN graphitron_occurrence_producer pp ON pp.graph_name = p.graph_name AND pp.coordinate = p.coordinate
   AND pp.kind IN ('SERVICE', 'INSERT', 'UPDATE', 'DELETE')
  JOIN graphitron_occurrence_producer_result r
    ON r.graph_name = pp.graph_name AND r.coordinate = pp.coordinate AND r.table_name IS NULL
  JOIN store_graph_source gs ON gs.graph_name = r.graph_name
  JOIN sql_table h ON h.source_name = gs.source_name AND h.record_class_fqn = r.class_name
  JOIN graphitron_field cf ON cf.graph_name = o.graph_name AND cf.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?2 AND (o.kind = 'FIELD' AND p.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source po
                     WHERE po.graph_name = p.graph_name AND po.coordinate = p.coordinate AND po.kind = 'OBJECT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field ef
                     WHERE ef.graph_name = cf.graph_name AND ef.type_name = cf.type_name
                       AND ef.field_name = cf.field_name))
UNION
SELECT o.graph_name, o.coordinate, 'record' AS rule, 'TABLE' AS kind, hr.table_source_name, hr.table_schema,
       hr.table_name, 'HANDED' AS basis
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence p ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
  JOIN graphitron_field pf ON pf.graph_name = p.graph_name AND pf.coordinate = p.element_coordinate
  JOIN graphitron_field_handed_record hr
    ON hr.graph_name = pf.graph_name AND hr.type_name = pf.type_name AND hr.field_name = pf.field_name
  JOIN graphitron_field cf ON cf.graph_name = o.graph_name AND cf.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?2 AND (o.kind = 'FIELD' AND p.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer hp
                    WHERE hp.graph_name = p.graph_name AND hp.coordinate = p.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source po
                     WHERE po.graph_name = p.graph_name AND po.coordinate = p.coordinate AND po.kind = 'OBJECT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field ef
                     WHERE ef.graph_name = cf.graph_name AND ef.type_name = cf.type_name
                       AND ef.field_name = cf.field_name))
