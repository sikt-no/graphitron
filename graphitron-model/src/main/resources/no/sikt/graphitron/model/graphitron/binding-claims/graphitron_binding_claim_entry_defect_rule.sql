-- The binding-claims stage's own defects: a @nodeId or a node's id the claims just written judge, at
-- the position written, and a @field(name:) written beside a @nodeId where it has no meaning.
-- A bare @nodeId on an object type's field with no @reference, where the object type is no node:
-- the id inherits its node from the type it is declared on, and there is none. A type carrying
-- @node that did not resolve to one is no such type, its own defects saying why. Reported at the
-- @nodeId, where the author either writes typeName: or makes the type a node.
SELECT cl.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_CONTAINING_TYPE_NOT_NODE' AS code, f.type_name AS detail, 'binding-claims' AS stage
  FROM graphitron_binding_claim cl
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate
   AND da.directive_name = 'nodeId'
  JOIN graphitron_field f
    ON f.graph_name = cl.graph_name AND f.coordinate = cl.coordinate
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.type_name AND t.kind = 'OBJECT'
 WHERE cl.graph_name = ?1 AND (cl.kind = 'NODE_ID' AND cl.named IS NULL AND da.source_line IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_node n
                    WHERE n.graph_name = f.graph_name AND n.type_name = f.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application nd
                    WHERE nd.graph_name = f.graph_name AND nd.coordinate = f.type_name
                      AND nd.directive_name = 'node')
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application_authored r
                    WHERE r.graph_name = cl.graph_name AND r.coordinate = cl.coordinate
                      AND r.directive_name = 'reference'))
UNION ALL
-- A typeName: naming a type that is neither a node nor an interface or union, which the decode of
-- a polymorphic id reads per member: there is no key to encode or decode. A type carrying @node
-- that did not resolve is left to its own defects, and a stub left undeclared to the arm below.
-- Reported at the @nodeId, the detail the name as written.
SELECT cl.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_TYPE_NAME_NOT_NODE' AS code, cl.named AS detail, 'binding-claims' AS stage
  FROM graphitron_binding_claim cl
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate
   AND da.directive_name = 'nodeId'
 WHERE cl.graph_name = ?1 AND (cl.kind = 'NODE_ID' AND cl.named IS NOT NULL AND da.source_line IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_node n
                    WHERE n.graph_name = cl.graph_name AND n.type_name = cl.named)
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application nd
                    WHERE nd.graph_name = cl.graph_name AND nd.coordinate = cl.named
                      AND nd.directive_name = 'node')
   AND NOT EXISTS (SELECT 1 FROM graphitron_type c
                    WHERE c.graph_name = cl.graph_name AND c.type_name = cl.named
                      AND c.kind IN ('INTERFACE', 'UNION'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype b
                     JOIN sql_node_metadata m
                       ON m.source_name = b.table_source_name AND m.table_schema = b.table_schema
                      AND m.table_name = b.table_name
                    WHERE b.graph_name = cl.graph_name AND b.type_name = cl.named))
UNION ALL
-- The same name on a @table type over a table whose class publishes node metadata: another
-- subgraph's entity, which a @node(resolvable: false) makes a node for its id. Reported at the
-- @nodeId, the detail the name as written.
SELECT cl.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_TYPE_NAME_UNDECLARED_STUB' AS code, cl.named AS detail, 'binding-claims' AS stage
  FROM graphitron_binding_claim cl
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate
   AND da.directive_name = 'nodeId'
  JOIN graphitron_tabletype b ON b.graph_name = cl.graph_name AND b.type_name = cl.named
 WHERE cl.graph_name = ?1 AND (cl.kind = 'NODE_ID' AND cl.named IS NOT NULL AND da.source_line IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_node n
                    WHERE n.graph_name = cl.graph_name AND n.type_name = cl.named)
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application nd
                    WHERE nd.graph_name = cl.graph_name AND nd.coordinate = cl.named
                      AND nd.directive_name = 'node')
   AND EXISTS (SELECT 1 FROM sql_node_metadata m
                WHERE m.source_name = b.table_source_name AND m.table_schema = b.table_schema
                  AND m.table_name = b.table_name))
