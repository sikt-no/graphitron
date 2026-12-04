-- The source of each occurrence at the depth ?2: the claim of smallest priority value among the
-- occurrence's claims takes effect, one no claim at the same occurrence outranks. A table source
-- states whether its claim names one table or several.
SELECT DISTINCT c.graph_name, c.coordinate, c.kind, c.rule,
       CASE WHEN c.kind = 'OBJECT' THEN NULL
            WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_source_claim_table t1
                           JOIN graphitron_occurrence_source_claim_table t2
                             ON t2.graph_name = t1.graph_name AND t2.coordinate = t1.coordinate
                            AND t2.rule = t1.rule
                            AND (t2.table_source_name <> t1.table_source_name
                                 OR t2.table_schema <> t1.table_schema OR t2.table_name <> t1.table_name)
                          WHERE t1.graph_name = c.graph_name AND t1.coordinate = c.coordinate
                            AND t1.rule = c.rule)
            THEN 'MANY' ELSE 'ONE' END AS tables
  FROM graphitron_occurrence_source_claim c
  JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
 WHERE c.graph_name = ?1 AND o.depth = ?2
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_claim b
                    WHERE b.graph_name = c.graph_name AND b.coordinate = c.coordinate
                      AND b.priority < c.priority)
