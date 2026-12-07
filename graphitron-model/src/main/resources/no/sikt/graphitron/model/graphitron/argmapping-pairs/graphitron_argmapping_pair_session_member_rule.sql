-- The member of the session handle each pair names, read off the pairs this stage has just merged:
-- what follows $session. on a pair's right-hand side. A deeper path is refused where the sigil is
-- scanned, so the member is everything after the dot.
SELECT p.graph_name,
       p.coordinate,
       p.directive_name,
       p.ordinal,
       p.owner,
       p.target_kind,
       p.target_name,
       SUBSTRING(p.bound_to, 10) AS member_name
  FROM graphitron_argmapping_pair p
 WHERE p.graph_name = ?1 AND LEFT(p.bound_to, 9) = '$session.'
