-- Each field occurrence that encodes another subgraph's node id, and the typeId it encodes under: an
-- output field claiming @nodeId(typeId:, keyColumns:), with no @reference, bound at the table its
-- parent's row is read from, where every keyColumns element names exactly one column of that table.
-- A key with an element that resolves to nothing would pack a different id, so the occurrence is
-- left unbound and the element is reported where it was written. The typeId is the claim's, which is
-- the typeId: the author wrote. The FOREIGN_NODE_ID binding each row hangs under is derived from
-- these rows once staged, and the key columns are written under them once both are merged. Under a
-- @construct each key slot is filled by the pair its mapping names, the arm below, and never by a
-- parent column of the slot's spelling.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       n.landing_schema || '.' || n.landing_table AS bound,
       'FOREIGN_NODE_ID' AS kind,
       cl.named AS type_id
  FROM graphitron_occurrence o
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
   AND cl.kind = 'FOREIGN_NODE_ID'
   -- Written beside typeName:, the two claims conflict and neither form is this one's to bind.
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = cl.graph_name AND x.coordinate = cl.coordinate
                      AND x.kind <> 'FOREIGN_NODE_ID')
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD' AND n.landing_table IS NOT NULL
   -- Its key columns are the element's slots, one per keyColumns element.
   AND EXISTS (SELECT 1 FROM graphitron_element_slot s
                WHERE s.graph_name = o.graph_name AND s.coordinate = o.element_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_element_slot s
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.element_coordinate
                      AND NOT EXISTS (SELECT 1 FROM sql_column_spelling c
                                       WHERE c.source_name = n.landing_source_name
                                         AND c.table_schema = n.landing_schema
                                         AND c.table_name = n.landing_table
                                         AND c.spelling_upper = UPPER(s.spelling) AND c.reach = 1))
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                    WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                      AND d.directive_name = 'reference')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence po
                     JOIN graphql_directive_application d
                       ON d.graph_name = po.graph_name AND d.coordinate = po.element_coordinate
                      AND d.directive_name = 'construct'
                    WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate)
UNION ALL
-- A foreign node id field under a @construct: bound at the table its parent's row is read from where
-- every key slot is filled by a pair of the construct's mapping, as graphitron_construct_slot pairs
-- them, whose one-name path in the parent's row names exactly one column of that table.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       n.landing_schema || '.' || n.landing_table,
       'FOREIGN_NODE_ID',
       cl.named
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence po
    ON po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
   AND cl.kind = 'FOREIGN_NODE_ID'
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
 WHERE o.graph_name = ?1 AND (o.kind = 'FIELD' AND n.landing_table IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = cl.graph_name AND x.coordinate = cl.coordinate
                      AND x.kind <> 'FOREIGN_NODE_ID')
   AND EXISTS (SELECT 1 FROM graphql_directive_application d
                WHERE d.graph_name = po.graph_name AND d.coordinate = po.element_coordinate
                  AND d.directive_name = 'construct')
   AND EXISTS (SELECT 1 FROM graphitron_element_slot s
                WHERE s.graph_name = o.graph_name AND s.coordinate = o.element_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_element_slot s
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.element_coordinate
                      AND NOT EXISTS (SELECT 1 FROM graphitron_construct_slot cs
                                        JOIN graphitron_argmapping_pair p
                                          ON p.graph_name = cs.graph_name AND p.coordinate = cs.coordinate
                                         AND p.directive_name = cs.directive_name AND p.ordinal = cs.ordinal
                                         AND p.owner = cs.owner AND p.target_kind = cs.target_kind
                                         AND p.target_name = cs.target_name
                                        JOIN sql_column_spelling c
                                          ON c.source_name = n.landing_source_name
                                         AND c.table_schema = n.landing_schema
                                         AND c.table_name = n.landing_table
                                         AND c.spelling_upper = UPPER(p.path_head) AND c.reach = 1
                                       WHERE cs.graph_name = s.graph_name AND cs.coordinate = po.element_coordinate
                                         AND cs.element_coordinate = s.coordinate AND cs.position = s.position
                                         AND p.context = 'ROW' AND p.path_segments = 1)))
