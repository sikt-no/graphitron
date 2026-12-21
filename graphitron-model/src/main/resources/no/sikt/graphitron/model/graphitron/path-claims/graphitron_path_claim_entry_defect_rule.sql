-- The path-claims stage's own defects: a path claim with no table to arrive at, a path on a @service
-- field, a @reference writing no element, two claims an element cannot hold together, the path steps
-- through a @routine among them, and a construct field read another way.
-- A claim on an output field whose target type has no one table to arrive at, at the claim's written
-- position: a path written on the field, or a @referenceFor naming a member, that reaches an object
-- type with no table, a union, or an interface with no table of its own. A single-table interface
-- has its table. Judged only where the target could bind a table: a scalar or an enum read through a
-- path takes its column wherever the path arrives, and a @pivot reads its projection from the path's
-- last table, so neither has a table to be missing; a path ending on a @routine lands on its
-- function's derived table, which needs none. A path on a field claiming CONSTRUCT is the claim
-- conflict below and not this. The detail is the target type.
SELECT c.graph_name, c.source_name, c.source_line, c.source_column,
       'REFERENCE_WITHOUT_TARGET_TABLE' AS code, c.target_type AS detail, 'path-claims' AS stage
  FROM graphitron_join_path_claim c
  JOIN graphitron_field f
    ON f.graph_name = c.graph_name AND f.coordinate = c.element_coordinate
  -- an output field: the type declaring it is an object or an interface
  JOIN graphitron_type dt
    ON dt.graph_name = f.graph_name AND dt.type_name = f.type_name
   AND dt.kind IN ('OBJECT', 'INTERFACE')
  JOIN graphitron_type t
    ON t.graph_name = c.graph_name AND t.type_name = c.target_type
 WHERE c.graph_name = ?1 AND (c.claim_kind IN ('FIELD', 'REFERENCE_FOR')
   AND t.kind IN ('OBJECT', 'INTERFACE', 'UNION')
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type tt
                    WHERE tt.graph_name = c.graph_name AND tt.type_name = c.target_type)
   -- a path ending on a @routine, its last element under the claim a @routine application
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_path_entry lp
                     JOIN graphitron_ast_routine_entry r
                       ON r.graph_name = lp.graph_name AND r.source_name = lp.source_name
                      AND r.source_line = lp.element_line AND r.source_column = lp.element_column
                    WHERE lp.graph_name = c.graph_name AND lp.source_name = c.source_name
                      AND lp.anchor_line = c.source_line AND lp.anchor_column = c.source_column
                      AND NOT EXISTS (SELECT 1 FROM graphitron_ast_path_entry nx
                                       WHERE nx.graph_name = lp.graph_name
                                         AND nx.source_name = lp.source_name
                                         AND nx.anchor_line = lp.anchor_line
                                         AND nx.anchor_column = lp.anchor_column
                                         AND nx.place > lp.place))
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application da
                     JOIN graphql_field_element ef
                       ON ef.graph_name = da.graph_name AND ef.coordinate = da.coordinate
                    WHERE ef.graph_name = f.graph_name AND ef.type_name = f.type_name
                      AND ef.field_name = f.field_name AND da.directive_name = 'pivot')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application da
                     JOIN graphql_argument_element ef
                       ON ef.graph_name = da.graph_name AND ef.coordinate = da.coordinate
                    WHERE ef.graph_name = f.graph_name AND ef.type_name = f.type_name
                      AND ef.field_name = f.field_name AND da.directive_name = 'pivot')
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim cc
                    WHERE cc.graph_name = c.graph_name AND cc.coordinate = c.element_coordinate
                      AND cc.kind = 'CONSTRUCT')
   -- a path written on a @service field is SERVICE_REFERENCE_WITHOUT_TABLE below
   AND NOT (c.claim_kind = 'FIELD'
            AND EXISTS (SELECT 1 FROM graphitron_claim sc
                         WHERE sc.graph_name = c.graph_name AND sc.coordinate = c.element_coordinate
                           AND sc.kind = 'SERVICE')))
