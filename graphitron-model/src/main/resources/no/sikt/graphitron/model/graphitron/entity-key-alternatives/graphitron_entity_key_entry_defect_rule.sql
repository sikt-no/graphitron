-- A federation @key's refusals, the entity key stage's own, judged from how each key field binds at
-- its entity's table. An entity is resolved by a SELECT on its table, so a key needs a table-bound
-- object type (an interface is keyed on its implementations), selects at least one field, and each
-- field it selects binds a column of that table, the one exception being a key whose only field is
-- the node's own id, which binds the node id and is decoded. A key that is resolvable: false is
-- another subgraph's to resolve by: this one never looks a row up by it, so its fields need not bind,
-- and a type whose every key is so needs no table. A @key on a type whose
-- @table did not resolve is that defect's, and is not judged again here. Reported at the @key.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, 'KEY_TYPE_NOT_TABLE_BOUND' AS code,
       d.coordinate AS detail, 'entity-key-alternatives' AS stage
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
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, 'KEY_ON_INTERFACE' AS code, d.coordinate AS detail, 'entity-key-alternatives' AS stage
  FROM graphql_directive_application d
  JOIN graphitron_tabletype tt
    ON tt.graph_name = d.graph_name AND tt.type_name = d.coordinate AND tt.named_type_kind = 'INTERFACE'
 WHERE d.graph_name = ?1 AND (d.directive_name = 'key')
UNION ALL
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, 'KEY_SELECTS_NOTHING' AS code,
       d.coordinate AS detail, 'entity-key-alternatives' AS stage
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
       MIN(g.segment_name) AS detail, 'entity-key-alternatives' AS stage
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
       MIN(g.segment_name) AS detail, 'entity-key-alternatives' AS stage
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
-- minted, as the entity dispatch reads one, or as a node this subgraph serves by its id. The entity
-- dispatch and the node lookup, resolved apart, each select the type's projection without the
-- statement's connection, so the type is refused at its declaration, the type in the detail.
SELECT DISTINCT el.graph_name, el.source_name, el.source_line, el.source_column,
       'SESSION_PROJECTION_PATH_UNSUPPORTED' AS code, ts.type_name AS detail, 'entity-key-alternatives' AS stage
  FROM graphitron_tabletype_session ts
  JOIN graphql_ast_element_entry el ON el.graph_name = ts.graph_name AND el.coordinate = ts.type_name
 WHERE ts.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_node_served_by_id n
                WHERE n.graph_name = ts.graph_name AND n.type_name = ts.type_name)
    OR EXISTS (SELECT 1 FROM graphitron_directive_application_authored a
                 LEFT JOIN graphitron_ast_federation_key_entry ke
                   ON ke.graph_name = a.graph_name AND ke.source_name = a.source_name
                  AND ke.source_line = a.source_line AND ke.source_column = a.source_column
                WHERE a.graph_name = ts.graph_name AND a.coordinate = ts.type_name AND a.directive_name = 'key'
                  AND COALESCE(ke.resolvable, TRUE) = TRUE)
    OR EXISTS (SELECT 1 FROM graphitron_directive_application a
                 JOIN graphitron_minted_key mk
                   ON mk.graph_name = a.graph_name AND mk.type_name = a.coordinate AND mk.ordinal = a.ordinal
                WHERE a.graph_name = ts.graph_name AND a.coordinate = ts.type_name AND a.directive_name = 'key'
                  AND a.origin = 'MINTED' AND mk.resolvable))
