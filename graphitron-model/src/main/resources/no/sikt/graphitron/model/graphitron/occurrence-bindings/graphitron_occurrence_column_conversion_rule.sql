-- How a value the caller passes becomes the value of the column it binds, at each argument or input
-- field binding one: the constant of its name where the argument is an enum and the column's Java type
-- is no String, that being an enum the column's converter or jOOQ generated; through the column's own
-- data type where it is an ID, sent as text whatever the key's type; and as sent otherwise. Every
-- reader that hands a caller's value to a column reads it here, so the rule is stated once.
SELECT oc.graph_name,
       oc.coordinate,
       oc.bound,
       CASE WHEN t.kind = 'ENUM' AND c.binding_type <> 'java.lang.String' THEN 'ENUM_CONSTANT'
            WHEN COALESCE(a.named_type, f.named_type) = 'ID' THEN 'CONVERTED'
            ELSE 'DIRECT' END AS conversion,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_column oc
  JOIN graphitron_occurrence o
    ON o.graph_name = oc.graph_name AND o.coordinate = oc.coordinate
   AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
  LEFT JOIN graphitron_argument a
    ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  LEFT JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_type t
    ON t.graph_name = o.graph_name AND t.type_name = COALESCE(a.named_type, f.named_type)
  JOIN sql_column c
    ON c.source_name = oc.table_source_name AND c.table_schema = oc.table_schema
   AND c.table_name = oc.table_name AND c.column_name = oc.column_name
 WHERE oc.graph_name = ?1
