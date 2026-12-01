-- Whether a field returns many: a list, or a connection over its target. Both inputs are this field's
-- own, its list wrapper and the connection it was unwrapped from, so the answer is stated once here
-- at field grain rather than spelled again by each rule that asks it of a field or its occurrences.
SELECT ft.graph_name,
       ft.type_name,
       ft.field_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_field_target ft
  JOIN graphitron_field f
    ON f.graph_name = ft.graph_name AND f.type_name = ft.type_name AND f.field_name = ft.field_name
 WHERE ft.graph_name = ?1 AND (f.is_list OR ft.wrapper_type_name IS NOT NULL)