UNION ALL
-- A typeName: on a node type's own id: ID, which is that node's identity by construction, so the
-- argument names what the type already answers. Reported at the @nodeId.
SELECT cl.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_TYPE_NAME_ON_OWN_ID' AS code, f.type_name AS detail, 'binding-claims' AS stage
  FROM graphitron_binding_claim cl
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate
   AND da.directive_name = 'nodeId'
  JOIN graphitron_field f
    ON f.graph_name = cl.graph_name AND f.coordinate = cl.coordinate
 WHERE cl.graph_name = ?1 AND (cl.kind = 'NODE_ID' AND cl.named IS NOT NULL AND da.source_line IS NOT NULL
   AND f.field_name = 'id' AND f.named_type = 'ID' AND NOT f.is_list
   AND (EXISTS (SELECT 1 FROM graphitron_node n
                 WHERE n.graph_name = f.graph_name AND n.type_name = f.type_name)
        OR EXISTS (SELECT 1 FROM graphitron_directive_application nd
                    WHERE nd.graph_name = f.graph_name AND nd.coordinate = f.type_name
                      AND nd.directive_name = 'node')))
UNION ALL
-- A node type's own id: ID with neither @nodeId nor @field, over a table with a column of that name:
-- the encoded id and the raw column are different values and the SDL has not said which is meant.
-- Reported at the field, the detail the column.
SELECT f.graph_name, f.source_name, f.source_line, f.source_column,
       'NODE_ID_SHADOWS_COLUMN' AS code, MIN(c.column_name) AS detail, 'binding-claims' AS stage
  FROM graphql_field f
  JOIN graphitron_node n
    ON n.graph_name = f.graph_name AND n.type_name = f.type_name
  JOIN graphitron_tabletype bt
    ON bt.graph_name = n.graph_name AND bt.type_name = n.type_name
  JOIN sql_column c
    ON c.source_name = bt.table_source_name AND c.table_schema = bt.table_schema
   AND c.table_name = bt.table_name
   AND (c.column_name_upper = 'ID' OR c.jooq_name_upper = 'ID')
 WHERE f.graph_name = ?1 AND (f.field_name = 'id' AND f.named_type = 'ID' AND f.source_line IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = f.graph_name
                      AND x.coordinate = f.type_name || '.' || f.field_name
                      AND x.kind IN ('NODE_ID', 'FOREIGN_NODE_ID', 'COLUMN')))
 GROUP BY f.graph_name, f.source_name, f.source_line, f.source_column
UNION ALL
-- A @field(name:) beside a @nodeId on an argument or an input field, at the @field: the id decodes
-- into its node's whole key, every key taken as composite, so one column named beside it adds
-- nothing, and a foreign key to land on is chosen with @reference. The detail is the name written.
SELECT cl.graph_name, fa.source_name, fa.source_line, fa.source_column,
       'NODE_ID_WITH_FIELD_NAME' AS code, b.name_ref AS detail, 'binding-claims' AS stage
  FROM graphitron_binding_claim cl
  JOIN graphitron_element e
    ON e.graph_name = cl.graph_name AND e.coordinate = cl.coordinate
   AND e.element_kind IN ('INPUT_FIELD', 'FIELD_ARGUMENT')
  JOIN graphitron_directive_application_authored fa
    ON fa.graph_name = cl.graph_name AND fa.coordinate = cl.coordinate
   AND fa.directive_name = 'field'
  LEFT JOIN graphitron_ast_binding_entry b
    ON b.graph_name = fa.graph_name AND b.source_name = fa.source_name
   AND b.source_line = fa.source_line AND b.source_column = fa.source_column
 WHERE cl.graph_name = ?1 AND (cl.kind IN ('NODE_ID', 'FOREIGN_NODE_ID') AND fa.source_line IS NOT NULL)
