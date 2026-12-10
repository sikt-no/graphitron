SELECT f.graph_name,
       f.local_name AS type_name,
       'FEDERATION' AS origin,
       f.kind,
       d.description
  FROM graphitron_federation_definition f
  JOIN federation_version_definition d
    ON d.source_name = f.source_name AND d.version = f.version AND d.name = f.name
 WHERE f.graph_name = ?1 AND f.kind <> 'DIRECTIVE'
   -- A name an author or the mint holds stays theirs.
   AND NOT EXISTS (SELECT 1 FROM graphitron_type a
                    WHERE a.graph_name = f.graph_name AND a.type_name = f.local_name AND a.origin = 'AUTHORED')
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_minted m
                    WHERE m.graph_name = f.graph_name AND m.type_name = f.local_name)
