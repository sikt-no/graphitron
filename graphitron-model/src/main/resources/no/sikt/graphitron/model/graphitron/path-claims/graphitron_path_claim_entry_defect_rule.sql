-- The path-claims stage's own defects: a path claim with no table to arrive at, and two claims an
-- element cannot hold together, the path steps through a @routine among them.
-- What the claim conflict rule weighs at each element. This rule's winners are the strongest claims
-- of each family, an overridden claim being no defect; beside them, a @routine a field's written
-- path steps through and no producer claim holds, weighed as the ROUTINE its application writes: a
-- child @routine is a step of the path and never a producer, so its pairing with
-- another claim is judged as a root routine's is, a @lookupKey beside it deferred and a @service a
-- conflict.
WITH contender (graph_name, coordinate, kind) AS (
  SELECT DISTINCT c.graph_name, c.coordinate, c.kind
    FROM graphitron_claim c
    JOIN graphitron_claim_kind k ON k.kind = c.kind
   WHERE c.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_claim s
                       JOIN graphitron_claim_kind sk ON sk.kind = s.kind
                      WHERE s.graph_name = c.graph_name AND s.coordinate = c.coordinate
                        AND sk.family = k.family AND s.priority < c.priority))
  UNION ALL
  SELECT DISTINCT pc.graph_name, pc.element_coordinate, 'ROUTINE'
    FROM graphitron_join_path_claim pc
    JOIN graphitron_ast_path_entry pe
      ON pe.graph_name = pc.graph_name AND pe.source_name = pc.source_name
     AND pe.anchor_line = pc.source_line AND pe.anchor_column = pc.source_column
    JOIN graphitron_ast_routine_entry re
      ON re.graph_name = pe.graph_name AND re.source_name = pe.source_name
     AND re.source_line = pe.element_line AND re.source_column = pe.element_column
   WHERE pc.graph_name = ?1 AND (pc.claim_kind = 'FIELD'
     AND NOT EXISTS (SELECT 1 FROM graphitron_claim r
                      WHERE r.graph_name = pc.graph_name AND r.coordinate = pc.element_coordinate
                        AND r.kind = 'ROUTINE'))
)
-- A claim on an output field whose target type has no one table to arrive at, at the claim's written
-- position: a path written on the field, or a @referenceFor naming a member, that reaches an object
-- type with no table, a union, or an interface with no table of its own. A single-table interface
-- has its table. Judged only where the target could bind a table: a scalar or an enum read through a
-- path takes its column wherever the path arrives, and a @pivot reads its projection from the path's
-- last table, so neither has a table to be missing; a path ending on a @routine lands on its
-- function's derived table, which needs none. The detail is the target type.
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
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype tt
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
                      AND ef.field_name = f.field_name AND da.directive_name = 'pivot'))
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
-- Two claims a field cannot hold together, at the field's own declaration.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, x.code, CAST(NULL AS VARCHAR) AS detail, 'path-claims' AS stage
  -- Each element two contenders cannot share: CLAIMS_CONFLICT where any pair is one no inclusion row
  -- admits, else the code the inclusion names for the pair it reports.
  FROM (SELECT a.graph_name, a.coordinate,
               CASE WHEN COUNT(*) > COUNT(i.kind_a) THEN 'CLAIMS_CONFLICT' ELSE MIN(i.code) END
          FROM contender a
          JOIN contender b
            ON b.graph_name = a.graph_name AND b.coordinate = a.coordinate AND b.kind > a.kind
          LEFT JOIN graphitron_claim_inclusion i ON i.kind_a = a.kind AND i.kind_b = b.kind
         WHERE a.graph_name = ?1 AND (i.kind_a IS NULL OR i.code IS NOT NULL)
         GROUP BY a.graph_name, a.coordinate)
       x (graph_name, coordinate, code)
  JOIN graphitron_field f ON f.graph_name = x.graph_name AND f.coordinate = x.coordinate
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
 WHERE x.graph_name = ?1
UNION ALL
-- Two claims a type cannot hold together, at its base declaration: an extension adds to the type
-- it extends, and the author fixes the type where it is declared.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, x.code, CAST(NULL AS VARCHAR) AS detail, 'path-claims' AS stage
  -- Each element two contenders cannot share: CLAIMS_CONFLICT where any pair is one no inclusion row
  -- admits, else the code the inclusion names for the pair it reports.
  FROM (SELECT a.graph_name, a.coordinate,
               CASE WHEN COUNT(*) > COUNT(i.kind_a) THEN 'CLAIMS_CONFLICT' ELSE MIN(i.code) END
          FROM contender a
          JOIN contender b
            ON b.graph_name = a.graph_name AND b.coordinate = a.coordinate AND b.kind > a.kind
          LEFT JOIN graphitron_claim_inclusion i ON i.kind_a = a.kind AND i.kind_b = b.kind
         WHERE a.graph_name = ?1 AND (i.kind_a IS NULL OR i.code IS NOT NULL)
         GROUP BY a.graph_name, a.coordinate)
       x (graph_name, coordinate, code)
  JOIN graphql_ast_type_declaration_entry d
    ON d.graph_name = x.graph_name AND d.name = x.coordinate AND NOT d.is_extension
 WHERE x.graph_name = ?1 AND d.graph_name = ?1
