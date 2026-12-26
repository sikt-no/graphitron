-- The binding-claims stage's defects of a @construct, judged at the definition it is written on.
-- A @construct builds one object, of a type bound to no table, from its parent's row: a list has no
-- one object to build, a @table type is read from its own table, and an interface, a union, a scalar
-- or an enum has no fields reading slots for the mapping to fill. Reported at the @construct, the
-- detail what the field returns.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'CONSTRUCT_TARGET_INVALID' AS code,
       CASE WHEN f.list_depth > 0 THEN 'a list of ' || f.named_type
            WHEN tt.coordinate IS NOT NULL THEN 'the @table type ' || f.named_type
            WHEN t.kind = 'INTERFACE' THEN 'the interface ' || f.named_type
            WHEN t.kind = 'UNION' THEN 'the union ' || f.named_type
            WHEN t.kind = 'ENUM' THEN 'the enum ' || f.named_type
            ELSE 'the scalar ' || f.named_type END AS detail,
       'binding-claims' AS stage
  FROM graphitron_directive_application_authored da
  JOIN graphitron_field f
    ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  LEFT JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type
  -- the @table as written, so a table the catalog lacks makes the type no less a @table type
  LEFT JOIN graphitron_directive_application tt
    ON tt.graph_name = f.graph_name AND tt.coordinate = f.named_type
   AND tt.directive_name = 'table' AND tt.ordinal = 0
 WHERE da.graph_name = ?1 AND (da.directive_name = 'construct' AND da.source_line IS NOT NULL
   AND (f.list_depth > 0 OR tt.coordinate IS NOT NULL OR t.kind IS NULL OR t.kind <> 'OBJECT'))
UNION ALL
-- A left-hand name of a @construct's mapping that names no slot of the type it builds, as
-- graphitron_construct_slot pairs them: the value it binds reaches nothing. Judged where the construct
-- builds one object of a type bound to no table, the target's own defect covering the rest. At the
-- mapping, once per mapping, the detail the first such name.
SELECT p.graph_name, p.source_name, p.source_line, p.source_column,
       'ARGMAPPING_PARAMETER_UNKNOWN', MIN(p.target_name), 'binding-claims'
  FROM graphitron_argmapping_pair p
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.coordinate = p.coordinate
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT'
 WHERE p.graph_name = ?1 AND (p.directive_name = 'construct' AND p.target_kind = 'NAME'
   AND f.list_depth = 0
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application tt
                    WHERE tt.graph_name = t.graph_name AND tt.coordinate = t.type_name
                      AND tt.directive_name = 'table')
   AND NOT EXISTS (SELECT 1 FROM graphitron_construct_slot cs
                    WHERE cs.graph_name = p.graph_name AND cs.coordinate = p.coordinate
                      AND cs.directive_name = p.directive_name AND cs.ordinal = p.ordinal
                      AND cs.owner = p.owner AND cs.target_kind = p.target_kind
                      AND cs.target_name = p.target_name))
 GROUP BY p.graph_name, p.source_name, p.source_line, p.source_column
