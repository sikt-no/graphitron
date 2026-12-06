-- What the author imports, as the graph's authored link writes it.
SELECT w.graph_name,
       w.ordinal,
       i.name,
       i.alias
  FROM graphitron_federation_link_authored_import w
  JOIN graphitron_ast_link_import_entry i
    ON i.graph_name = w.graph_name AND i.source_name = w.source_name
   AND i.source_line = w.source_line AND i.source_column = w.source_column
 WHERE w.graph_name = ?1
UNION ALL
-- What graphitron applies itself, the mint and the configuration, that the link's version lets it
-- import and the link does not import already. The library is the one the graph claims. Driven from
-- the version's imports, a few dozen, each matched against the names graphitron applies itself, read
-- once. After every authored import, in name order: placed by how many such names come before it.
-- The authored list is read whole, once per statement, rather than probed per name.
SELECT d.graph_name,
       CAST(COALESCE((SELECT MAX(w.ordinal) + 1 FROM graphitron_federation_link_authored_import w
                       WHERE w.graph_name = ?1), 0)
            + (SELECT COUNT(DISTINCT e.name)
                 FROM graphitron_federation_link el
                 JOIN store_graph_source em ON em.graph_name = el.graph_name
                 JOIN federation_version_import e
                   ON e.source_name = em.source_name AND e.version = el.version
                WHERE el.graph_name = ?1 AND el.graph_name = d.graph_name AND e.name < d.name
                  AND e.name IN (SELECT '@' || a.directive_name
                                   FROM graphitron_directive_application a
                                  WHERE a.graph_name = ?1 AND a.origin IN ('MINTED', 'CONFIGURED'))
                  AND e.name NOT IN (SELECT ai.name
                                       FROM graphitron_federation_link_authored_import w
                                       JOIN graphitron_ast_link_import_entry ai
                                         ON ai.graph_name = w.graph_name AND ai.source_name = w.source_name
                                        AND ai.source_line = w.source_line AND ai.source_column = w.source_column
                                      WHERE w.graph_name = ?1)) AS INT) AS ordinal,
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
           AND f.name NOT IN (SELECT ai.name
                                FROM graphitron_federation_link_authored_import w
                                JOIN graphitron_ast_link_import_entry ai
                                  ON ai.graph_name = w.graph_name AND ai.source_name = w.source_name
                                 AND ai.source_line = w.source_line AND ai.source_column = w.source_column
                               WHERE w.graph_name = ?1))) d
 WHERE d.graph_name = ?1
