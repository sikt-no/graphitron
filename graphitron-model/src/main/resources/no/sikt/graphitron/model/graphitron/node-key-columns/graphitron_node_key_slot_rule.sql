-- A constructed node's key: the slots its @node(keyColumns:) names, in the order written, of the record
-- the @construct returning it builds. A slot resolves against no table, so each entry is the slot as
-- written, and the row carries no copy of its spelling, which a reader joins from the entry; whether a construct fills it, and with what Java type, is the component's to say, and a key
-- slot no construct fills is NODE_KEY_SLOT_UNFILLED. A constructed node writing no keyColumns has no key
-- slots, and is NODE_CONSTRUCTED_KEY_MISSING at its @node.
SELECT ke.graph_name,
       ke.type_name,
       ke.position,
       'SLOT' AS source
  FROM graphitron_node_key_written ke
 WHERE ke.graph_name = ?1 AND ke.backing = 'CONSTRUCTED'