UNION ALL
-- A path written on an output field a @service answers, judged by the field's type. The service's
-- records are lifted onto the field's table, and a path from them onward arrives only at a table:
-- where the type binds none, an object, an interface or a union with no table of its own, a scalar
-- or an enum, the service answers the value itself and a path has nothing to lead to, at the
-- field's declaration, the detail the type. Where the type binds a table the shape is valid and
-- not generated yet, at the @reference: the lift does not follow a path. A field where another
-- claim contends beside the service is the claim conflict and neither of these.
SELECT fd.graph_name, fd.source_name, fd.source_line, fd.source_column,
       'SERVICE_REFERENCE_WITHOUT_TABLE' AS code, c.target_type AS detail, 'path-claims' AS stage
  FROM graphitron_join_path_claim c
  JOIN graphitron_claim sc
    ON sc.graph_name = c.graph_name AND sc.coordinate = c.element_coordinate AND sc.kind = 'SERVICE'
  JOIN graphitron_field f
    ON f.graph_name = c.graph_name AND f.coordinate = c.element_coordinate
  JOIN graphitron_type dt
    ON dt.graph_name = f.graph_name AND dt.type_name = f.type_name
   AND dt.kind IN ('OBJECT', 'INTERFACE')
  JOIN graphql_ast_field_definition_entry fd
    ON fd.graph_name = f.graph_name AND fd.type_name = f.type_name AND fd.name = f.field_name
 WHERE c.graph_name = ?1 AND (c.claim_kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type tt
                    WHERE tt.graph_name = c.graph_name AND tt.type_name = c.target_type)
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim_contender o
                    WHERE o.graph_name = c.graph_name AND o.coordinate = c.element_coordinate
                      AND o.kind <> 'SERVICE'))
UNION ALL
SELECT c.graph_name, c.source_name, c.source_line, c.source_column,
       'SERVICE_REFERENCE_UNSUPPORTED' AS code, CAST(NULL AS VARCHAR) AS detail, 'path-claims' AS stage
  FROM graphitron_join_path_claim c
  JOIN graphitron_claim sc
    ON sc.graph_name = c.graph_name AND sc.coordinate = c.element_coordinate AND sc.kind = 'SERVICE'
  JOIN graphitron_field f
    ON f.graph_name = c.graph_name AND f.coordinate = c.element_coordinate
  JOIN graphitron_type dt
    ON dt.graph_name = f.graph_name AND dt.type_name = f.type_name
   AND dt.kind IN ('OBJECT', 'INTERFACE')
  JOIN graphitron_tabletype tt
    ON tt.graph_name = c.graph_name AND tt.type_name = c.target_type
 WHERE c.graph_name = ?1 AND (c.claim_kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim_contender o
                    WHERE o.graph_name = c.graph_name AND o.coordinate = c.element_coordinate
                      AND o.kind <> 'SERVICE'))
UNION ALL
-- A @reference whose path is written empty, @reference(path: []), at the application: it names no
-- step, so it says nothing a missing @reference would not, and inside a chain of applications or after
-- a @routine nothing could infer the step it leaves out. Every site alike, a field, an argument or an
-- input field.
SELECT r.graph_name, r.source_name, r.source_line, r.source_column, 'REFERENCE_PATH_EMPTY' AS code,
       CAST(NULL AS VARCHAR) AS detail, 'path-claims' AS stage
  FROM graphitron_ast_reference_entry r
 WHERE r.graph_name = ?1 AND (
   -- a @reference: neither a @referenceFor nor a @discriminator writing reference:
   NOT EXISTS (SELECT 1 FROM graphitron_ast_reference_for_entry rf
                WHERE rf.graph_name = r.graph_name AND rf.source_name = r.source_name
                  AND rf.source_line = r.source_line AND rf.source_column = r.source_column)
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_discriminator_entry di
                    WHERE di.graph_name = r.graph_name AND di.source_name = r.source_name
                      AND di.source_line = r.source_line AND di.source_column = r.source_column)
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_reference_element_entry e
                    WHERE e.graph_name = r.graph_name AND e.source_name = r.source_name
                      AND e.application_line = r.source_line AND e.application_column = r.source_column))
