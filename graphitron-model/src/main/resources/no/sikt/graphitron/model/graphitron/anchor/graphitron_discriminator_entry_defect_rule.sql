WITH head (graph_name, type_name, field_name, coordinate, source_name, source_line, source_column) AS (
  SELECT r.graph_name, fe.type_name, fe.field_name, r.coordinate, r.source_name, r.source_line,
         r.source_column
    FROM graphql_directive_application r
    JOIN graphitron_ast_routine_entry re
      ON re.graph_name = r.graph_name AND re.source_name = r.source_name
     AND re.source_line = r.source_line AND re.source_column = r.source_column
    JOIN graphql_field_element fe
      ON fe.graph_name = r.graph_name AND fe.coordinate = r.coordinate
    JOIN graphql_root_operation ro
      ON ro.graph_name = fe.graph_name AND ro.type_name = fe.type_name
     AND ro.operation = 'MUTATION'
   WHERE r.graph_name = ?1 AND (r.directive_name = 'routine'
     AND r.ordinal = (SELECT MAX(r2.ordinal) FROM graphql_directive_application r2
                        JOIN graphitron_ast_routine_entry re2
                          ON re2.graph_name = r2.graph_name AND re2.source_name = r2.source_name
                         AND re2.source_line = r2.source_line AND re2.source_column = r2.source_column
                       WHERE r2.graph_name = r.graph_name AND r2.coordinate = r.coordinate
                         AND r2.directive_name = 'routine'))
),
-- A root field's first @reference with no @routine written before it. A @routine establishes the
-- table-bound producer a @reference must be part of, and a root field has no source row, so a path
-- written there departs from nothing until a routine written ahead of it gives it one. A @routine
-- written only after the @reference starts its query too late for it, so that @reference is refused
-- as well.
root_reference (graph_name, type_name, field_name, source_name, source_line, source_column) AS (
  SELECT fr.graph_name, fr.type_name, fr.field_name, fr.source_name, fr.source_line, fr.source_column
    FROM graphitron_field_reference_entry fr
    JOIN graphql_root_operation ro
      ON ro.graph_name = fr.graph_name AND ro.type_name = fr.type_name
     AND ro.operation IN ('QUERY', 'MUTATION')
   WHERE fr.graph_name = ?1 AND (fr.source_name IS NOT NULL
     AND fr.ordinal = (SELECT MIN(f2.ordinal) FROM graphitron_field_reference_entry f2
                        WHERE f2.graph_name = fr.graph_name AND f2.type_name = fr.type_name
                          AND f2.field_name = fr.field_name)
     AND NOT EXISTS (SELECT 1 FROM graphql_directive_application r
                       JOIN graphitron_ast_routine_entry re
                         ON re.graph_name = r.graph_name AND re.source_name = r.source_name
                        AND re.source_line = r.source_line AND re.source_column = r.source_column
                      WHERE r.graph_name = fr.graph_name
                        AND r.coordinate = fr.type_name || '.' || fr.field_name
                        AND r.directive_name = 'routine' AND r.source_name = fr.source_name
                        AND (r.source_line < fr.source_line
                             OR (r.source_line = fr.source_line
                                 AND r.source_column < fr.source_column))))
),
-- Union membership and interface implementation as one container and member, as graphql_poly_member
-- states them, read off the two tables holding them.
poly_member (graph_name, container_name, member_type_name) AS (
  SELECT graph_name, union_name, member_type_name FROM graphql_union_member
 WHERE graphql_union_member.graph_name = ?1
  UNION ALL
  SELECT graph_name, interface_name, type_name FROM graphql_implements_interface
 WHERE graphql_implements_interface.graph_name = ?1
)
-- A @discriminator on a type that is a member of no container writing @discriminate, so there is no
-- column for the value to match.
SELECT v.graph_name, v.source_name, v.source_line, v.source_column, 'DISCRIMINATOR_WITHOUT_DISCRIMINATE' AS code,
       CAST(NULL AS VARCHAR) AS detail, 'anchor' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_discriminator_entry v
  JOIN graphql_directive_application va
    ON va.graph_name = v.graph_name AND va.source_name = v.source_name
   AND va.source_line = v.source_line AND va.source_column = v.source_column
 WHERE v.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM poly_member m
                     JOIN graphql_directive_application ca
                       ON ca.graph_name = m.graph_name AND ca.coordinate = m.container_name
                      AND ca.directive_name = 'discriminate'
                    WHERE m.graph_name = va.graph_name AND m.member_type_name = va.coordinate))
UNION ALL
-- A @discriminator value another member of the same discriminated container also writes, at each
-- application, the detail being the container.
SELECT DISTINCT v.graph_name, v.source_name, v.source_line, v.source_column, 'DISCRIMINATOR_DUPLICATE' AS code,
       m.container_name AS detail, 'anchor' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_discriminator_entry v
  JOIN graphql_directive_application va
    ON va.graph_name = v.graph_name AND va.source_name = v.source_name
   AND va.source_line = v.source_line AND va.source_column = v.source_column
  JOIN poly_member m ON m.graph_name = va.graph_name AND m.member_type_name = va.coordinate
  JOIN graphql_directive_application ca
    ON ca.graph_name = m.graph_name AND ca.coordinate = m.container_name AND ca.directive_name = 'discriminate'
  JOIN poly_member m2
    ON m2.graph_name = m.graph_name AND m2.container_name = m.container_name
   AND m2.member_type_name <> m.member_type_name
  JOIN graphql_directive_application va2
    ON va2.graph_name = m2.graph_name AND va2.coordinate = m2.member_type_name
   AND va2.directive_name = 'discriminator'
  JOIN graphitron_ast_discriminator_entry v2
    ON v2.graph_name = va2.graph_name AND v2.source_name = va2.source_name
   AND v2.source_line = va2.source_line AND v2.source_column = va2.source_column
 WHERE v.graph_name = ?1 AND (v2.discriminator_value = v.discriminator_value)
