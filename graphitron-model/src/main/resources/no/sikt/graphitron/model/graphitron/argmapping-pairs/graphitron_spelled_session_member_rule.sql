-- The member of the session handle each written $session.<member> names, once per spelling: what
-- follows $session. on the right-hand side of an argMapping entry, or of an entry of the configured
-- outbox payload, which is no argMapping pair. A deeper path is refused where the sigil is scanned,
-- so the member is everything after the dot.
SELECT DISTINCT s.graph_name, s.spelling, SUBSTRING(s.spelling, 10) AS member_name
  FROM (SELECT p.graph_name, p.bound_to
          FROM graphitron_ast_argmapping_pair_entry p
         WHERE p.graph_name = ?1 AND LEFT(p.bound_to, 9) = '$session.'
        UNION ALL
        SELECT c.graph_name, c.bound_to
          FROM store_graph_outbox_payload_entry c
         WHERE c.graph_name = ?1 AND LEFT(c.bound_to, 9) = '$session.')
       s (graph_name, spelling)
 WHERE s.graph_name = ?1