UNION ALL
-- A @routine naming a routine more than one schema declares with a generated call, at the @routine:
-- nothing says which it calls. The detail is the name as written.
SELECT r.graph_name, r.source_name, r.source_line, r.source_column, 'ROUTINE_AMBIGUOUS' AS code, r.routine_ref AS detail,
       'path-claims' AS stage
  FROM graphitron_ast_routine_entry r
 WHERE r.graph_name = ?1 AND (1 < (SELECT COUNT(*) FROM graphitron_path_element_routine pe
             WHERE pe.graph_name = r.graph_name AND pe.source_name = r.source_name
               AND pe.source_line = r.source_line AND pe.source_column = r.source_column))
UNION ALL
-- Two claims an element cannot hold together: a field at its own declaration; a type at its base
-- declaration, since an extension adds to the type it extends and the author fixes the type where it
-- is declared. A field's coordinate has a dot and a type's none, so one of the two is found.
SELECT COALESCE(fd.graph_name, td.graph_name) AS graph_name,
       COALESCE(fd.source_name, td.source_name) AS source_name,
       COALESCE(fd.source_line, td.source_line) AS source_line,
       COALESCE(fd.source_column, td.source_column) AS source_column,
       x.code AS code, CAST(NULL AS VARCHAR) AS detail, 'path-claims' AS stage
  -- Each element two contenders cannot share: CLAIMS_CONFLICT where any pair is one no inclusion row
  -- admits, else the code the inclusion names for the pair it reports.
  FROM (SELECT a.graph_name, a.coordinate,
               CASE WHEN COUNT(*) > COUNT(i.kind_a) THEN 'CLAIMS_CONFLICT' ELSE MIN(i.code) END
          FROM graphitron_claim_contender a
          JOIN graphitron_claim_contender b
            ON b.graph_name = a.graph_name AND b.coordinate = a.coordinate AND b.kind > a.kind
          LEFT JOIN graphitron_claim_inclusion i ON i.kind_a = a.kind AND i.kind_b = b.kind
         WHERE a.graph_name = ?1 AND (i.kind_a IS NULL OR i.code IS NOT NULL)
         GROUP BY a.graph_name, a.coordinate)
       x (graph_name, coordinate, code)
  LEFT JOIN graphitron_field f ON f.graph_name = x.graph_name AND f.coordinate = x.coordinate
  LEFT JOIN graphql_ast_field_definition_entry fd
    ON fd.graph_name = f.graph_name AND fd.type_name = f.type_name AND fd.name = f.field_name
  LEFT JOIN graphql_ast_type_declaration_entry td
    ON td.graph_name = ?1 AND td.graph_name = x.graph_name AND td.name = x.coordinate AND NOT td.is_extension
 WHERE x.graph_name = ?1 AND (fd.source_name IS NOT NULL OR td.source_name IS NOT NULL)
UNION ALL
-- A field claiming CONSTRUCT takes its value from the parent's row, so a path written on it (a
-- @reference) or a @splitQuery beside it says the field is read some other way. Neither is a claim,
-- so no pair above weighs it: the conflict is stated here, at the field's declaration. Where another
-- claim contends at the field, no inclusion row admits it beside CONSTRUCT, so the pairs above
-- already raise the one conflict.
SELECT fd.graph_name, fd.source_name, fd.source_line, fd.source_column,
       'CLAIMS_CONFLICT' AS code, CAST(NULL AS VARCHAR) AS detail, 'path-claims' AS stage
  FROM graphitron_claim c
  JOIN graphitron_field f ON f.graph_name = c.graph_name AND f.coordinate = c.coordinate
  JOIN graphql_ast_field_definition_entry fd
    ON fd.graph_name = f.graph_name AND fd.type_name = f.type_name AND fd.name = f.field_name
 WHERE c.graph_name = ?1 AND (c.kind = 'CONSTRUCT'
   AND (EXISTS (SELECT 1 FROM graphitron_join_path_claim pc
                 WHERE pc.graph_name = c.graph_name AND pc.element_coordinate = c.coordinate
                   AND pc.claim_kind = 'FIELD')
        OR EXISTS (SELECT 1 FROM graphitron_directive_application sq
                    WHERE sq.graph_name = c.graph_name AND sq.coordinate = c.coordinate
                      AND sq.directive_name = 'splitQuery'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim_contender o
                    WHERE o.graph_name = c.graph_name AND o.coordinate = c.coordinate
                      AND o.kind <> 'CONSTRUCT'))
