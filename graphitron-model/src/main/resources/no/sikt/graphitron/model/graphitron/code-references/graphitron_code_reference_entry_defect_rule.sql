-- The arms are bracketed as a balanced tree, which nests them about log2 n deep: H2 keeps a parsed
-- copy of a union at every level of its nesting.
(
SELECT r.graph_name, r.source_name, r.source_line, r.source_column, 'CODE_REFERENCE_METHOD_UNFIT' AS code,
       CASE WHEN NOT m.is_static THEN 'not static'
            WHEN m.result_erased_class IS NULL OR m.result_erased_class <> 'org.jooq.Field'
              THEN 'returns ' || COALESCE(m.result_erased_class, m.result_type)
            WHEN m.result_type = 'org.jooq.Field' THEN 'returns a raw Field'
            WHEN (SELECT COUNT(*) FROM code_method_parameter p
                   WHERE p.source_name = m.source_name AND p.class_name = m.class_name
                     AND p.method_name = m.method_name AND p.descriptor = m.descriptor) <> 1
              THEN 'takes ' || CAST((SELECT COUNT(*) FROM code_method_parameter p
                                      WHERE p.source_name = m.source_name AND p.class_name = m.class_name
                                        AND p.method_name = m.method_name
                                        AND p.descriptor = m.descriptor) AS VARCHAR) || ' parameters'
            ELSE 'takes no table' END AS detail,
       'code-references' AS stage
  FROM graphitron_code_reference r
  JOIN graphitron_code_reference_resolution rs
    ON rs.graph_name = r.graph_name AND rs.coordinate = r.coordinate
   AND rs.directive_name = r.directive_name AND rs.ordinal = r.ordinal AND rs.owner = r.owner
  JOIN code_method m
    ON m.source_name = rs.source_name AND m.class_name = rs.class_name
   AND m.method_name = rs.method_name AND m.descriptor = rs.descriptor
 WHERE r.graph_name = ?1 AND (r.directive_name = 'externalField' AND r.kind = 'ROOT'
   AND NOT EXISTS (SELECT 1 FROM code_external_field_method x
                    WHERE x.source_name = m.source_name AND x.class_name = m.class_name
                      AND x.method_name = m.method_name AND x.descriptor = m.descriptor))
UNION ALL
-- A @condition naming methods the generated condition cannot call, at the reference: the call is
-- ClassName.method(table, ...), so the method must be static and take a jOOQ table. Judged over the
-- reference's overloads, the public methods of the name: a set none of which is static, or none of
-- which takes a table, where a table is a parameter of either table role. A set disagreeing on either
-- is CONDITION_OVERLOAD_SHAPE_DISAGREES. A condition a path element names is judged per step, by
-- CONDITION_NO_OVERLOAD_FOR_PAIR.
SELECT r.graph_name, r.source_name, r.source_line, r.source_column, 'CODE_REFERENCE_METHOD_UNFIT' AS code,
       CASE WHEN NOT EXISTS (SELECT 1 FROM graphitron_code_reference_overload o
                               JOIN code_method m
                                 ON m.source_name = o.source_name AND m.class_name = o.class_name
                                AND m.method_name = o.method_name AND m.descriptor = o.descriptor
                              WHERE o.graph_name = r.graph_name AND o.coordinate = r.coordinate
                                AND o.directive_name = r.directive_name AND o.ordinal = r.ordinal
                                AND o.owner = r.owner AND m.is_static)
            THEN 'not static' ELSE 'takes no table' END AS detail,
       'code-references' AS stage
  FROM graphitron_code_reference r
 WHERE r.graph_name = ?1 AND (r.directive_name = 'condition' AND r.kind = 'ROOT'
   AND EXISTS (SELECT 1 FROM graphitron_code_reference_overload o
                WHERE o.graph_name = r.graph_name AND o.coordinate = r.coordinate
                  AND o.directive_name = r.directive_name AND o.ordinal = r.ordinal
                  AND o.owner = r.owner)
   AND (NOT EXISTS (SELECT 1 FROM graphitron_code_reference_overload o
                      JOIN code_method m
                        ON m.source_name = o.source_name AND m.class_name = o.class_name
                       AND m.method_name = o.method_name AND m.descriptor = o.descriptor
                     WHERE o.graph_name = r.graph_name AND o.coordinate = r.coordinate
                       AND o.directive_name = r.directive_name AND o.ordinal = r.ordinal
                       AND o.owner = r.owner AND m.is_static)
     OR NOT EXISTS (SELECT 1 FROM graphitron_code_reference_overload o
                      JOIN code_method_parameter p
                        ON p.source_name = o.source_name AND p.class_name = o.class_name
                       AND p.method_name = o.method_name AND p.descriptor = o.descriptor
                     WHERE o.graph_name = r.graph_name AND o.coordinate = r.coordinate
                       AND o.directive_name = r.directive_name AND o.ordinal = r.ordinal
                       AND o.owner = r.owner AND p.role IN ('TABLE_CONCRETE', 'TABLE_ANY'))))
UNION ALL
SELECT da.graph_name, da.source_name, da.source_line, da.source_column, 'ORDER_SURFACES' AS code,
       CAST(NULL AS VARCHAR) AS detail, 'code-references' AS stage
  FROM graphql_directive_application da
  JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = da.graph_name AND oe.source_name = da.source_name
   AND oe.source_line = da.source_line AND oe.source_column = da.source_column
 WHERE da.graph_name = ?1 AND (da.directive_name IN ('defaultOrder', 'order')
   AND oe.surfaces_written <> 1)
UNION ALL
-- A @defaultOrder or @order whose one surface is an empty fields list: it names nothing to sort by,
-- so the read it orders would emit no ORDER BY at all.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column, 'ORDER_FIELDS_EMPTY' AS code,
       CAST(NULL AS VARCHAR) AS detail, 'code-references' AS stage
  FROM graphql_directive_application da
  JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = da.graph_name AND oe.source_name = da.source_name
   AND oe.source_line = da.source_line AND oe.source_column = da.source_column
 WHERE da.graph_name = ?1 AND (da.directive_name IN ('defaultOrder', 'order')
   AND oe.surface = 'FIELDS'
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_order_field_entry fe
                    WHERE fe.graph_name = oe.graph_name AND fe.source_name = oe.source_name
                      AND fe.application_line = oe.source_line AND fe.application_column = oe.source_column))
