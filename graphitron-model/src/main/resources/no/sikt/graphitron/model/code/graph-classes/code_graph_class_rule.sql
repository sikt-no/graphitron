-- The graph's entries declaring the name, and none ahead of this one: a lower position, or, where
-- neither has one or both share one, a lower name. The anti-join probes code_class's key with each
-- of the graph's entries, which is a seek per entry rather than a scan.
SELECT g.graph_name,
       c.class_name,
       c.source_name,
       CAST(FALSE AS BOOLEAN) AS is_jooq_record,
       CAST(NULL AS VARCHAR) AS unread_supertype_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM store_graph_source g
  JOIN code_class c ON c.source_name = g.source_name
  LEFT JOIN store_graph_dependency d
    ON d.graph_name = g.graph_name AND d.source_name = g.source_name
 WHERE g.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM store_graph_source ag
                     JOIN code_class ac ON ac.source_name = ag.source_name AND ac.class_name = c.class_name
                     LEFT JOIN store_graph_dependency ad
                       ON ad.graph_name = ag.graph_name AND ad.source_name = ag.source_name
                    WHERE ag.graph_name = g.graph_name AND ag.source_name <> g.source_name
                      AND (COALESCE(ad.position, 2147483647) < COALESCE(d.position, 2147483647)
                           OR (COALESCE(ad.position, 2147483647) = COALESCE(d.position, 2147483647)
                               AND ag.source_name < g.source_name))))
