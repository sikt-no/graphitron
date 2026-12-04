WITH authored (graph_name, ordinal, name, alias) AS (
SELECT l.graph_name, v.position, i.name, i.alias
  FROM graphitron_federation_link l
  JOIN graphql_ast_applied_argument_entry a
    ON a.graph_name = l.graph_name AND a.source_name = l.source_name
   AND a.parent_line = l.source_line AND a.parent_column = l.source_column
   AND a.name = 'import'
  JOIN graphql_ast_value_entry v
    ON v.graph_name = a.graph_name AND v.source_name = a.source_name
   AND v.holder_line = a.source_line AND v.holder_column = a.source_column
  JOIN graphitron_ast_link_import_entry i
    ON i.graph_name = v.graph_name AND i.source_name = v.source_name
   AND i.source_line = v.source_line AND i.source_column = v.source_column
 WHERE l.graph_name = ?1 AND (l.origin = 'AUTHORED'))
SELECT graph_name,
       ordinal,
       name,
       alias
  FROM authored
 WHERE authored.graph_name = ?1
UNION ALL
-- What graphitron applies itself, the mint and the configuration, that the link's version lets it
-- import and the link does not import already. The library is the one the graph claims. Driven from
-- the version's imports, a few dozen, each matched against the names graphitron applies itself, read
-- once. After every authored import, in name order: placed by how many such names come before it.
SELECT d.graph_name,
       CAST(COALESCE((SELECT MAX(w.ordinal) + 1 FROM authored w WHERE w.graph_name = d.graph_name), 0)
            + (SELECT COUNT(DISTINCT e.name)
                 FROM graphitron_federation_link el
                 JOIN store_graph_source em ON em.graph_name = el.graph_name
                 JOIN federation_version_import e
                   ON e.source_name = em.source_name AND e.version = el.version
                WHERE el.graph_name = ?1 AND el.graph_name = d.graph_name AND e.name < d.name
                  AND e.name IN (SELECT '@' || a.directive_name
                                   FROM graphitron_directive_application a
                                  WHERE a.graph_name = ?1 AND a.origin IN ('MINTED', 'CONFIGURED'))
                  AND NOT EXISTS (SELECT 1 FROM authored w
                                   WHERE w.graph_name = el.graph_name AND w.name = e.name)) AS INT) AS ordinal,
       d.name,
       CAST(NULL AS VARCHAR) AS alias
  FROM (SELECT DISTINCT l.graph_name, f.name
          FROM graphitron_federation_link l
          JOIN store_graph_source m ON m.graph_name = l.graph_name
          JOIN federation_version_import f
            ON f.source_name = m.source_name AND f.version = l.version
         WHERE l.graph_name = ?1 AND (f.name IN (SELECT '@' || a.directive_name
                                      FROM graphitron_directive_application a
                                     WHERE a.graph_name = ?1 AND a.origin IN ('MINTED', 'CONFIGURED'))
           AND NOT EXISTS (SELECT 1 FROM authored w
                            WHERE w.graph_name = l.graph_name AND w.name = f.name))) d
 WHERE d.graph_name = ?1
