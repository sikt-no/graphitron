-- The condition tree beneath each @assertType's type: argument, a node per condition reached from the
-- literal, with the operator and, for is and implements, the type named. The anchors read the graph
-- alone, ?1, so the recursion starts from this graph's applications rather than every graph's.
WITH RECURSIVE
-- Each condition written under an @assertType's type: argument, an object literal setting exactly one
-- of TypeCondition's fields, with that field's value. One setting none or two is no condition.
cond (graph_name, source_name, source_line, source_column, field_name, field_line, field_column,
      field_kind, field_text) AS (
  SELECT o.graph_name, o.source_name, o.source_line, o.source_column,
         f.object_field_name, f.source_line, f.source_column, f.kind, f.written_text
    FROM graphql_ast_value_entry o
    JOIN graphql_ast_applied_argument_entry a
      ON a.graph_name = o.graph_name AND a.source_name = o.source_name
     AND a.source_line = o.holder_line AND a.source_column = o.holder_column AND a.name = 'type'
    JOIN graphql_ast_directive_application_entry d
      ON d.graph_name = a.graph_name AND d.source_name = a.source_name
     AND d.source_line = a.parent_line AND d.source_column = a.parent_column AND d.name = 'assertType'
    JOIN graphql_ast_value_entry f
      ON f.graph_name = o.graph_name AND f.source_name = o.source_name
     AND f.parent_line = o.source_line AND f.parent_column = o.source_column
   WHERE o.graph_name = ?1 AND o.kind = 'OBJECT'
     AND f.object_field_name IN ('is', 'implements', 'anyOf', 'allOf', 'not')
     AND NOT EXISTS (SELECT 1 FROM graphql_ast_value_entry g
                      WHERE g.graph_name = o.graph_name AND g.source_name = o.source_name
                        AND g.parent_line = o.source_line AND g.parent_column = o.source_column
                        AND g.object_field_name IS NOT NULL
                        AND NOT (g.source_line = f.source_line AND g.source_column = f.source_column))
),
-- One step down from a combinator to a condition beneath it, named by the field taken and, under
-- anyOf or allOf, the element's index. A lone condition written where a list belongs is the list of
-- one the specification coerces it to.
step (graph_name, source_name, parent_line, parent_column, child_line, child_column, segment) AS (
  SELECT c.graph_name, c.source_name, c.source_line, c.source_column, c.field_line, c.field_column,
         CAST('not' AS VARCHAR)
    FROM cond c
   WHERE c.field_name = 'not' AND c.field_kind = 'OBJECT'
  UNION ALL
  SELECT c.graph_name, c.source_name, c.source_line, c.source_column, e.source_line, e.source_column,
         c.field_name || '.' || CAST(e.position AS VARCHAR)
    FROM cond c
    JOIN graphql_ast_value_entry e
      ON e.graph_name = c.graph_name AND e.source_name = c.source_name
     AND e.parent_line = c.field_line AND e.parent_column = c.field_column
   WHERE c.field_name IN ('anyOf', 'allOf') AND c.field_kind = 'LIST' AND e.kind = 'OBJECT'
  UNION ALL
  SELECT c.graph_name, c.source_name, c.source_line, c.source_column, c.field_line, c.field_column,
         c.field_name || '.0'
    FROM cond c
   WHERE c.field_name IN ('anyOf', 'allOf') AND c.field_kind = 'OBJECT'
),
-- The tree: the type: literal of each requirement graphitron_assert_type_rule states, then every
-- condition one step beneath a node already reached.
tree (graph_name, coordinate, ordinal, node_path, parent_path, source_name, source_line,
      source_column) AS (
  SELECT da.graph_name, da.coordinate, da.ordinal, CAST('0' AS VARCHAR), CAST(NULL AS VARCHAR),
         tv.source_name, tv.source_line, tv.source_column
    FROM graphql_directive_application da
    JOIN graphitron_element el
      ON el.graph_name = da.graph_name AND el.coordinate = da.coordinate
     AND el.element_kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
    JOIN graphql_ast_applied_argument_entry ta
      ON ta.graph_name = da.graph_name AND ta.source_name = da.source_name
     AND ta.parent_line = da.source_line AND ta.parent_column = da.source_column AND ta.name = 'type'
    JOIN graphql_ast_value_entry tv
      ON tv.graph_name = ta.graph_name AND tv.source_name = ta.source_name
     AND tv.holder_line = ta.source_line AND tv.holder_column = ta.source_column
     AND tv.parent_line IS NULL
   WHERE da.graph_name = ?1 AND da.directive_name = 'assertType' AND tv.kind = 'OBJECT'
     -- the requirement itself is a row, its component written as a string
     AND EXISTS (SELECT 1 FROM graphql_ast_applied_argument_entry ca
                   JOIN graphql_ast_value_entry cv
                     ON cv.graph_name = ca.graph_name AND cv.source_name = ca.source_name
                    AND cv.holder_line = ca.source_line AND cv.holder_column = ca.source_column
                    AND cv.parent_line IS NULL
                  WHERE ca.graph_name = da.graph_name AND ca.source_name = da.source_name
                    AND ca.parent_line = da.source_line AND ca.parent_column = da.source_column
                    AND ca.name = 'component' AND cv.kind = 'STRING')
  UNION ALL
  SELECT t.graph_name, t.coordinate, t.ordinal, t.node_path || '.' || s.segment, t.node_path,
         t.source_name, s.child_line, s.child_column
    FROM tree t
    JOIN step s
      ON s.graph_name = t.graph_name AND s.source_name = t.source_name
     AND s.parent_line = t.source_line AND s.parent_column = t.source_column
)
SELECT t.graph_name, t.coordinate, t.ordinal, t.node_path, t.parent_path,
       CASE c.field_name WHEN 'is' THEN 'IS' WHEN 'implements' THEN 'IMPLEMENTS'
                         WHEN 'anyOf' THEN 'ANY_OF' WHEN 'allOf' THEN 'ALL_OF' ELSE 'NOT' END AS operator,
       CASE WHEN c.field_name IN ('is', 'implements') THEN c.field_text END AS type_name,
       t.source_name, t.source_line, t.source_column, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM tree t
  JOIN cond c
    ON c.graph_name = t.graph_name AND c.source_name = t.source_name
   AND c.source_line = t.source_line AND c.source_column = t.source_column
