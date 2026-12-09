-- The type-backings stage's own defects, one part per row: a type's child fields are generated
-- against one backing class, so a type the populations of graphitron_type_backing answer with more
-- than one class is refused at its definition. TYPE_BACKING_CONTESTED where no table binds the type
-- and its producers and accessors name two or more classes, a part per class, in class order.
-- TYPE_BACKING_TABLE_DISAGREES where a table binds it and a producer or an accessor names a class
-- other than the table's record class: the table at part 0, then a part per other class, in class
-- order. A part's position counts the parts of its kind sorting before it.
SELECT c.graph_name, d.source_name, d.source_line, d.source_column,
       (SELECT COUNT(DISTINCT e.class_name) FROM graphitron_type_backing e
         WHERE e.graph_name = c.graph_name AND e.type_name = c.type_name
           AND e.class_name < c.class_name) AS position,
       'TYPE_BACKING_CONTESTED' AS code, 'type-backings' AS stage,
       c.class_name || CASE WHEN c.declared_via = 'PRODUCER' THEN ' (a producer)'
                            ELSE ' (an accessor)' END AS detail
  FROM graphitron_type_backing c
  JOIN graphql_ast_type_declaration_entry d
    ON d.graph_name = c.graph_name AND d.name = c.type_name AND d.is_extension = FALSE
 WHERE c.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_type_backing o
                WHERE o.graph_name = c.graph_name AND o.type_name = c.type_name
                  AND o.class_name <> c.class_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_backing t
                    WHERE t.graph_name = c.graph_name AND t.type_name = c.type_name
                      AND t.declared_via = 'BOUND_TABLE')
UNION ALL
SELECT t.graph_name, d.source_name, d.source_line, d.source_column, 0,
       'TYPE_BACKING_TABLE_DISAGREES', 'type-backings',
       'table ' || b.table_schema || '.' || b.table_name || ' (' || t.class_name || ')'
  FROM graphitron_type_backing t
  JOIN graphitron_tabletype b ON b.graph_name = t.graph_name AND b.type_name = t.type_name
  JOIN graphql_ast_type_declaration_entry d
    ON d.graph_name = t.graph_name AND d.name = t.type_name AND d.is_extension = FALSE
 WHERE t.graph_name = ?1 AND t.declared_via = 'BOUND_TABLE'
   AND EXISTS (SELECT 1 FROM graphitron_type_backing o
                WHERE o.graph_name = t.graph_name AND o.type_name = t.type_name
                  AND o.class_name <> t.class_name)
UNION ALL
SELECT c.graph_name, d.source_name, d.source_line, d.source_column,
       1 + (SELECT COUNT(DISTINCT e.class_name) FROM graphitron_type_backing e
             WHERE e.graph_name = c.graph_name AND e.type_name = c.type_name
               AND e.class_name <> t.class_name AND e.class_name < c.class_name),
       'TYPE_BACKING_TABLE_DISAGREES', 'type-backings',
       c.class_name || CASE WHEN c.declared_via = 'PRODUCER' THEN ' (a producer)'
                            ELSE ' (an accessor)' END
  FROM graphitron_type_backing c
  JOIN graphitron_type_backing t
    ON t.graph_name = c.graph_name AND t.type_name = c.type_name AND t.declared_via = 'BOUND_TABLE'
  JOIN graphql_ast_type_declaration_entry d
    ON d.graph_name = c.graph_name AND d.name = c.type_name AND d.is_extension = FALSE
 WHERE c.graph_name = ?1 AND c.class_name <> t.class_name
