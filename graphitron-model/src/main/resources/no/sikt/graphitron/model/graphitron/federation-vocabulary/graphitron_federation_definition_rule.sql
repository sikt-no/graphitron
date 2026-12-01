SELECT l.graph_name,
       d.name,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_federation_link_import i
                          WHERE i.graph_name = l.graph_name AND i.name = d.name)
            THEN COALESCE((SELECT i.alias FROM graphitron_federation_link_import i
                            WHERE i.graph_name = l.graph_name AND i.name = d.name
                            ORDER BY i.ordinal FETCH FIRST 1 ROW ONLY), d.name)
            ELSE d.unimported_name END AS local_name,
       d.kind,
       d.source_name,
       d.version, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_federation_link l
  JOIN store_graph_source m ON m.graph_name = l.graph_name
  JOIN federation_version_definition d ON d.source_name = m.source_name AND d.version = l.version
 WHERE l.graph_name = ?1
