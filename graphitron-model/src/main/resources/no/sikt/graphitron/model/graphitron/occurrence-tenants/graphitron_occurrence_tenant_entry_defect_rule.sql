-- Tenant defect rule: the rows the occurrence-tenants stage writes into graphitron_entry_defect from
-- the pairs, the directive applications and the bindings it has just written. For example
-- $tenant: input.org beside @tenant on input.code, for one call, gives one TENANT_NAMED_TWICE row at
-- the pair, and @tenant on an Int under a String tenant column one TENANT_VALUE_TYPE_DISAGREES row at
-- the @tenant.
-- A call a $tenant pair and a @tenant name different values for, at the pair. The detail is the
-- marked argument or input field.
WITH argmapping (graph_name, coordinate, call_coordinate, call, source_name, source_line, source_column) AS (
  SELECT l.graph_name, l.landing_coordinate, l.call_coordinate, c.call, pr.source_name, pr.source_line,
         pr.source_column
    FROM graphitron_argmapping_landing l
    JOIN graphitron_argmapping_pair pr
      ON pr.graph_name = l.graph_name AND pr.coordinate = l.coordinate
     AND pr.directive_name = l.directive_name AND pr.ordinal = l.ordinal AND pr.owner = l.owner
     AND pr.target_kind = l.target_kind AND pr.target_name = l.target_name
    JOIN graphitron_occurrence_call c
      ON c.graph_name = l.graph_name AND c.coordinate = l.call_coordinate AND c.call_kind = 'SERVICE'
   WHERE l.graph_name = ?1
     AND l.target_kind = 'TENANT' AND l.directive_name = 'service' AND l.owner = 'service'
),
directive (graph_name, coordinate, element_coordinate, call_coordinate, call, source_name, source_line,
           source_column) AS (
  SELECT o.graph_name, o.coordinate, o.element_coordinate, c.coordinate, c.call, da.source_name,
         da.source_line, da.source_column
    FROM graphql_directive_application da
    JOIN graphitron_occurrence o
      ON o.graph_name = da.graph_name AND o.element_coordinate = da.coordinate
     AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
    JOIN graphitron_occurrence_call c
      ON c.graph_name = o.graph_name AND c.coordinate = o.field_coordinate AND c.call_kind = 'SERVICE'
   WHERE da.graph_name = ?1 AND da.directive_name = 'tenant'
)
SELECT a.graph_name, a.source_name, a.source_line, a.source_column, 'TENANT_NAMED_TWICE' AS code,
       MIN(d.element_coordinate) AS detail, 'occurrence-tenants' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM argmapping a
  JOIN directive d
    ON d.graph_name = a.graph_name AND d.call_coordinate = a.call_coordinate AND d.call = a.call
   AND d.coordinate <> a.coordinate
 WHERE a.graph_name = ?1
 GROUP BY a.graph_name, a.source_name, a.source_line, a.source_column
UNION ALL
-- A value read as the tenant whose scalar arrives as another class than the tenant column's, or which
-- is an input object, whose value is a map no tenant key is, at what the author wrote. The detail names
-- both classes, or the input object and the column's class.
SELECT x.graph_name, x.source_name, x.source_line, x.source_column, 'TENANT_VALUE_TYPE_DISAGREES',
       MIN(x.value_class || ' where the tenant column is ' || x.tenant_class), 'occurrence-tenants',
       CAST(?2 AS TIMESTAMP)
  FROM (SELECT b.graph_name, COALESCE(a.source_name, d.source_name) AS source_name,
               COALESCE(a.source_line, d.source_line) AS source_line,
               COALESCE(a.source_column, d.source_column) AS source_column,
               CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN 'the input object ' || it.type_name
                    ELSE it.java_class END AS value_class,
               k.binding_type AS tenant_class
          FROM graphitron_occurrence_binding_tenant b
          JOIN graphitron_occurrence_input_type it
            ON it.graph_name = b.graph_name AND it.coordinate = b.coordinate
          -- The tenant key's type, off the graph's tenant column; where those disagree the
          -- configuration is at fault, which is not this rule's to say.
          JOIN (SELECT tc.graph_name, MIN(sc2.binding_type) AS binding_type
                  FROM graphitron_tenant_column tc
                  JOIN sql_column sc2
                    ON sc2.source_name = tc.source_name AND sc2.table_schema = tc.table_schema
                   AND sc2.table_name = tc.table_name AND sc2.column_name = tc.column_name
                 WHERE tc.graph_name = ?1
                 GROUP BY tc.graph_name
                HAVING COUNT(DISTINCT sc2.binding_type) = 1) k
            ON k.graph_name = b.graph_name
          LEFT JOIN argmapping a
            ON b.origin = 'ARGMAPPING' AND a.graph_name = b.graph_name AND a.coordinate = b.coordinate
           AND a.call_coordinate = b.call_coordinate AND a.call = b.call
          LEFT JOIN directive d
            ON b.origin = 'DIRECTIVE' AND d.graph_name = b.graph_name AND d.coordinate = b.coordinate
           AND d.call_coordinate = b.call_coordinate AND d.call = b.call
         WHERE b.graph_name = ?1 AND b.key_position IS NULL) x
