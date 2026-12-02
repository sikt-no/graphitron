-- Each type once: shared machinery is stated whole by every carrier that wants it.
SELECT DISTINCT m.graph_name,
       m.type_name,
       'MINTED' AS origin,
       'OBJECT' AS kind,
       m.description
  FROM graphitron_type_minted_candidate m
 WHERE m.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_minted_conflict c
                    WHERE c.graph_name = m.graph_name AND c.coordinate = m.type_name)
   -- A mint fills a name no author took.
   AND NOT EXISTS (SELECT 1 FROM graphql_type_element t
                    WHERE t.graph_name = m.graph_name AND t.type_name = m.type_name)
