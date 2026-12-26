-- Which pair of a @construct's mapping fills each slot of the type it builds: a pair whose left-hand
-- side names a slot, as graphitron_element_slot spells it, of a field of the field's return type. Only
-- where the construct builds one object of a type bound to no table, CONSTRUCT_TARGET_INVALID refusing
-- the rest, and only a field that reads a slot: a column field, a foreign @nodeId, or a constructed
-- node's own id (graphitron_constructed_node_id), carrying no binding claim but its column, its foreign
-- id or that own id, and no @reference, @splitQuery, @externalField or producer
-- directive, read as written since the claims beside them are not all stated yet. Any other field is
-- CONSTRUCT_FIELD_UNSUPPORTED and has no slot the mapping could fill. A pair naming no such slot fills
-- nothing and is ARGMAPPING_PARAMETER_UNKNOWN; the right-hand side, whatever its context, is resolved
-- per occurrence by the binding rules.
SELECT p.graph_name, p.coordinate, s.coordinate AS element_coordinate, s.position,
       p.directive_name, p.ordinal, p.owner, p.target_kind, p.target_name
  FROM graphitron_argmapping_pair p
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.coordinate = p.coordinate
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT'
  JOIN graphitron_field tf
    ON tf.graph_name = t.graph_name AND tf.type_name = t.type_name
  JOIN graphitron_element_slot s
    ON s.graph_name = tf.graph_name AND s.coordinate = tf.coordinate AND s.spelling = p.target_name
 WHERE p.graph_name = ?1 AND (p.directive_name = 'construct' AND p.target_kind = 'NAME'
   AND f.list_depth = 0
   -- the @table as written, as CONSTRUCT_TARGET_INVALID reads it
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application tt
                    WHERE tt.graph_name = t.graph_name AND tt.coordinate = t.type_name
                      AND tt.directive_name = 'table')
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim c
                    WHERE c.graph_name = tf.graph_name AND c.coordinate = tf.coordinate
                      AND c.kind NOT IN ('COLUMN', 'FOREIGN_NODE_ID')
                      AND NOT EXISTS (SELECT 1 FROM graphitron_constructed_node_id ci
                                       WHERE ci.graph_name = c.graph_name AND ci.coordinate = c.coordinate))
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application d
                    WHERE d.graph_name = tf.graph_name AND d.coordinate = tf.coordinate
                      AND d.directive_name IN ('reference', 'splitQuery', 'externalField', 'service', 'routine', 'mutation')))
