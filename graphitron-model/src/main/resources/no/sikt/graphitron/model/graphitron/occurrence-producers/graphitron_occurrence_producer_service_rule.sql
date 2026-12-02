-- Service call rule: the rows the occurrence-producers stage writes into graphitron_occurrence_producer_service.
-- A SERVICE producer's call, its method in graphitron_occurrence_call_method, where it is an
-- instance method the constructor its object is made with, and whether its outcome claims
-- validation: a member of its outcome's errors field is an @error with a VALIDATION handler, and
-- whether it owns its transactions: the @service the call came from says transactionControl: SERVICE,
-- read through the call's directive application; NULL, the author writing nothing, is false.
SELECT p.graph_name,
       p.coordinate,
       p.kind,
       c.call,
       c.call_kind,
       h.constructor_source_name,
       h.constructor_class_name,
       h.constructor_descriptor,
       EXISTS (SELECT 1 FROM graphitron_producer_outcome po
                 JOIN graphitron_errors_field ef
                   ON ef.graph_name = po.graph_name AND ef.type_name = po.outcome_type_name
                  AND ef.field_name = po.errors_field_name
                 JOIN graphitron_type_member m ON m.graph_name = ef.graph_name AND m.container_name = ef.container_name
                 JOIN graphql_directive_application da
                   ON da.graph_name = m.graph_name AND da.coordinate = m.member_type_name
                  AND da.directive_name = 'error'
                 JOIN graphitron_ast_error_handler_entry eh
                   ON eh.graph_name = da.graph_name AND eh.source_name = da.source_name
                  AND eh.application_line = da.source_line AND eh.application_column = da.source_column
                  AND eh.handler = 'VALIDATION'
                WHERE po.graph_name = f.graph_name AND po.type_name = f.type_name
                  AND po.field_name = f.field_name) AS validates,
       EXISTS (SELECT 1 FROM graphitron_directive_application da
                 JOIN graphitron_ast_service_entry se
                   ON se.graph_name = da.graph_name AND se.source_name = da.source_name
                  AND se.source_line = da.source_line AND se.source_column = da.source_column
                WHERE da.graph_name = c.graph_name AND da.coordinate = c.application_coordinate
                  AND da.directive_name = c.application_directive AND da.ordinal = c.application_ordinal
                  AND se.transaction_control = 'SERVICE') AS owns_transactions,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_occurrence_call c
    ON c.graph_name = p.graph_name AND c.coordinate = p.coordinate AND c.call = 'producer'
  LEFT JOIN graphitron_service_holder h
    ON h.graph_name = f.graph_name AND h.type_name = f.type_name AND h.field_name = f.field_name
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE'
