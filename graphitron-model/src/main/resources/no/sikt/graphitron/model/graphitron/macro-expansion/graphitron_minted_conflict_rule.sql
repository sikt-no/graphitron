-- A coordinate the arms state more than one way. At a type, the arms that coin it: two carriers
-- coining one name through one arm agree, and one carrier coining it through two arms does not,
-- whatever the docstrings say. At a field or an argument, its distinct payloads. Aggregates over
-- each candidate relation, no window, so a stage's graph filter reaches the grouping key.
SELECT graph_name, coordinate, 'NAMED_TYPE' AS element_kind, CAST(COUNT(*) AS INT) AS variants,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM (SELECT DISTINCT graph_name, coordinate, arm FROM graphitron_type_minted_candidate) r
 WHERE graph_name = ?1
 GROUP BY graph_name, coordinate
HAVING COUNT(*) > 1
 UNION ALL
SELECT graph_name, coordinate, 'FIELD', CAST(COUNT(*) AS INT),
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM (SELECT DISTINCT graph_name, coordinate, ordinal, type_sdl, named_type, non_null,
               list_depth, item_non_null, description, rewrite
          FROM graphitron_field_minted_candidate) r
 WHERE graph_name = ?1
 GROUP BY graph_name, coordinate
HAVING COUNT(*) > 1
 UNION ALL
SELECT graph_name, coordinate, 'FIELD_ARGUMENT', CAST(COUNT(*) AS INT),
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM (SELECT DISTINCT graph_name, coordinate, ordinal, type_sdl, named_type, non_null,
               list_depth, item_non_null, default_value_sdl
          FROM graphitron_argument_minted_candidate) r
 WHERE graph_name = ?1
 GROUP BY graph_name, coordinate
HAVING COUNT(*) > 1
