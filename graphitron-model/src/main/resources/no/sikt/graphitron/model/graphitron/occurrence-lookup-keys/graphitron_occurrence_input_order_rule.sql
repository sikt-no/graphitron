-- Input order rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_occurrence_input_order.
-- The producers owing their answer in the order of their input, the plural identifying field: a list
-- argument naming one item per element, answered with one item per element. Two things declare one.
-- A root lookup whose @lookupKey argument is a list, the first such argument in declaration order
-- where several parallel lists key it; a child lookup, @splitQuery or inline, answers its parent and
-- is no root field, so it declares nothing. And by shape alone, an insert, a delete or a routine on the mutation
-- root whose field returns a list and takes exactly one list argument, whose elements, scalars or input
-- objects, it writes one each; only list arguments are counted, so scalars beside the list, a routine's
-- customer id say, leave the shape whole. A filter list without @lookupKey on a query field declares
-- nothing. Each kind's reader decides how it keeps the order.
SELECT p.graph_name, p.coordinate, k.coordinate AS argument_coordinate, 'LOOKUP_KEY' AS declared_by, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence k
    ON k.graph_name = p.graph_name AND k.parent_coordinate = p.coordinate AND k.kind = 'FIELD_ARGUMENT'
  JOIN graphitron_argument a ON a.graph_name = k.graph_name AND a.coordinate = k.element_coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'LOOKUP' AND p.start = 'ROOT' AND a.is_list
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_lookup_key lk
                WHERE lk.graph_name = p.graph_name AND lk.coordinate = p.coordinate
                  AND lk.argument_ordinal = a.ordinal)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_lookup_key lk
                     JOIN graphitron_argument b
                       ON b.graph_name = a.graph_name AND b.type_name = a.type_name
                      AND b.field_name = a.field_name AND b.ordinal = lk.argument_ordinal
                    WHERE lk.graph_name = p.graph_name AND lk.coordinate = p.coordinate
                      AND b.is_list AND b.ordinal < a.ordinal)
UNION ALL
SELECT p.graph_name, p.coordinate, k.coordinate, 'WRITE_SHAPE', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_occurrence k
    ON k.graph_name = p.graph_name AND k.parent_coordinate = p.coordinate AND k.kind = 'FIELD_ARGUMENT'
  JOIN graphitron_argument a ON a.graph_name = k.graph_name AND a.coordinate = k.element_coordinate
 WHERE p.graph_name = ?1 AND p.kind IN ('INSERT', 'DELETE', 'ROUTINE') AND p.start = 'ROOT' AND f.is_list AND a.is_list
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence k2
                     JOIN graphitron_argument a2
                       ON a2.graph_name = k2.graph_name AND a2.coordinate = k2.element_coordinate
                    WHERE k2.graph_name = k.graph_name AND k2.parent_coordinate = k.parent_coordinate
                      AND k2.kind = 'FIELD_ARGUMENT' AND k2.coordinate <> k.coordinate AND a2.is_list)
