-- Which node a @construct builds a node id at an argument or input field names, in the shape
-- graphitron_occurrence_node_id_type_constructed stores: @nodeId(typeName:) naming such a node. An id
-- of one is taken in only by developer code, so it is decided only where it is taken in and binds no
-- table.
SELECT o.graph_name,
       o.coordinate,
       cl.named AS node_type_name,
       'CONSTRUCTED' AS backing
  FROM graphitron_occurrence o
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
   AND cl.kind = 'NODE_ID'
  JOIN graphitron_node_constructed n
    ON n.graph_name = cl.graph_name AND n.type_name = cl.named
 WHERE o.graph_name = ?1 AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