UNION ALL
-- A fields element of no legal shape, and one naming a method, which is refused: a value a sort needs
-- computed is a column of a view or a jOOQ computed column, named with name:. One arm, the two told
-- apart by the shape the decode decided.
SELECT fe.graph_name, fe.source_name, fe.source_line, fe.source_column,
       CASE WHEN fe.shape = 'METHOD' THEN 'SORT_KEY_METHOD' ELSE 'ORDER_FIELD_SHAPE' END AS code,
       CAST(NULL AS VARCHAR) AS detail, 'code-references' AS stage
  FROM graphitron_ast_order_field_entry fe
 WHERE fe.graph_name = ?1 AND (fe.shape IN ('MALFORMED', 'METHOD'))
UNION ALL
-- A code reference that resolves to no one method, at the position it was written: exactly the
-- references naming a method that have no row in graphitron_code_reference_resolution, told apart by
-- what the graph's classpath holds under the names: no class, or a count of the reference's overloads
-- in graphitron_code_reference_overload of none or more than one; exclusive by construction, a single
-- overload being the resolution's method, so the count alone leaves the resolved references out and
-- the class unread implies no overload. One arm for every site,
-- the reference being one fact wherever it is written.
--
-- More than one method is a defect only where the generator calls exactly one: @service and
-- @externalField. A @condition, and a condition a path element names, take an overload set, whose
-- rules are their own codes; under @order and @defaultOrder that is a FieldSort.path[].condition.
-- The overloads are those of the class the graph resolves the name to, as the resolution reads them,
-- so a name two entries declare is the first entry's class and a method only a later entry's copy
-- declares is not found.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column,
       CASE WHEN s.classes = 0 THEN 'CODE_REFERENCE_CLASS_NOT_READ'
            WHEN s.methods = 0 THEN 'CODE_REFERENCE_METHOD_NOT_FOUND'
            ELSE 'CODE_REFERENCE_METHOD_AMBIGUOUS' END AS code,
       CASE WHEN s.classes = 0 THEN s.class_name ELSE s.class_name || '.' || s.method_name END AS detail, 'code-references' AS stage
  FROM (SELECT c.graph_name, c.source_name, c.source_line, c.source_column,
               c.type_name, c.field_name, c.class_name, c.named_method AS method_name, c.directive_name,
               (SELECT COUNT(*) FROM code_classpath_class k
                 WHERE k.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND k.class_name = c.class_name) AS classes,
               (SELECT COUNT(*) FROM graphitron_code_reference_overload o
                 WHERE o.graph_name = c.graph_name AND o.coordinate = c.coordinate
                   AND o.directive_name = c.directive_name AND o.ordinal = c.ordinal
                   AND o.owner = c.owner) AS methods
          FROM graphitron_code_reference c
         WHERE c.graph_name = ?1 AND c.named_method IS NOT NULL
           -- A graph whose classpath was never read has told the store nothing about any class, so
           -- no name it writes is wrong yet: a store before its first build, or a capture with no
           -- classpath at all. Only a reading that read something can say a class is absent.
           AND EXISTS (SELECT 1 FROM code_classpath_class k WHERE k.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1))) s
 WHERE s.graph_name = ?1 AND (s.classes = 0 OR s.methods = 0
    OR (s.methods > 1 AND s.directive_name IN ('service', 'externalField')))
)
UNION ALL
(
-- A code reference naming a class the graph's classpath resolves to a reactor module this module
-- declares no dependency on, at the reference: the build hands the generator that module's output so
-- the class is read before it is declared, but the module's own compile does not see it. The entry is
-- the one whose copy the graph sees, and how the build reached it is the graph's own dependency row,
-- since one module can be undeclared to one graph and declared by another. The detail is the class and
-- the module to declare.
SELECT c.graph_name, c.source_name, c.source_line, c.source_column,
       'CODE_CLASS_IN_UNDECLARED_MODULE' AS code,
       c.class_name || ' in ' || (SELECT COALESCE(d.coordinate, d.source_name) FROM store_graph_dependency d WHERE d.graph_name = c.graph_name AND d.source_name = k.source_name) AS detail,
       'code-references' AS stage
  FROM graphitron_code_reference c
  JOIN code_graph_classpath gc ON gc.graph_name = c.graph_name
  JOIN code_classpath_class k ON k.classpath_id = gc.classpath_id AND k.class_name = c.class_name
 WHERE c.graph_name = ?1 AND (EXISTS (SELECT 1 FROM store_graph_dependency d
                WHERE d.graph_name = c.graph_name AND d.source_name = k.source_name
                  AND d.origin = 'SIBLING'))
UNION ALL
-- The same for a GENERIC @error handler's class, at the handler.
SELECT hs.graph_name, hs.source_name, hs.source_line, hs.source_column,
       'CODE_CLASS_IN_UNDECLARED_MODULE' AS code,
       hs.class_name || ' in ' || (SELECT COALESCE(d.coordinate, d.source_name) FROM store_graph_dependency d WHERE d.graph_name = hs.graph_name AND d.source_name = hs.class_source_name) AS detail,
       'code-references' AS stage
  FROM graphitron_error_handler_source hs
 WHERE hs.graph_name = ?1 AND (hs.kind = 'CLASS' AND EXISTS (SELECT 1 FROM store_graph_dependency d
                WHERE d.graph_name = hs.graph_name AND d.source_name = hs.class_source_name
                  AND d.origin = 'SIBLING'))
UNION ALL
-- A @condition whose overloads disagree in shape, at the reference. The declarations of one name are
-- one condition where they differ only in their jOOQ table parameters, the generated call being the
-- same for each and javac picking among them; otherwise the name stands for more than one call. The
-- axes are compared in order and the first that disagrees is the detail: the parameter count, the
-- static modifier, the return type, the throws clause, then the first position that is a table in
-- some declarations and not others, or is no table and differs in name or declared type. A position
-- is a table where its role is one of the two table roles, which is the assignability the
-- classpath reading decided. Every declaration is one of the reference's overloads in
-- graphitron_code_reference_overload, the public methods of the name on the class the graph resolves
-- the name to, one per descriptor.
SELECT y.graph_name, y.source_name, y.source_line, y.source_column,
       'CONDITION_OVERLOAD_SHAPE_DISAGREES' AS code,
       CASE WHEN y.arities > 1 THEN 'parameter count'
            WHEN y.statics > 1 THEN 'static modifier'
            WHEN y.results > 1 THEN 'return type'
            WHEN y.clauses > 1 THEN 'throws clause'
            ELSE 'parameter ' || y.first_position END AS detail, 'code-references' AS stage
  FROM (SELECT x.graph_name, x.source_name, x.source_line, x.source_column,
               x.arities, x.statics, x.results,
               -- Two throws clauses disagree where an exception one overload declares is missing
               -- from another's; compared as sets, row by row.
               CASE WHEN EXISTS (
                      SELECT 1 FROM graphitron_code_reference_overload m
                        JOIN code_method_exception e
                          ON e.source_name = m.source_name AND e.class_name = m.class_name
                         AND e.method_name = m.method_name
                       WHERE m.graph_name = x.graph_name AND m.coordinate = x.coordinate
                         AND m.directive_name = 'condition' AND m.ordinal = x.ordinal
                         AND m.owner = x.owner
                         AND NOT EXISTS (SELECT 1 FROM code_method_exception f
                                          WHERE f.source_name = m.source_name
                                            AND f.class_name = m.class_name
                                            AND f.method_name = m.method_name
                                            AND f.descriptor = m.descriptor
                                            AND f.exception_class = e.exception_class))
                    THEN 2 ELSE 1 END AS clauses,
               (SELECT p.position FROM graphitron_code_reference_overload m
                  JOIN code_method_parameter p
                    ON p.source_name = m.source_name AND p.class_name = m.class_name
                   AND p.method_name = m.method_name AND p.descriptor = m.descriptor
                 WHERE m.graph_name = x.graph_name AND m.coordinate = x.coordinate
                   AND m.directive_name = 'condition' AND m.ordinal = x.ordinal
                   AND m.owner = x.owner
                 GROUP BY p.position
                HAVING COUNT(DISTINCT CASE WHEN p.role IN ('TABLE_CONCRETE', 'TABLE_ANY') THEN 1 ELSE 0 END) > 1
                    OR (MAX(CASE WHEN p.role IN ('TABLE_CONCRETE', 'TABLE_ANY') THEN 1 ELSE 0 END) = 0
                        AND COUNT(DISTINCT COALESCE(p.parameter_name, '') || '|' || p.parameter_type) > 1)
                 ORDER BY p.position
                 FETCH FIRST 1 ROW ONLY) AS first_position
          FROM (SELECT d.graph_name, d.source_name, d.source_line, d.source_column,
                       d.coordinate, d.ordinal, d.owner,
                       COUNT(DISTINCT d.arity) AS arities,
                       COUNT(DISTINCT d.is_static) AS statics,
                       COUNT(DISTINCT d.result_class) AS results
                  FROM (SELECT c.graph_name, c.source_name, c.source_line, c.source_column,
                               c.coordinate, c.ordinal, c.owner, m.descriptor, m.is_static,
                               COALESCE(m.result_erased_class, m.result_type) AS result_class,
                               (SELECT COUNT(*) FROM code_method_parameter p
                                 WHERE p.source_name = m.source_name AND p.class_name = m.class_name
                                   AND p.method_name = m.method_name
                                   AND p.descriptor = m.descriptor) AS arity
                          FROM graphitron_code_reference c
                          JOIN graphitron_code_reference_overload o
                            ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
                           AND o.directive_name = c.directive_name AND o.ordinal = c.ordinal
                           AND o.owner = c.owner
                          JOIN code_method m
                            ON m.source_name = o.source_name AND m.class_name = o.class_name
                           AND m.method_name = o.method_name AND m.descriptor = o.descriptor
                         WHERE c.graph_name = ?1 AND c.directive_name = 'condition') d
                 GROUP BY d.graph_name, d.source_name, d.source_line, d.source_column,
                          d.coordinate, d.ordinal, d.owner
                HAVING COUNT(DISTINCT d.descriptor) > 1) x) y
 WHERE y.graph_name = ?1 AND (y.arities > 1 OR y.statics > 1 OR y.results > 1 OR y.clauses > 1
    OR y.first_position IS NOT NULL)
UNION ALL
-- An instance @service method whose class has no constructor the run can call, at the reference:
-- an abstract class or an interface has none, and one taking anything but the jOOQ context is not
-- buildable. The detail is the class.
SELECT cr.graph_name, cr.source_name, cr.source_line, cr.source_column,
       'SERVICE_HOLDER_UNBUILDABLE' AS code, rs.class_name AS detail, 'code-references' AS stage
  FROM graphitron_code_reference cr
  JOIN graphitron_code_reference_resolution rs
    ON rs.graph_name = cr.graph_name AND rs.coordinate = cr.coordinate
   AND rs.directive_name = cr.directive_name AND rs.ordinal = cr.ordinal AND rs.owner = cr.owner
  JOIN code_method m
    ON m.source_name = rs.source_name AND m.class_name = rs.class_name
   AND m.method_name = rs.method_name AND m.descriptor = rs.descriptor
 WHERE cr.graph_name = ?1 AND (cr.directive_name = 'service' AND NOT m.is_static
   AND NOT EXISTS (SELECT 1 FROM code_constructor b
                    WHERE b.source_name = rs.source_name AND b.class_name = rs.class_name
                      AND b.is_buildable))
UNION ALL
-- An @error type's field, other than path and message, which no getter of a handler's source class
-- answers, at the field: the getter named get or is before the field's @field(name:), or else its own
-- name, capitalised, among the class's slots or graphql-java's contract, a bare accessor or a public
-- field not being read, since a handler's class is no record, returning what the field's scalar is
-- where the field is one scalar of a known class. A scalar's class is its input arrival's exact
-- class; an enum is not compared, since a getter may hand graphql-java the enum's name or a constant
-- of any Java enum, which it writes by its name. A field carrying @nodeId is not judged here: it
-- encodes what the getter yields into the id, so the getter has to yield the node's key column,
-- which is known from node-key-columns on, and binding-claims judges it. Nor is a field carrying
-- @construct, which is built from its mapping and read from no getter, nor one of an object type,
-- which the arm below refuses. Each handler's class is read off graphitron_error_handler_source; a
-- handler resolving to no class is judged nowhere, and a blank @field(name:) is the arm below's. The
-- detail is the class, the first by name where several handlers' lack it.
SELECT hs.graph_name, el.source_name, el.source_line, el.source_column,
       'ERROR_FIELD_UNREADABLE' AS code,
       MIN(hs.class_name) AS detail, 'code-references' AS stage
  FROM graphitron_error_handler_source hs
  JOIN graphitron_ast_error_handler_entry h
    ON h.graph_name = hs.graph_name AND h.source_name = hs.source_name
   AND h.source_line = hs.source_line AND h.source_column = hs.source_column
  JOIN graphql_directive_application ea
    ON ea.graph_name = h.graph_name AND ea.source_name = h.source_name
   AND ea.source_line = h.application_line AND ea.source_column = h.application_column
  JOIN graphitron_field f
    ON f.graph_name = ea.graph_name AND f.type_name = ea.coordinate AND f.field_name NOT IN ('path', 'message')
  JOIN graphitron_type gt
    ON gt.graph_name = f.graph_name AND gt.type_name = f.named_type AND gt.kind IN ('SCALAR', 'ENUM')
  LEFT JOIN graphql_directive_application fa
    ON fa.graph_name = f.graph_name AND fa.coordinate = f.coordinate AND fa.directive_name = 'field' AND fa.ordinal = 0
  LEFT JOIN graphitron_ast_binding_entry b
    ON b.graph_name = fa.graph_name AND b.source_name = fa.source_name
   AND b.source_line = fa.source_line AND b.source_column = fa.source_column
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE hs.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphql_directive_application nid
                    WHERE nid.graph_name = f.graph_name AND nid.coordinate = f.coordinate
                      AND nid.directive_name = 'nodeId')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application ca
                    WHERE ca.graph_name = f.graph_name AND ca.coordinate = f.coordinate
                      AND ca.directive_name = 'construct')
   AND NOT EXISTS (SELECT 1 FROM code_read_slot s
                    WHERE hs.kind = 'CLASS' AND s.source_name = hs.class_source_name
                      AND s.class_name = hs.class_name
                      AND s.method_name IN ('get' || UPPER(SUBSTRING(COALESCE(b.name_ref, f.field_name), 1, 1)) || SUBSTRING(COALESCE(b.name_ref, f.field_name), 2),
                                    'is' || UPPER(SUBSTRING(COALESCE(b.name_ref, f.field_name), 1, 1)) || SUBSTRING(COALESCE(b.name_ref, f.field_name), 2))
                      AND (f.is_list
                         OR NOT EXISTS (SELECT 1 FROM graphitron_type_arrival x
                                         WHERE x.graph_name = f.graph_name AND x.type_name = f.named_type
                                           AND x.arrival_kind = 'EXACT' AND x.type_kind = 'SCALAR')
                         OR EXISTS (SELECT 1 FROM graphitron_type_arrival x
                                     WHERE x.graph_name = f.graph_name AND x.type_name = f.named_type
                                       AND x.arrival_kind = 'EXACT' AND x.type_kind = 'SCALAR' AND x.arrival_class = COALESCE(s.erased_class, s.slot_type))))
   AND NOT EXISTS (SELECT 1 FROM code_contract_slot c
                    WHERE hs.kind = 'CONTRACT' AND c.class_name = hs.class_name
                      AND c.method_name IN ('get' || UPPER(SUBSTRING(COALESCE(b.name_ref, f.field_name), 1, 1)) || SUBSTRING(COALESCE(b.name_ref, f.field_name), 2),
                                    'is' || UPPER(SUBSTRING(COALESCE(b.name_ref, f.field_name), 1, 1)) || SUBSTRING(COALESCE(b.name_ref, f.field_name), 2))
                      AND (f.is_list
                         OR NOT EXISTS (SELECT 1 FROM graphitron_type_arrival x
                                         WHERE x.graph_name = f.graph_name AND x.type_name = f.named_type
                                           AND x.arrival_kind = 'EXACT' AND x.type_kind = 'SCALAR')
                         OR EXISTS (SELECT 1 FROM graphitron_type_arrival x
                                     WHERE x.graph_name = f.graph_name AND x.type_name = f.named_type
                                       AND x.arrival_kind = 'EXACT' AND x.type_kind = 'SCALAR' AND x.arrival_class = c.erased_class)))
   AND TRIM(COALESCE(b.name_ref, f.field_name)) <> '')
 GROUP BY hs.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- An @error type's field no handler's class can answer, whichever the handlers are and where there is
-- none, at the field, where no @construct builds it: one of an object, interface or union type, since
-- an error's getter fills a scalar or an enum, and one whose @field(name:) is blank, which names no
-- getter. path and message are judged with the type's shape. The detail says which.
SELECT ea.graph_name, el.source_name, el.source_line, el.source_column,
       'ERROR_FIELD_UNREADABLE' AS code,
       CASE WHEN gt.kind NOT IN ('SCALAR', 'ENUM') THEN gt.type_name || ' is no scalar or enum'
            ELSE 'its @field(name:) is blank' END AS detail, 'code-references' AS stage
  FROM graphql_directive_application ea
  JOIN graphitron_field f
    ON f.graph_name = ea.graph_name AND f.type_name = ea.coordinate AND f.field_name NOT IN ('path', 'message')
  JOIN graphitron_type gt
    ON gt.graph_name = f.graph_name AND gt.type_name = f.named_type
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE ea.graph_name = ?1 AND (ea.directive_name = 'error'
   AND (gt.kind NOT IN ('SCALAR', 'ENUM') OR TRIM(f.bound_name) = '')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application ca
                    WHERE ca.graph_name = f.graph_name AND ca.coordinate = f.coordinate
                      AND ca.directive_name = 'construct'))
)
