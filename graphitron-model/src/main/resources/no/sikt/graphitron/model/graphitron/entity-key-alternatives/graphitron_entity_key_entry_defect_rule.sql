-- A federation @key's refusals, the entity key stage's own, judged from how each key field binds at
-- its entity's table. An entity is resolved by a SELECT on its table, so a key needs a table-bound
-- object type (an interface is keyed on its implementations), selects at least one field, and each
-- field it selects binds a column of that table, the one exception being a key whose only field is
-- the node's own id, which binds the node id and is decoded. A key that is resolvable: false is
-- another subgraph's to resolve by: this one never looks a row up by it, so its fields need not bind,
-- and a type whose every key is so needs no table. A @key on a type whose
-- @table did not resolve is that defect's, and is not judged again here. Reported at the @key. And
-- an @accept's refusals that read which key its vouchers decode to and how its vouched-for fields bind,
-- both decided here, reported at the @accept: the shape of what it vouches for against the graph's
-- other accepting types, and a connection below the accepting type.
-- The types an accepting type's subtree reads on the vouched connection, the accepting type first:
-- every field below it reads on the key the entity row hands down, whether the statement projects it
-- or it has a fetcher of its own, a connection excepted, so a step is a field into an object, interface
-- or union type that is no connection, or a union or interface to a type it admits. The edges are
-- deduplicated first, so two fields between one pair of types are one step, and UNION ALL with a path
-- guard, as graphitron_argument_reachable_input walks, stops a type that reaches itself rather than
-- deduplicating after the fact.
WITH RECURSIVE accept_reach (graph_name, accept_type, type_name, path) AS (
  SELECT DISTINCT d.graph_name, i.type_name, i.type_name, '/' || i.type_name || '/'
    FROM graphql_directive_application d
    JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
   WHERE d.graph_name = ?1 AND (d.directive_name = 'accept')
  UNION ALL
  SELECT r.graph_name, r.accept_type, e.target_type_name, r.path || e.target_type_name || '/'
    FROM accept_reach r
    JOIN (SELECT DISTINCT ft.graph_name, ft.type_name, ft.target_type_name
            FROM graphitron_field_target ft
            JOIN graphitron_type t
              ON t.graph_name = ft.graph_name AND t.type_name = ft.target_type_name
             AND t.kind IN ('OBJECT', 'INTERFACE', 'UNION')
           WHERE ft.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_connection_carrier cc
                              WHERE cc.graph_name = ft.graph_name AND cc.type_name = ft.type_name
                                AND cc.field_name = ft.field_name)
             AND NOT EXISTS (SELECT 1 FROM graphitron_connection c
                              WHERE c.graph_name = ft.graph_name AND c.type_name = ft.target_type_name)
          UNION
          SELECT m.graph_name, m.container_name, m.member_type_name
            FROM graphitron_type_member m WHERE m.graph_name = ?1) e
      ON e.graph_name = r.graph_name AND e.type_name = r.type_name
   WHERE r.graph_name = ?1 AND (POSITION('/' || e.target_type_name || '/' IN r.path) = 0)
),
-- What each @accept vouches for, one row per vouched-for field: its name and the Java type of the
-- column it reads at its type's table, null where it reads none (refused on its own above).
accept_shape (graph_name, source_name, source_line, source_column, type_name, field_name, binding_type) AS (
  SELECT c.graph_name, c.source_name, c.source_line, c.source_column, c.type_name, c.field_name,
         col.binding_type
    FROM graphitron_accept_vouched_for c
    JOIN graphitron_field f
      ON f.graph_name = c.graph_name AND f.type_name = c.type_name AND f.field_name = c.field_name
    JOIN graphitron_tabletype tt ON tt.graph_name = c.graph_name AND tt.type_name = c.type_name
    LEFT JOIN graphitron_occurrence_column oc
      ON oc.graph_name = f.graph_name AND oc.coordinate = f.coordinate
     AND oc.bound = tt.table_schema || '.' || tt.table_name
    LEFT JOIN sql_column col
      ON col.source_name = oc.table_source_name AND col.table_schema = oc.table_schema
     AND col.table_name = oc.table_name AND col.column_name = oc.column_name
 WHERE c.graph_name = ?1
),
-- The accepting type whose shape the graph's other accepting types are held to: the first by name.
first_accept (graph_name, type_name) AS (
  SELECT graph_name, MIN(type_name) FROM graphitron_accept_vouched_for
 WHERE graphitron_accept_vouched_for.graph_name = ?1
 GROUP BY graph_name
)
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, 'KEY_TYPE_NOT_TABLE_BOUND' AS code,
       d.coordinate AS detail, 'entity-key-alternatives' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphql_directive_application d
  JOIN graphitron_type t
    ON t.graph_name = d.graph_name AND t.type_name = d.coordinate AND t.kind = 'OBJECT'
  JOIN graphitron_ast_federation_key_entry k
    ON k.graph_name = d.graph_name AND k.source_name = d.source_name
   AND k.source_line = d.source_line AND k.source_column = d.source_column
 WHERE d.graph_name = ?1 AND (d.directive_name = 'key' AND COALESCE(k.resolvable, TRUE) = TRUE
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application b
                    WHERE b.graph_name = d.graph_name AND b.coordinate = d.coordinate
                      AND b.directive_name = 'table'))
UNION ALL
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, 'KEY_ON_INTERFACE' AS code, d.coordinate AS detail, 'entity-key-alternatives' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphql_directive_application d
  JOIN graphitron_tabletype tt
    ON tt.graph_name = d.graph_name AND tt.type_name = d.coordinate AND tt.named_type_kind = 'INTERFACE'
 WHERE d.graph_name = ?1 AND (d.directive_name = 'key')