UNION ALL
-- A slot of the type a @construct builds that no pair of its mapping fills: the mapping closes the
-- scope, so nothing fills it from a parent column of its name. Only a field reading a slot, as
-- graphitron_construct_slot pairs them. At the @construct, where the author fixes it, once per
-- construct, the detail the first such slot.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'PARAMETER_UNFILLED', MIN(s.spelling), 'binding-claims'
  FROM graphitron_directive_application_authored da
  JOIN graphitron_field f
    ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT'
  JOIN graphitron_field tf
    ON tf.graph_name = t.graph_name AND tf.type_name = t.type_name
  JOIN graphitron_element_slot s
    ON s.graph_name = tf.graph_name AND s.coordinate = tf.coordinate
 WHERE da.graph_name = ?1 AND (da.directive_name = 'construct' AND da.source_line IS NOT NULL
   AND f.list_depth = 0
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
                      AND d.directive_name IN ('reference', 'splitQuery', 'externalField', 'service', 'routine', 'mutation'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_construct_slot cs
                    WHERE cs.graph_name = s.graph_name AND cs.coordinate = f.coordinate
                      AND cs.element_coordinate = s.coordinate AND cs.position = s.position))
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
-- A field of the type a @construct builds that reads no slot the mapping could fill: one reading no
-- column, an inner nesting field or another object among them; one carrying a claim other than its
-- column or a foreign @nodeId's, a local @nodeId among them unless it is the own id of a node the
-- construct builds (graphitron_constructed_node_id), which reads the node's key slots, and whose node
-- naming none is NODE_CONSTRUCTED_KEY_MISSING at its @node instead; or one carrying @reference,
-- @splitQuery, @externalField, @service, @routine or @mutation. Not generated yet. At the @construct,
-- once per construct, the detail the first such field.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'CONSTRUCT_FIELD_UNSUPPORTED', MIN(tf.coordinate), 'binding-claims'
  FROM graphitron_directive_application_authored da
  JOIN graphitron_field f
    ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT'
  JOIN graphitron_field tf
    ON tf.graph_name = t.graph_name AND tf.type_name = t.type_name
 WHERE da.graph_name = ?1 AND (da.directive_name = 'construct' AND da.source_line IS NOT NULL
   AND f.list_depth = 0
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application tt
                    WHERE tt.graph_name = t.graph_name AND tt.coordinate = t.type_name
                      AND tt.directive_name = 'table')
   AND ((NOT EXISTS (SELECT 1 FROM graphitron_element_slot s
                      WHERE s.graph_name = tf.graph_name AND s.coordinate = tf.coordinate)
         AND NOT EXISTS (SELECT 1 FROM graphitron_constructed_node_id ki
                          WHERE ki.graph_name = tf.graph_name AND ki.coordinate = tf.coordinate))
        OR EXISTS (SELECT 1 FROM graphitron_binding_claim c
                    WHERE c.graph_name = tf.graph_name AND c.coordinate = tf.coordinate
                      AND c.kind NOT IN ('COLUMN', 'FOREIGN_NODE_ID')
                      AND NOT EXISTS (SELECT 1 FROM graphitron_constructed_node_id ci
                                       WHERE ci.graph_name = c.graph_name AND ci.coordinate = c.coordinate))
        OR EXISTS (SELECT 1 FROM graphitron_directive_application d
                    WHERE d.graph_name = tf.graph_name AND d.coordinate = tf.coordinate
                      AND d.directive_name IN ('reference', 'splitQuery', 'externalField', 'service', 'routine', 'mutation'))))
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
-- A text filling a slot of the type a @construct builds that a field other than a plain String one
-- reads, as graphitron_construct_slot pairs them: a text is a String, and a foreign @nodeId or a field
-- of another type reads its slot as something else. At the mapping, once per mapping, the detail the
-- first such slot and the field reading it.
SELECT p.graph_name, p.source_name, p.source_line, p.source_column,
       'ARGMAPPING_SOURCE_MISFIT',
       MIN(p.target_name || ': a text fills only a String field, and ' || tf.coordinate || ' is ' || tf.type_sdl),
       'binding-claims'
  FROM graphitron_construct_slot cs
  JOIN graphitron_argmapping_pair p
    ON p.graph_name = cs.graph_name AND p.coordinate = cs.coordinate
   AND p.directive_name = cs.directive_name AND p.ordinal = cs.ordinal AND p.owner = cs.owner
   AND p.target_kind = cs.target_kind AND p.target_name = cs.target_name
  JOIN graphitron_field tf
    ON tf.graph_name = cs.graph_name AND tf.coordinate = cs.element_coordinate
 WHERE cs.graph_name = ?1 AND (p.context = 'LITERAL'
   AND (tf.named_type <> 'String' OR tf.list_depth > 0
        OR EXISTS (SELECT 1 FROM graphitron_binding_claim c
                    WHERE c.graph_name = tf.graph_name AND c.coordinate = tf.coordinate
                      AND c.kind = 'FOREIGN_NODE_ID')))
 GROUP BY p.graph_name, p.source_name, p.source_line, p.source_column
