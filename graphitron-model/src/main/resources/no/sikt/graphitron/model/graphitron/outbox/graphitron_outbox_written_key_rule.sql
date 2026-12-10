-- Each key a message's payload names, once, with the entry that writes it: an entry of the
-- @outbox's own mapping no earlier entry of that mapping binds the same key at.
SELECT m.graph_name,
       m.coordinate,
       m.ordinal,
       p.target_name AS key_name,
       'MESSAGE' AS origin,
       p.position,
       p.bound_to
  FROM graphitron_outbox_message m
  JOIN graphitron_argmapping_site s
    ON s.graph_name = m.graph_name AND s.directive_name = 'outbox'
   AND s.coordinate = m.coordinate AND s.ordinal = m.ordinal
  JOIN graphitron_ast_argmapping_pair_entry p
    ON p.graph_name = s.graph_name AND p.source_name = s.source_name
   AND p.source_line = s.source_line AND p.source_column = s.source_column AND p.target_kind = 'NAME'
 WHERE m.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_argmapping_site bs
                    JOIN graphitron_ast_argmapping_pair_entry bp
                      ON bp.graph_name = bs.graph_name AND bp.source_name = bs.source_name
                     AND bp.source_line = bs.source_line AND bp.source_column = bs.source_column
                   WHERE bs.graph_name = m.graph_name AND bs.directive_name = 'outbox'
                     AND bs.coordinate = m.coordinate AND bs.ordinal = m.ordinal
                     AND bp.target_kind = 'NAME' AND bp.target_name = p.target_name
                     AND bp.position < p.position))
UNION ALL
-- Or an entry of the configured common payload, listed as written at each message, whose key the message's own mapping
-- does not bind and no earlier common entry names.
SELECT m.graph_name, m.coordinate, m.ordinal, c.key_name, 'COMMON', c.position, c.bound_to
  FROM graphitron_outbox_message m
  -- Outer, so the message drives and each probes the handful of common entries; inner, the
  -- planner drives from the entries and reads the graph's messages once for each.
  LEFT JOIN store_graph_outbox_payload_entry c ON c.graph_name = m.graph_name AND c.payload = 'COMMON'
 WHERE m.graph_name = ?1 AND (c.key_name IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_site bs
                    JOIN graphitron_ast_argmapping_pair_entry bp
                      ON bp.graph_name = bs.graph_name AND bp.source_name = bs.source_name
                     AND bp.source_line = bs.source_line AND bp.source_column = bs.source_column
                   WHERE bs.graph_name = m.graph_name AND bs.directive_name = 'outbox'
                     AND bs.coordinate = m.coordinate AND bs.ordinal = m.ordinal
                     AND bp.target_kind = 'NAME' AND bp.target_name = c.key_name)
   AND NOT EXISTS (SELECT 1 FROM store_graph_outbox_payload_entry bc
                    WHERE bc.graph_name = c.graph_name AND bc.payload = 'COMMON' AND bc.key_name = c.key_name
                      AND bc.position < c.position))
