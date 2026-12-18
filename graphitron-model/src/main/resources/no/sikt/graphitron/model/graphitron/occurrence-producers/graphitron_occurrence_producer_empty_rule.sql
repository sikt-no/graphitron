-- Empty answer rule: the rows the occurrence-producers stage writes into graphitron_occurrence_producer_empty.
-- A list of table-bound records answers an empty list: a service's whatever the method returns them
-- in, a root lookup's, keyed by its own list of keys, given none of which it finds no row, and an
-- insert's, which writes no row for an empty list of inputs, and an update's, which sets none. A root
-- update's or delete's list of ids answers an empty list too, writing no row for an empty list of
-- inputs. A node
-- fetcher decodes its ids rather than keying a table, and a filter's empty list filters nothing, so
-- neither answers empty.
SELECT r.graph_name,
       r.coordinate,
       'LIST' AS empty
  FROM graphitron_occurrence_producer_result r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate
 WHERE r.graph_name = ?1
   AND (r.table_name IS NOT NULL AND r.shape = 'RECORD_LIST'
        AND (p.kind = 'SERVICE'
             OR p.kind IN ('INSERT', 'UPDATE') AND p.start = 'ROOT'
                AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence po
                          JOIN graphitron_field pf ON pf.graph_name = po.graph_name AND pf.coordinate = po.element_coordinate
                          JOIN graphitron_field_target pt
                            ON pt.graph_name = pf.graph_name AND pt.type_name = pf.type_name AND pt.field_name = pf.field_name
                           AND pt.wrapper_type_name IS NULL
                          JOIN graphitron_type py
                            ON py.graph_name = pt.graph_name AND py.type_name = pt.target_type_name AND py.kind = 'OBJECT'
                         WHERE po.graph_name = r.graph_name AND po.coordinate = r.coordinate
                           AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype pb
                                            WHERE pb.graph_name = pt.graph_name AND pb.type_name = pt.target_type_name))
             OR p.kind = 'LOOKUP' AND p.start = 'ROOT'
                AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_node pn
                                 WHERE pn.graph_name = p.graph_name AND pn.coordinate = p.coordinate))
        OR p.kind IN ('UPDATE', 'DELETE') AND p.start = 'ROOT' AND r.shape = 'SCALAR'
           AND EXISTS (SELECT 1 FROM graphitron_occurrence o
                         JOIN graphitron_field f
                           ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
                        WHERE o.graph_name = r.graph_name AND o.coordinate = r.coordinate AND f.is_list))
UNION ALL
-- A root insert's or update's payload, an object type bound to no table, its field taking a list
-- argument, answers an empty result over the table it writes, writing no row for an empty list of
-- inputs.
SELECT r.graph_name,
       r.coordinate,
       'RESULT'
  FROM graphitron_occurrence_producer_result r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate
 WHERE r.graph_name = ?1
   AND p.kind IN ('INSERT', 'UPDATE') AND p.start = 'ROOT'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence po
             JOIN graphitron_field pf ON pf.graph_name = po.graph_name AND pf.coordinate = po.element_coordinate
             JOIN graphitron_field_target pt
               ON pt.graph_name = pf.graph_name AND pt.type_name = pf.type_name AND pt.field_name = pf.field_name
              AND pt.wrapper_type_name IS NULL
             JOIN graphitron_type py
               ON py.graph_name = pt.graph_name AND py.type_name = pt.target_type_name AND py.kind = 'OBJECT'
            WHERE po.graph_name = r.graph_name AND po.coordinate = r.coordinate
              AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype pb
                               WHERE pb.graph_name = pt.graph_name AND pb.type_name = pt.target_type_name))
   AND EXISTS (SELECT 1 FROM graphitron_occurrence o
                 JOIN graphitron_field f
                   ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
                 JOIN graphitron_argument a
                   ON a.graph_name = f.graph_name AND a.type_name = f.type_name AND a.field_name = f.field_name
                WHERE o.graph_name = r.graph_name AND o.coordinate = r.coordinate AND a.is_list)
UNION ALL
-- Any other result answers the collection its method returns, where it is one.
SELECT r.graph_name,
       r.coordinate,
       CASE m.result_erased_class WHEN 'java.util.Set' THEN 'SET' WHEN 'org.jooq.Result' THEN 'RESULT'
            ELSE 'LIST' END
  FROM graphitron_occurrence_producer_result r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.kind = 'SERVICE'
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = r.graph_name AND cm.coordinate = r.coordinate AND cm.call = 'producer'
  JOIN code_method m
    ON m.source_name = cm.method_source_name AND m.class_name = cm.method_class_name
   AND m.method_name = cm.method_name AND m.descriptor = cm.method_descriptor
 WHERE r.graph_name = ?1 AND r.table_name IS NULL
   AND m.result_erased_class IN ('java.util.List', 'java.util.Collection', 'java.lang.Iterable', 'java.util.Set',
                                 'org.jooq.Result')