UNION ALL
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, 'KEY_SELECTS_NOTHING' AS code,
       d.coordinate AS detail, 'entity-key-alternatives' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphql_directive_application d
  JOIN graphitron_tabletype tt
    ON tt.graph_name = d.graph_name AND tt.type_name = d.coordinate AND tt.named_type_kind = 'OBJECT'
  JOIN graphitron_ast_federation_key_entry k
    ON k.graph_name = d.graph_name AND k.source_name = d.source_name
   AND k.source_line = d.source_line AND k.source_column = d.source_column
 WHERE d.graph_name = ?1 AND (d.directive_name = 'key'
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_federation_key_selection_entry p
                    WHERE p.graph_name = k.graph_name AND p.source_name = k.source_name
                      AND p.source_line = k.source_line AND p.source_column = k.source_column
                      AND p.position = 0))
UNION ALL
-- One row per @key, on any type whatever it is bound to, a selection of which names a field the type
-- does not declare: the fields a key selects are fields of its type. The detail is the first such
-- name as written.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, 'KEY_FIELD_MISSING' AS code,
       MIN(g.segment_name) AS detail, 'entity-key-alternatives' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphql_directive_application d
  JOIN graphitron_ast_federation_key_selection_entry p
    ON p.graph_name = d.graph_name AND p.source_name = d.source_name
   AND p.source_line = d.source_line AND p.source_column = d.source_column
  JOIN graphitron_ast_federation_key_segment_entry g
    ON g.graph_name = p.graph_name AND g.source_name = p.source_name
   AND g.source_line = p.source_line AND g.source_column = p.source_column
   AND g.position = p.position AND g.segment_position = 0
 WHERE d.graph_name = ?1 AND (d.directive_name = 'key'
   AND NOT EXISTS (SELECT 1 FROM graphitron_field f
                    WHERE f.graph_name = d.graph_name AND f.type_name = d.coordinate
                      AND f.field_name = g.segment_name))
 GROUP BY d.graph_name, d.source_name, d.source_line, d.source_column
UNION ALL
-- One row per resolvable key with a selection of a declared field that binds nothing at the
-- entity's table, which graphitron_key_field_binding states: a nested selection, or a field binding
-- anything but a column there, the node's own id alone excepted. A key graphitron_entity_key states
-- this subgraph does not resolve by is exempt, nothing being matched against the table for it. A name
-- the type does not declare is KEY_FIELD_MISSING above. The detail is the selection's first segment,
-- the name the author wrote.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, 'KEY_FIELD_NOT_A_COLUMN' AS code,
       MIN(g.segment_name) AS detail, 'entity-key-alternatives' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphql_directive_application d
  JOIN graphitron_entity_key ek
    ON ek.graph_name = d.graph_name AND ek.type_name = d.coordinate
   AND ek.directive_name = d.directive_name AND ek.ordinal = d.ordinal
   AND ek.resolvable = TRUE AND ek.binds_in_full = FALSE
  JOIN graphitron_ast_federation_key_selection_entry p
    ON p.graph_name = d.graph_name AND p.source_name = d.source_name
   AND p.source_line = d.source_line AND p.source_column = d.source_column
  JOIN graphitron_ast_federation_key_segment_entry g
    ON g.graph_name = p.graph_name AND g.source_name = p.source_name
   AND g.source_line = p.source_line AND g.source_column = p.source_column
   AND g.position = p.position AND g.segment_position = 0
 WHERE d.graph_name = ?1 AND (d.directive_name = 'key'
   AND NOT EXISTS (SELECT 1 FROM graphitron_key_field_binding k
                    WHERE k.graph_name = d.graph_name AND k.type_name = d.coordinate
                      AND k.directive_name = d.directive_name AND k.ordinal = d.ordinal
                      AND k.position = p.position)
   AND EXISTS (SELECT 1 FROM graphitron_field f
                WHERE f.graph_name = d.graph_name AND f.type_name = d.coordinate
                  AND f.field_name = g.segment_name))
 GROUP BY d.graph_name, d.source_name, d.source_line, d.source_column
UNION ALL
-- A type whose projection reads the session, resolved as an entity: by a resolvable @key, authored or
-- minted, as the entity dispatch reads one, or as a node this subgraph serves by its id. The dispatch,
-- which Query.node and _entities both read through, selects the type's projection without the
-- statement's connection, so the type is refused at its declaration, the type in the detail.
SELECT DISTINCT el.graph_name, el.source_name, el.source_line, el.source_column,
       'SESSION_PROJECTION_PATH_UNSUPPORTED' AS code, ts.type_name AS detail, 'entity-key-alternatives' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_tabletype_session ts
  JOIN graphql_ast_element_entry el ON el.graph_name = ts.graph_name AND el.coordinate = ts.type_name
 WHERE ts.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_node_served_by_id n
                WHERE n.graph_name = ts.graph_name AND n.type_name = ts.type_name)
    OR EXISTS (SELECT 1 FROM graphitron_directive_application a
                 LEFT JOIN graphitron_ast_federation_key_entry ke
                   ON ke.graph_name = a.graph_name AND ke.source_name = a.source_name
                  AND ke.source_line = a.source_line AND ke.source_column = a.source_column
                 LEFT JOIN graphitron_minted_key mk
                   ON mk.graph_name = a.graph_name AND mk.type_name = a.coordinate AND mk.ordinal = a.ordinal
                  AND a.origin = 'MINTED'
                WHERE a.graph_name = ts.graph_name AND a.coordinate = ts.type_name AND a.directive_name = 'key'
                  AND COALESCE(ke.resolvable, mk.resolvable, TRUE) = TRUE))
