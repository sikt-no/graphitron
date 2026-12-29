-- Handed order rule: the rows the occurrence-orderings stage writes into
-- graphitron_occurrence_handed_order. A list whose rows come in the order code handed them over,
-- which graphitron keeps and never sorts: the list a @service or an @externalField returns, the list a
-- member of an object either returns hands over, its records re-read or its values as they are, and a payload's list of the
-- records the service returned. A list below a row either returned, reached by a path, is
-- graphitron's own read and has no row.
SELECT o.graph_name, o.coordinate
  FROM graphitron_occurrence o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  LEFT JOIN graphitron_occurrence_producer p ON p.graph_name = o.graph_name AND p.coordinate = o.coordinate
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD'
   AND EXISTS (SELECT 1 FROM graphitron_field_many m
                WHERE m.graph_name = f.graph_name AND m.type_name = f.type_name AND m.field_name = f.field_name)
   AND (p.kind = 'SERVICE'
        -- The list an @externalField's expression answers.
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_reader x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.coordinate AND x.reads = 'EXPRESSION')
        -- The list's own records, handed over and each re-read by its primary key: by a member of the
        -- object, or, where the parent is the service's own field, held by its payload.
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_source_key k
                    WHERE k.graph_name = o.graph_name AND k.coordinate = o.coordinate AND k.key_of = 'TARGET'
                      AND (k.read = 'ACCESSOR'
                           OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                                       WHERE pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate
                                         AND pp.kind = 'SERVICE')))
        -- The same of a list of an interface on one table, whose member's records are its own where no
        -- path leads from them.
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_source_key k
                    WHERE k.graph_name = o.graph_name AND k.coordinate = o.coordinate
                      AND k.read = 'ACCESSOR' AND k.key_of = 'SOURCE')
           AND NOT EXISTS (SELECT 1 FROM graphitron_join_path jp
                            WHERE jp.graph_name = o.graph_name AND jp.coordinate = o.coordinate)
        -- Nothing is run for the values: a member of the object hands them over, or the payload of the
        -- service's own field reads one off each record, a node id or a column.
        OR p.coordinate IS NULL
           AND (EXISTS (SELECT 1 FROM graphitron_occurrence_source s
                         WHERE s.graph_name = o.graph_name AND s.coordinate = o.coordinate AND s.kind = 'OBJECT')
                OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                            WHERE pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate
                              AND pp.kind = 'SERVICE')))
