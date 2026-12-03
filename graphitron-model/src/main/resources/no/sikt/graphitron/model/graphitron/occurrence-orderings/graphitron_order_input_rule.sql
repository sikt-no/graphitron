-- Order input rule: the rows the occurrence-orderings stage writes into graphitron_order_input.
-- The input type an @orderBy argument takes, as it shapes the argument: the one field typed as an enum
-- whose values carry @order or @index, non-null, which the client picks an order by, and the one other
-- enum field, which the client picks the direction by. A type without exactly one of each states no
-- row, and so does one whose sort field a client may leave out, which would be a value of the input
-- that picks no order.
SELECT DISTINCT a.graph_name, a.named_type AS type_name, s.field_name AS sort_field_name,
       d.field_name AS direction_field_name
  FROM graphitron_argument a
  JOIN graphitron_field s ON s.graph_name = a.graph_name AND s.type_name = a.named_type
  JOIN graphitron_sort_enum se ON se.graph_name = s.graph_name AND se.type_name = s.named_type
  JOIN graphitron_field d
    ON d.graph_name = a.graph_name AND d.type_name = a.named_type AND d.field_name <> s.field_name
  JOIN graphitron_type dt ON dt.graph_name = d.graph_name AND dt.type_name = d.named_type AND dt.kind = 'ENUM'
 WHERE a.graph_name = ?1 AND s.non_null
   AND EXISTS (SELECT 1 FROM graphitron_directive_application o
                WHERE o.graph_name = a.graph_name AND o.coordinate = a.coordinate
                  AND o.directive_name = 'orderBy')
   AND NOT EXISTS (SELECT 1 FROM graphitron_sort_enum de
                    WHERE de.graph_name = d.graph_name AND de.type_name = d.named_type)
   AND NOT EXISTS (SELECT 1 FROM graphitron_field s2
                     JOIN graphitron_sort_enum se2
                       ON se2.graph_name = s2.graph_name AND se2.type_name = s2.named_type
                    WHERE s2.graph_name = s.graph_name AND s2.type_name = s.type_name
                      AND s2.field_name <> s.field_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_field d2
                     JOIN graphitron_type t2
                       ON t2.graph_name = d2.graph_name AND t2.type_name = d2.named_type AND t2.kind = 'ENUM'
                    WHERE d2.graph_name = d.graph_name AND d2.type_name = d.type_name
                      AND d2.field_name NOT IN (d.field_name, s.field_name))
