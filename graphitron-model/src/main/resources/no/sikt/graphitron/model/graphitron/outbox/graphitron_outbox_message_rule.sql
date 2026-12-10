-- The outcome is the written one, else SUCCESS, and the event the written one, else the outcome's
-- default, so the duplicate-event rule judges a defaulted ERROR event as it does a written one: a
-- BEGIN message's default is the configured begin event, else the coordinate followed by .begin. An
-- outcome that is no value is no message; the directive's own argument type refuses it.
-- Where it is written follows from the outcome and from whether the field's service producer owns
-- its transactions: a BEGIN message first in the field's transaction, or first in each transaction
-- a service that owns its transactions opens; an ERROR message after the field; a SUCCESS message in
-- each transaction a service that owns its transactions commits, any other in the field's own. The
-- context rule decides a configured begin message's placement and event the same way, so a change
-- to either is made in both rules.
SELECT a.graph_name,
       a.coordinate,
       a.directive_name,
       a.ordinal,
       COALESCE(e.outcome_ref, 'SUCCESS') AS outcome,
       COALESCE(e.event_ref,
                CASE WHEN e.outcome_ref = 'ERROR' THEN a.coordinate || '.failed'
                     WHEN e.outcome_ref = 'BEGIN' THEN COALESCE(b.event, a.coordinate || '.begin')
                     ELSE a.coordinate END) AS event,
       a.source_name,
       a.source_line,
       a.source_column,
       CASE WHEN oc.coordinate IS NOT NULL THEN a.graph_name END AS occurrence_graph_ref,
       oc.coordinate AS occurrence_coordinate_ref,
       CASE WHEN COALESCE(e.outcome_ref, 'SUCCESS') = 'ERROR' THEN 'AFTER_FIELD'
            WHEN e.outcome_ref = 'BEGIN' AND ps.owns_transactions THEN 'TRANSACTION_START'
            WHEN e.outcome_ref = 'BEGIN' THEN 'BEFORE_WRITE'
            WHEN ps.owns_transactions THEN 'SERVICE_COMMIT'
            ELSE 'FIELD_TRANSACTION' END AS written_in
  FROM graphql_directive_application a
  JOIN graphql_field_element f ON f.graph_name = a.graph_name AND f.coordinate = a.coordinate
  JOIN graphitron_ast_outbox_entry e
    ON e.graph_name = a.graph_name AND e.source_name = a.source_name
   AND e.source_line = a.source_line AND e.source_column = a.source_column
  LEFT JOIN store_graph_outbox_begin b ON b.graph_name = a.graph_name
  LEFT JOIN graphitron_occurrence oc ON oc.graph_name = a.graph_name AND oc.coordinate = a.coordinate
  LEFT JOIN graphitron_occurrence_producer_service ps
    ON ps.graph_name = oc.graph_name AND ps.coordinate = oc.coordinate
 WHERE a.graph_name = ?1 AND (a.directive_name = 'outbox'
   AND COALESCE(e.outcome_ref, 'SUCCESS') IN ('BEGIN', 'SUCCESS', 'ERROR'))
