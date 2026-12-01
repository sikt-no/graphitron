-- A nullable list of a union or an interface with members, every one of them @error, or of one
-- @error type itself. A field whose element is or lists an @error type and falls short of this is a
-- defect where it was written.
-- A nullable list of a union or an interface with members, every one of them @error, or of one
-- @error type itself. A field whose element is or lists an @error type and falls short of this is a
-- defect where it was written.
SELECT f.graph_name,
       f.type_name,
       f.field_name,
       f.named_type AS container_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_field f
 WHERE f.graph_name = ?1 AND (f.is_list AND NOT f.non_null
   AND ((EXISTS (SELECT 1 FROM graphitron_type_member pm
                  WHERE pm.graph_name = f.graph_name AND pm.container_name = f.named_type)
         AND NOT EXISTS (SELECT 1 FROM graphitron_type_member pm
                          WHERE pm.graph_name = f.graph_name AND pm.container_name = f.named_type
                            AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application d
                                             WHERE d.graph_name = pm.graph_name
                                               AND d.coordinate = pm.member_type_name
                                               AND d.directive_name = 'error')))
        OR EXISTS (SELECT 1 FROM graphitron_directive_application d
                    WHERE d.graph_name = f.graph_name
                      AND d.coordinate = f.named_type
                      AND d.directive_name = 'error')))
