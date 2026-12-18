-- The reads whose loading the store decides: every producer over participants a discriminator tells
-- apart, at a root or under an object, and every other child select, whatever it selects. A child
-- lookup by keys over no discriminator is a select no keyed page takes and is not among them.
SELECT p.graph_name, p.coordinate
  FROM graphitron_occurrence_producer p
 WHERE p.graph_name = ?1
   AND (EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                 WHERE x.graph_name = p.graph_name AND x.coordinate = p.coordinate
                   AND x.recognized_by = 'DISCRIMINATOR')
        OR p.start = 'CHILD' AND p.kind = 'SELECT')
