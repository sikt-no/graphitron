-- Each root read of a graph with a tenant column, by the tables it binds: its own, its participants',
-- a discriminated read's joined detail tables among them, or the type a connection carries. A @routine
-- of the query root is a tenant's read whatever tables it binds: its body is opaque, so global tables
-- among them prove nothing, and its rows are read on the tenant its @tenant names.
SELECT p.graph_name,
       p.coordinate,
       CASE WHEN p.kind = 'ROUTINE' THEN 'TENANT'
            WHEN NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_table bt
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
            ELSE 'TENANT' END AS scope
  FROM graphitron_occurrence_producer p
 WHERE p.graph_name = ?1 AND (p.start = 'ROOT'
   AND (p.kind IN ('SELECT', 'LOOKUP')
        OR p.kind = 'ROUTINE'
           AND EXISTS (SELECT 1 FROM graphitron_occurrence o
                         JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
                         JOIN graphql_root_operation ro
                           ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'QUERY'
                        WHERE o.graph_name = p.graph_name AND o.coordinate = p.coordinate))
   AND EXISTS (SELECT 1 FROM store_graph_tenant_column t WHERE t.graph_name = p.graph_name))
