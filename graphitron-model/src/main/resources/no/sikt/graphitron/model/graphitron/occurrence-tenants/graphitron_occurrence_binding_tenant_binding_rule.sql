-- Tenant binding rule, the supertype's rows: the TENANT binding of each value an author names a
-- call's tenant by, written into graphitron_occurrence_binding ahead of the subtype from
-- graphitron_occurrence_binding_tenant_rule's query with the select list cut to the binding's
-- columns. For example Mutation.rate(input.org:) bound under Mutation.rate producer tenant.
-- A $tenant pair of a @service's argMapping, where its path lands under the call's occurrence.
WITH argmapping (graph_name, coordinate, call_coordinate, call) AS (
  SELECT l.graph_name, l.landing_coordinate, l.call_coordinate, c.call
    FROM graphitron_argmapping_landing l
    JOIN graphitron_occurrence_call c
      ON c.graph_name = l.graph_name AND c.coordinate = l.call_coordinate AND c.call_kind = 'SERVICE'
   WHERE l.graph_name = ?1
     AND l.target_kind = 'TENANT' AND l.directive_name = 'service' AND l.owner = 'service'
),
-- An argument or input field written @tenant, under the root @service call of the field it is read
-- by. One also written @nodeId binds nothing: its decoded id names the tenant, and the marker is
-- refused; nor does one a child service reads, which runs on its parent's tenant.
directive (graph_name, coordinate, call_coordinate, call) AS (
  SELECT o.graph_name, o.coordinate, c.coordinate, c.call
    FROM graphql_directive_application da
    JOIN graphitron_occurrence o
      ON o.graph_name = da.graph_name AND o.element_coordinate = da.coordinate
     AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
    JOIN graphitron_occurrence_call c
      ON c.graph_name = o.graph_name AND c.coordinate = o.field_coordinate AND c.call_kind = 'SERVICE'
    JOIN graphitron_occurrence_producer op
      ON op.graph_name = c.graph_name AND op.coordinate = c.coordinate AND op.start = 'ROOT'
   WHERE da.graph_name = ?1 AND da.directive_name = 'tenant'
     AND NOT EXISTS (SELECT 1 FROM graphql_directive_application n
                      WHERE n.graph_name = da.graph_name AND n.coordinate = da.coordinate
                        AND n.directive_name = 'nodeId')
),
-- A call the two forms name different values for: neither names its tenant, and the defect says so.
named_twice (graph_name, call_coordinate, call) AS (
  SELECT DISTINCT a.graph_name, a.call_coordinate, a.call
    FROM argmapping a
    JOIN directive d
      ON d.graph_name = a.graph_name AND d.call_coordinate = a.call_coordinate AND d.call = a.call
     AND d.coordinate <> a.coordinate
)
SELECT a.graph_name,
       a.coordinate,
       a.call_coordinate || ' ' || a.call || ' tenant' AS bound,
       'TENANT' AS kind,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM argmapping a
 WHERE a.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM named_twice t
                    WHERE t.graph_name = a.graph_name AND t.call_coordinate = a.call_coordinate
                      AND t.call = a.call)
UNION ALL
SELECT d.graph_name, d.coordinate, d.call_coordinate || ' ' || d.call || ' tenant', 'TENANT',
       CAST(?2 AS TIMESTAMP)
  FROM directive d
 WHERE d.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM named_twice t
                    WHERE t.graph_name = d.graph_name AND t.call_coordinate = d.call_coordinate
                      AND t.call = d.call)
   AND NOT EXISTS (SELECT 1 FROM argmapping a
                    WHERE a.graph_name = d.graph_name AND a.coordinate = d.coordinate
                      AND a.call_coordinate = d.call_coordinate AND a.call = d.call)
