-- The minted-keys stage's refusals: a voucher marker in a graph with no federation link, since a
-- voucher only makes sense where a router plans across subgraphs and the key it is reached by needs
-- the link. Reported at the marker.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, 'VOUCHER_WITHOUT_FEDERATION_LINK' AS code,
       d.coordinate AS detail, 'minted-keys' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphql_directive_application d
 WHERE d.graph_name = ?1 AND (d.directive_name IN ('issue', 'accept')
   AND NOT EXISTS (SELECT 1 FROM graphitron_federation_link l WHERE l.graph_name = d.graph_name))
