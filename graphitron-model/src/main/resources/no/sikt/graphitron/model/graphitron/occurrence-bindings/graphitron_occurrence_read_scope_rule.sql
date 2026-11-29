-- Each root read of a graph with a tenant column, by the tables it binds: its own, its participants',
-- a discriminated read's joined detail tables among them, or the type a connection carries.
SELECT p.graph_name,
       p.coordinate,
       CASE WHEN NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_table bt
                               JOIN graphitron_tenant_column tc
                                 ON tc.graph_name = bt.graph_name AND tc.source_name = bt.table_source_name
                                AND tc.table_schema = bt.table_schema AND tc.table_name = bt.table_name
                              WHERE bt.graph_name = p.graph_name AND bt.coordinate = p.coordinate)
              THEN 'GLOBAL'
            WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_binding_table bt
                          WHERE bt.graph_name = p.graph_name AND bt.coordinate = p.coordinate
                            AND NOT EXISTS (SELECT 1 FROM graphitron_tenant_column tc
                                             WHERE tc.graph_name = bt.graph_name
                                               AND tc.source_name = bt.table_source_name
                                               AND tc.table_schema = bt.table_schema
                                               AND tc.table_name = bt.table_name))
              THEN 'ACROSS'
            ELSE 'TENANT' END AS scope,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_producer p
 WHERE p.graph_name = ?1 AND (p.start = 'ROOT' AND p.kind IN ('SELECT', 'LOOKUP')
   AND EXISTS (SELECT 1 FROM store_graph_tenant_column t WHERE t.graph_name = p.graph_name))