UNION ALL
-- A @nodeId on a slot whose type is not ID: every encode and decode is an ID's, so the directive
-- would bind the wire value undecoded. Reported at the @nodeId, the detail the type written.
SELECT cl.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_NOT_ID_TYPE' AS code, COALESCE(f.named_type, a.named_type) AS detail, 'binding-claims' AS stage
  FROM graphitron_binding_claim cl
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate
   AND da.directive_name = 'nodeId'
  LEFT JOIN graphitron_field f
    ON f.graph_name = cl.graph_name AND f.coordinate = cl.coordinate
  LEFT JOIN graphitron_argument a
    ON a.graph_name = cl.graph_name AND a.coordinate = cl.coordinate
 WHERE cl.graph_name = ?1 AND (cl.kind IN ('NODE_ID', 'FOREIGN_NODE_ID') AND da.source_line IS NOT NULL
   AND COALESCE(f.named_type, a.named_type) <> 'ID')
UNION ALL
-- An @error type's field carrying @nodeId(typeName:), at the field, which ERROR_FIELD_UNREADABLE's
-- code-references arm leaves here: the field encodes what its getter yields into the id, so the
-- getter has to yield the node's one key column, and the key columns are known from node-key-columns
-- on. Judged against each handler's source class, the getter named as that arm names it. Refused
-- where the type named is several node types or a node whose key has more than one column, the field
-- reading one value, and otherwise where no get or is getter returns the key column's class, or the
-- primitive of a boxed one: an accessor already yielding the encoded id, a String, is the case this
-- is for. A node whose key resolves to no column and a name that is no node draw their own defects
-- and are not judged here. One row per field, its handlers' details being several and the position
-- one; the detail names the class, the getter and what it returns, and the key column expected.
SELECT r.graph_name, r.source_name, r.source_line, r.source_column,
       'ERROR_FIELD_UNREADABLE' AS code, MIN(r.detail) AS detail, 'binding-claims' AS stage
  FROM (SELECT cl.graph_name, el.source_name, el.source_line, el.source_column,
               CASE WHEN k.key_columns IS NULL
                      THEN hs.class_name || ': ' || cl.named
                           || ' is the id of several node types, each keyed on its own columns, and the field reads one value'
                    WHEN k.key_columns > 1
                      THEN hs.class_name || ': the key of ' || cl.named || ' has ' || k.key_columns
                           || ' columns, and the field reads one value'
                    ELSE COALESCE(
                           (SELECT MIN(hs.class_name || '.' || s.method_name || '() returns '
                                       || COALESCE(s.erased_class, s.slot_type))
                              FROM code_read_slot s
                             WHERE hs.kind = 'CLASS' AND s.source_name = hs.class_source_name
                               AND s.class_name = hs.class_name
                               AND s.method_name IN ('get' || UPPER(SUBSTRING(f.bound_name, 1, 1)) || SUBSTRING(f.bound_name, 2),
                                                     'is' || UPPER(SUBSTRING(f.bound_name, 1, 1)) || SUBSTRING(f.bound_name, 2))),
                           (SELECT MIN(hs.class_name || '.' || c.method_name || '() returns ' || c.erased_class)
                              FROM code_contract_slot c
                             WHERE hs.kind = 'CONTRACT' AND c.class_name = hs.class_name
                               AND c.method_name IN ('get' || UPPER(SUBSTRING(f.bound_name, 1, 1)) || SUBSTRING(f.bound_name, 2),
                                                     'is' || UPPER(SUBSTRING(f.bound_name, 1, 1)) || SUBSTRING(f.bound_name, 2))),
                           hs.class_name || ' has no ' || 'get' || UPPER(SUBSTRING(f.bound_name, 1, 1)) || SUBSTRING(f.bound_name, 2) || '() or '
                             || 'is' || UPPER(SUBSTRING(f.bound_name, 1, 1)) || SUBSTRING(f.bound_name, 2) || '()')
                         || ', and key column ' || k.column_name || ' of ' || cl.named || ' is '
                         || k.binding_type
               END AS detail
          FROM graphitron_binding_claim cl
          JOIN graphitron_field f
            ON f.graph_name = cl.graph_name AND f.coordinate = cl.coordinate
           AND f.field_name NOT IN ('path', 'message')
          JOIN graphql_directive_application ea
            ON ea.graph_name = f.graph_name AND ea.coordinate = f.type_name AND ea.directive_name = 'error'
          JOIN graphitron_ast_error_handler_entry h
            ON h.graph_name = ea.graph_name AND h.source_name = ea.source_name
           AND h.application_line = ea.source_line AND h.application_column = ea.source_column
          JOIN graphitron_error_handler_source hs
            ON hs.graph_name = h.graph_name AND hs.source_name = h.source_name
           AND hs.source_line = h.source_line AND hs.source_column = h.source_column
          JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
          -- The named node's key: how many columns, and the one column's class where there is one.
          LEFT JOIN (SELECT kc.graph_name, kc.type_name, COUNT(*) AS key_columns,
                            MIN(kc.column_name) AS column_name, MIN(c.binding_type) AS binding_type
                       FROM graphitron_node_keycolumn kc
                       JOIN sql_column c
                         ON c.source_name = kc.table_source_name AND c.table_schema = kc.table_schema
                        AND c.table_name = kc.table_name AND c.column_name = kc.column_name
                      WHERE kc.graph_name = ?1
                      GROUP BY kc.graph_name, kc.type_name) k
            ON k.graph_name = cl.graph_name AND k.type_name = cl.named
         WHERE cl.graph_name = ?1 AND cl.kind = 'NODE_ID' AND cl.named IS NOT NULL
           AND ((k.key_columns IS NULL
                 AND EXISTS (SELECT 1 FROM graphitron_binding_claim_container bc
                              WHERE bc.graph_name = cl.graph_name AND bc.coordinate = cl.coordinate
                                AND bc.kind = cl.kind AND bc.claimer = cl.claimer))
                OR k.key_columns > 1
                OR (k.key_columns = 1
                    AND NOT EXISTS (SELECT 1 FROM code_read_slot s
                                     WHERE hs.kind = 'CLASS' AND s.source_name = hs.class_source_name
                                       AND s.class_name = hs.class_name
                                       AND s.method_name IN ('get' || UPPER(SUBSTRING(f.bound_name, 1, 1)) || SUBSTRING(f.bound_name, 2),
                                                     'is' || UPPER(SUBSTRING(f.bound_name, 1, 1)) || SUBSTRING(f.bound_name, 2))
                                       AND (COALESCE(s.erased_class, s.slot_type) = k.binding_type
                                            OR EXISTS (SELECT 1 FROM (VALUES ('boolean', 'java.lang.Boolean'), ('byte', 'java.lang.Byte'),
                                                         ('char', 'java.lang.Character'), ('short', 'java.lang.Short'),
                                                         ('int', 'java.lang.Integer'), ('long', 'java.lang.Long'),
                                                         ('float', 'java.lang.Float'), ('double', 'java.lang.Double'))
                                          b (prim, boxed)
                                    WHERE b.boxed = k.binding_type AND b.prim = COALESCE(s.erased_class, s.slot_type))))
                    AND NOT EXISTS (SELECT 1 FROM code_contract_slot c
                                     WHERE hs.kind = 'CONTRACT' AND c.class_name = hs.class_name
                                       AND c.method_name IN ('get' || UPPER(SUBSTRING(f.bound_name, 1, 1)) || SUBSTRING(f.bound_name, 2),
                                                     'is' || UPPER(SUBSTRING(f.bound_name, 1, 1)) || SUBSTRING(f.bound_name, 2))
                                       AND (c.erased_class = k.binding_type
                                            OR EXISTS (SELECT 1 FROM (VALUES ('boolean', 'java.lang.Boolean'), ('byte', 'java.lang.Byte'),
                                                         ('char', 'java.lang.Character'), ('short', 'java.lang.Short'),
                                                         ('int', 'java.lang.Integer'), ('long', 'java.lang.Long'),
                                                         ('float', 'java.lang.Float'), ('double', 'java.lang.Double'))
                                          b (prim, boxed)
                                    WHERE b.boxed = k.binding_type AND b.prim = c.erased_class)))))) r
 WHERE r.graph_name = ?1
 GROUP BY r.graph_name, r.source_name, r.source_line, r.source_column
