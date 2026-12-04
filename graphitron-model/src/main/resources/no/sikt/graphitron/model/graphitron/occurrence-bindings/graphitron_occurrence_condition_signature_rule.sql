-- The condition method a field occurrence's table has, and what it takes beside the table and the
-- arguments. A table has one where the field's filter compares a term on it or a @condition is
-- applied there, the field's own on that table or its arguments' and input fields' where their
-- need from that table lands, graphitron_occurrence_filter_condition. It takes the
-- request context where such a @condition fills a parameter from it, the statement's connection
-- where one fills a parameter from the session, and the keys of the batch the statement is built for
-- where one fills a parameter from $parentKeys.
SELECT rb.graph_name,
       rb.coordinate,
       rb.bound,
       MAX(CASE WHEN cp.fill = 'CONTEXT_KEY' THEN 1 ELSE 0 END) = 1 AS takes_context,
       MAX(CASE WHEN cp.fill IN ('SESSION', 'SESSION_MEMBER') THEN 1 ELSE 0 END) = 1 AS takes_session,
       MAX(CASE WHEN cp.fill = 'SOURCE' THEN 1 ELSE 0 END) = 1 AS takes_parent_keys
  FROM graphitron_occurrence_binding_table rb
  JOIN graphitron_occurrence fo ON fo.graph_name = rb.graph_name AND fo.coordinate = rb.coordinate
  LEFT JOIN (
         -- The field's own, on the table it binds.
         SELECT rb.graph_name, rb.coordinate, rb.bound, cc.coordinate AS call_coordinate, cc.call
           FROM graphitron_occurrence_binding_table rb
           JOIN graphitron_occurrence fo ON fo.graph_name = rb.graph_name AND fo.coordinate = rb.coordinate
           JOIN graphitron_occurrence_condition cc
             ON cc.graph_name = rb.graph_name AND cc.coordinate = rb.coordinate AND cc.bound = rb.bound
           JOIN graphitron_occurrence_call_method cm
             ON cm.graph_name = cc.graph_name AND cm.coordinate = cc.coordinate AND cm.call = cc.call
          WHERE rb.graph_name = ?1 AND fo.kind = 'FIELD'
         UNION
         -- Its arguments' and input fields', each where the need from the field's table lands.
         SELECT rb.graph_name, rb.coordinate, rb.bound, cc.coordinate, cc.call
           FROM graphitron_occurrence_binding_table rb
           JOIN graphitron_occurrence fo ON fo.graph_name = rb.graph_name AND fo.coordinate = rb.coordinate
           JOIN graphitron_occurrence co ON co.graph_name = rb.graph_name AND co.field_coordinate = rb.coordinate
           JOIN graphitron_occurrence_filter_condition fc
             ON fc.graph_name = co.graph_name AND fc.coordinate = co.coordinate
            AND fc.table_source_name = rb.table_source_name AND fc.table_schema = rb.table_schema
            AND fc.table_name = rb.table_name
           JOIN graphitron_occurrence_condition cc
             ON cc.graph_name = fc.graph_name AND cc.coordinate = fc.coordinate AND cc.bound = fc.bound
           JOIN graphitron_occurrence_call_method cm
             ON cm.graph_name = cc.graph_name AND cm.coordinate = cc.coordinate AND cm.call = cc.call
          WHERE rb.graph_name = ?1 AND fo.kind = 'FIELD') a
    ON a.graph_name = rb.graph_name AND a.coordinate = rb.coordinate AND a.bound = rb.bound
  LEFT JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = a.graph_name AND cp.coordinate = a.call_coordinate AND cp.call = a.call
 WHERE rb.graph_name = ?1 AND fo.kind = 'FIELD'
   AND (EXISTS (SELECT 1 FROM graphitron_occurrence_condition cc
                  JOIN graphitron_occurrence_call_method cm
                    ON cm.graph_name = cc.graph_name AND cm.coordinate = cc.coordinate AND cm.call = cc.call
                 WHERE cc.graph_name = rb.graph_name AND cc.coordinate = rb.coordinate
                   AND cc.bound = rb.bound)
        OR EXISTS (SELECT 1 FROM graphitron_occurrence co
                     JOIN graphitron_occurrence_filter_condition fc
                       ON fc.graph_name = co.graph_name AND fc.coordinate = co.coordinate
                     JOIN graphitron_occurrence_condition cc
                       ON cc.graph_name = fc.graph_name AND cc.coordinate = fc.coordinate
                      AND cc.bound = fc.bound
                     JOIN graphitron_occurrence_call_method cm
                       ON cm.graph_name = cc.graph_name AND cm.coordinate = cc.coordinate
                      AND cm.call = cc.call
                    WHERE co.graph_name = rb.graph_name AND co.field_coordinate = rb.coordinate
                      AND fc.table_source_name = rb.table_source_name
                      AND fc.table_schema = rb.table_schema AND fc.table_name = rb.table_name)
        OR EXISTS (SELECT 1 FROM graphitron_occurrence o
                     JOIN graphitron_occurrence_filter_term st
                       ON st.graph_name = o.graph_name AND st.coordinate = o.coordinate
                    WHERE o.graph_name = rb.graph_name AND o.field_coordinate = rb.coordinate
                      AND st.table_source_name = rb.table_source_name
                      AND st.table_schema = rb.table_schema AND st.table_name = rb.table_name))
 GROUP BY rb.graph_name, rb.coordinate, rb.bound
