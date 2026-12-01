-- The source of each occurrence at the depth ?3: the claim of smallest priority value among the
-- occurrence's claims takes effect, one no claim at the same occurrence outranks.
SELECT DISTINCT c.graph_name, c.coordinate, c.kind, c.rule,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_source_claim c
  JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
 WHERE c.graph_name = ?1 AND o.depth = ?3
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_claim b
                    WHERE b.graph_name = c.graph_name AND b.coordinate = c.coordinate
                      AND b.priority < c.priority)
