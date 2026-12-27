-- The nodeIdMember rule's claims on the occurrences at the depth ?3, carrying its priority ?2: an
-- argument or input field whose @nodeId names an interface or union needs each member node on a table
-- other than the one its values are rows of, starting there and landing there too, so the route to
-- the member's table is inferred over the one foreign key between them as a single node's is. Only
-- where the values are rows of one table, the need's start, and nothing is written for the route: a
-- member on that table is compared there and needs nothing. These claims sit beside the claims of
-- the rule that takes effect at the occurrence, their target types being the members and no other
-- rule's.
SELECT DISTINCT o.graph_name, o.coordinate, m.member_type_name AS target_type, 'nodeIdMember' AS rule,
       st.table_source_name AS start_source_name, st.table_schema AS start_schema,
       st.table_name AS start_table,
       st.table_source_name AS landing_source_name, st.table_schema AS landing_schema,
       st.table_name AS landing_table,
       CAST(?2 AS INTEGER) AS priority
  FROM graphitron_occurrence o
  JOIN graphitron_binding_claim_container k
    ON k.graph_name = o.graph_name AND k.coordinate = o.element_coordinate
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = k.graph_name AND cl.coordinate = k.coordinate AND cl.kind = k.kind
   AND cl.claimer = k.claimer
  JOIN graphitron_type_member m ON m.graph_name = cl.graph_name AND m.container_name = cl.named
  JOIN graphitron_node n ON n.graph_name = m.graph_name AND n.type_name = m.member_type_name
  JOIN graphitron_tabletype mt ON mt.graph_name = m.graph_name AND mt.type_name = m.member_type_name
  JOIN graphitron_occurrence_source_table st ON st.graph_name = o.graph_name AND st.coordinate = o.coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
   AND NOT (mt.table_source_name = st.table_source_name AND mt.table_schema = st.table_schema
            AND mt.table_name = st.table_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_table s2
                    WHERE s2.graph_name = st.graph_name AND s2.coordinate = st.coordinate
                      AND NOT (s2.table_source_name = st.table_source_name AND s2.table_schema = st.table_schema
                               AND s2.table_name = st.table_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_claim jc
                    WHERE jc.graph_name = o.graph_name AND jc.element_coordinate = o.element_coordinate)
