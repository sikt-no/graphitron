-- Each entry of a configured payload a fill reaches, once for the graph: a member of $scope, or the
-- one member of the session handle the spelling names, offered by exactly one accessor whose yield a
-- payload can carry. A configured payload reads nothing else, so its keys are the same at every field.
-- An entry is refused here, and so left out, also where its own payload names its key at another
-- position, or where it is a begin entry whose key the common payload names, the common entry being
-- kept: a refused entry is the payload entry relation minus this one, which every defect arm reads.
SELECT c.graph_name,
       c.payload,
       c.position,
       c.key_name,
       CASE WHEN LEFT(c.bound_to, 7) = '$scope.' THEN 'SCOPE' ELSE 'SESSION_MEMBER' END AS fill,
       CASE WHEN LEFT(c.bound_to, 7) = '$scope.' THEN SUBSTRING(c.bound_to, 8)
            ELSE (SELECT sm.member_name FROM graphitron_spelled_session_member sm
                   WHERE sm.graph_name = c.graph_name AND sm.spelling = c.bound_to) END AS source_path
  FROM store_graph_outbox_payload_entry c
 WHERE c.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM store_graph_outbox_payload_entry d
                    WHERE d.graph_name = c.graph_name AND d.key_name = c.key_name
                      AND ((d.payload = c.payload AND d.position <> c.position)
                           OR (c.payload = 'BEGIN' AND d.payload = 'COMMON')))
   AND ((LEFT(c.bound_to, 7) = '$scope.'
         AND SUBSTRING(c.bound_to, 8) IN (SELECT sc.name FROM graphitron_outbox_scope_member sc))
     OR ((SELECT COUNT(*) FROM graphitron_spelled_session_member sm
            JOIN graphitron_session_handle_member hm
              ON hm.graph_name = sm.graph_name AND hm.member_name = sm.member_name
           WHERE sm.graph_name = c.graph_name AND sm.spelling = c.bound_to) = 1
         AND EXISTS (SELECT 1 FROM graphitron_spelled_session_member sm
                       JOIN graphitron_session_handle_member hm
                         ON hm.graph_name = sm.graph_name AND hm.member_name = sm.member_name
                       JOIN code_read_slot cs
                         ON cs.source_name = hm.source_name AND cs.class_name = hm.class_name
                        AND cs.method_name = hm.method_name AND cs.descriptor = hm.descriptor
                      WHERE sm.graph_name = c.graph_name AND sm.spelling = c.bound_to
                        AND cs.slot_type IN (SELECT class_name FROM graphitron_outbox_carriable_class))))
