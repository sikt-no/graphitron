-- Write count rule: the rows the occurrence-producers stage writes into
-- graphitron_occurrence_producer_cardinality, off graphitron_occurrence_producer_write staged before it.
-- A write answers a list, MANY, where its input argument is a list or it is written
-- @mutation(multiRow: true), whatever key its input covers, and at most one row, ONE, otherwise. A
-- write takes one input object argument, WRITE_INPUT_NOT_ONE_OBJECT refusing any other, so a list
-- among its field's arguments is its input's.
SELECT w.graph_name,
       w.coordinate,
       w.kind,
       CASE WHEN w.matches = 'MANY'
                 OR EXISTS (SELECT 1 FROM graphitron_argument a
                             WHERE a.graph_name = f.graph_name AND a.type_name = f.type_name
                               AND a.field_name = f.field_name AND a.is_list)
            THEN 'MANY' ELSE 'ONE' END AS cardinality
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
 WHERE w.graph_name = ?1
