-- The directives the link brings in, under the names the graph sees them by: a name a document
-- defines stays the document's, which directive-applications has already written.
SELECT f.graph_name,
       SUBSTRING(f.local_name FROM 2) AS directive_name,
       'FEDERATION' AS origin,
       d.repeatable,
       d.description
  FROM graphitron_federation_definition f
  JOIN federation_version_definition d
    ON d.source_name = f.source_name AND d.version = f.version AND d.name = f.name
 WHERE f.graph_name = ?1 AND (f.kind = 'DIRECTIVE'
   AND NOT EXISTS (SELECT 1 FROM graphql_directive g
                    WHERE g.graph_name = f.graph_name
                      AND g.directive_name = SUBSTRING(f.local_name FROM 2)))