-- A scalar whose class is unknown is not judged here, its own rule says so; nor is an enum, whose
-- class is its binding's.
 WHERE x.value_class <> x.tenant_class AND x.source_name IS NOT NULL
 GROUP BY x.graph_name, x.source_name, x.source_line, x.source_column
UNION ALL
-- An argument or input field written @tenant and read by a field that is not a root @service, at the
-- @tenant: a child service runs on its parent's tenant, and a query binds it through @field(name:)
-- on the tenant column. The detail is the first such field, as declared.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column, 'TENANT_SITE_UNSUPPORTED',
       MIN(fo.element_coordinate), 'occurrence-tenants', CAST(?2 AS TIMESTAMP)
  FROM graphql_directive_application da
  JOIN graphitron_occurrence o
    ON o.graph_name = da.graph_name AND o.element_coordinate = da.coordinate
   AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
  JOIN graphitron_occurrence fo ON fo.graph_name = o.graph_name AND fo.coordinate = o.field_coordinate
 WHERE da.graph_name = ?1 AND da.directive_name = 'tenant'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call c
                     JOIN graphitron_occurrence_producer op
                       ON op.graph_name = c.graph_name AND op.coordinate = c.coordinate
                      AND op.start = 'ROOT'
                    WHERE c.graph_name = o.graph_name AND c.coordinate = o.field_coordinate
                      AND c.call_kind = 'SERVICE')
   -- With no tenant column nothing routes by it anywhere, which TENANT_ROUTES_NOTHING says.
   AND EXISTS (SELECT 1 FROM store_graph_tenant_column t WHERE t.graph_name = da.graph_name)
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
-- An argument or input field written both @tenant and @nodeId, at the @tenant: the decoded id already
-- names its tenant, so the marker says nothing the key does not.
SELECT t.graph_name, t.source_name, t.source_line, t.source_column, 'TENANT_MARKER_BESIDE_NODE_ID',
       CAST(NULL AS VARCHAR), 'occurrence-tenants', CAST(?2 AS TIMESTAMP)
  FROM graphql_directive_application t
 WHERE t.graph_name = ?1 AND t.directive_name = 'tenant'
   AND EXISTS (SELECT 1 FROM graphql_directive_application n
                WHERE n.graph_name = t.graph_name AND n.coordinate = t.coordinate
                  AND n.directive_name = 'nodeId')
UNION ALL
-- A value read as the tenant that fills a member of a jOOQ record, at what the author wrote: a record
-- field writes its table's column, and the member bound to the tenant column with @field(name:)
-- already names the call's tenant as a record column slot. The detail is the record's table.
SELECT x.graph_name, x.source_name, x.source_line, x.source_column, 'TENANT_MARKER_ON_RECORD_MEMBER',
       MIN(x.record_table), 'occurrence-tenants', CAST(?2 AS TIMESTAMP)
  FROM (SELECT b.graph_name, COALESCE(a.source_name, d.source_name) AS source_name,
               COALESCE(a.source_line, d.source_line) AS source_line,
               COALESCE(a.source_column, d.source_column) AS source_column, bc.record_table
          FROM graphitron_occurrence_binding_tenant b
          JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
          JOIN graphitron_occurrence_built_class bc
            ON bc.graph_name = o.graph_name AND bc.coordinate = o.parent_coordinate
           AND bc.record_table IS NOT NULL
          -- With no tenant column nothing routes by it anywhere, which TENANT_ROUTES_NOTHING says.
          JOIN store_graph_tenant_column t ON t.graph_name = b.graph_name
          LEFT JOIN argmapping a
            ON b.origin = 'ARGMAPPING' AND a.graph_name = b.graph_name AND a.coordinate = b.coordinate
           AND a.call_coordinate = b.call_coordinate AND a.call = b.call
          LEFT JOIN directive d
            ON b.origin = 'DIRECTIVE' AND d.graph_name = b.graph_name AND d.coordinate = b.coordinate
           AND d.call_coordinate = b.call_coordinate AND d.call = b.call
         WHERE b.graph_name = ?1 AND o.kind = 'INPUT_FIELD') x
 WHERE x.source_name IS NOT NULL
 GROUP BY x.graph_name, x.source_name, x.source_line, x.source_column
