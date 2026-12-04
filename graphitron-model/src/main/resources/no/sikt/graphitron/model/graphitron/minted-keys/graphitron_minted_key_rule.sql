-- Federation's entity rule: a node of a federated graph is keyed by its id unless an authored key
-- already spells id, federation needing the entity declaration in the emitted SDL and a
-- node carrying a globally unique id by definition. A node is graphitron_node's, explicit or inferred
-- from the table's node metadata alike, and a graph is federated however it opted in. A stub,
-- @node(resolvable: false), is another subgraph's to resolve, and that subgraph publishes its key. The key
-- comes after every key the author wrote. Decided from the transcription, the node relation and the
-- link, all upstream of the emitted population; the application sets join the element themselves.
-- Each key is numbered by its role's order after every key the author wrote, so two roles minting on
-- one type cannot collide: a node key or an issuing key first, which never share a type, then an
-- accepting key, whose number stays unused below it where neither is minted.
SELECT n.graph_name, n.type_name, 'NODE' AS role, 'id' AS fields, TRUE AS resolvable,
       CAST((SELECT COUNT(*) FROM graphql_directive_application k
              WHERE k.graph_name = n.graph_name AND k.coordinate = n.type_name
                AND k.directive_name = 'key') AS INT) AS ordinal
  FROM graphitron_node n
 WHERE n.graph_name = ?1 AND (n.resolvable
   AND EXISTS (SELECT 1 FROM graphitron_federation_link l WHERE l.graph_name = n.graph_name)
   -- An authored key spelling id is the type's id key, whatever the id binds: federation knows keys,
   -- and a second key spelling id would publish one key twice (the federation-keys ruling in
   -- fact-model.adoc). How it resolves is its binding's. The decode is reached through the
   -- application the corpus honours, at the at sign both share. Positions are dense from zero, so
   -- one selection whose one segment is id is the selection at zero, its segment at zero named id,
   -- with no selection at one and no second segment: each a probe on the entries' whole key.
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                     JOIN graphitron_ast_federation_key_segment_entry g
                       ON g.graph_name = d.graph_name AND g.source_name = d.source_name
                      AND g.source_line = d.source_line AND g.source_column = d.source_column
                      AND g.position = 0 AND g.segment_position = 0 AND g.segment_name = 'id'
                    WHERE d.graph_name = n.graph_name AND d.coordinate = n.type_name
                      AND d.directive_name = 'key'
                      AND NOT EXISTS (SELECT 1 FROM graphitron_ast_federation_key_selection_entry p
                                       WHERE p.graph_name = g.graph_name AND p.source_name = g.source_name
                                         AND p.source_line = g.source_line
                                         AND p.source_column = g.source_column AND p.position = 1)
                      AND NOT EXISTS (SELECT 1 FROM graphitron_ast_federation_key_segment_entry h
                                       WHERE h.graph_name = g.graph_name AND h.source_name = g.source_name
                                         AND h.source_line = g.source_line
                                         AND h.source_column = g.source_column AND h.position = 0
                                         AND h.segment_position = 1)))
UNION ALL
-- @issue: the minted voucher field keys the issuing type, not resolvable here, so a router can reach
-- the other subgraph's entity from this one only through the voucher. Not on a node, which the
-- voucher stage refuses, so the type carries no node key beside it.
SELECT tt.graph_name, tt.type_name, 'ISSUE', v.field_name, FALSE,
       CAST((SELECT COUNT(*) FROM graphql_directive_application k
              WHERE k.graph_name = tt.graph_name AND k.coordinate = tt.type_name
                AND k.directive_name = 'key') AS INT)
  FROM graphitron_voucher_field v
  JOIN graphitron_tabletype tt ON tt.graph_name = v.graph_name AND tt.type_name = v.type_name
 WHERE v.graph_name = ?1 AND (v.role = 'ISSUE'
   AND EXISTS (SELECT 1 FROM graphitron_federation_link l WHERE l.graph_name = tt.graph_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_node n
                    WHERE n.graph_name = tt.graph_name AND n.type_name = tt.type_name))
UNION ALL
-- @accept: the minted voucher field keys the accepting type, resolvable here, beside the key the
-- author wrote, so a router hands this subgraph the voucher it fetched from the issuing one. A node
-- may accept, so its node key and this one are both minted, numbered one apart.
SELECT tt.graph_name, tt.type_name, 'ACCEPT', v.field_name, TRUE,
       CAST((SELECT COUNT(*) FROM graphql_directive_application k
              WHERE k.graph_name = tt.graph_name AND k.coordinate = tt.type_name
                AND k.directive_name = 'key') AS INT) + 1
  FROM graphitron_voucher_field v
  JOIN graphitron_tabletype tt ON tt.graph_name = v.graph_name AND tt.type_name = v.type_name
 WHERE v.graph_name = ?1 AND (v.role = 'ACCEPT'
   AND EXISTS (SELECT 1 FROM graphitron_federation_link l WHERE l.graph_name = tt.graph_name))
