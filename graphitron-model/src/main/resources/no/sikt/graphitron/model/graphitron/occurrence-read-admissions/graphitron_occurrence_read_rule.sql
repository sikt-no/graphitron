-- The reads whose loading the store decides: every select or lookup over participants a discriminator
-- tells apart, at a root or under an object, every other child select, whatever it selects, and every child
-- taking keys off its parent's value to query by (graphitron_occurrence_source_key), a select or a
-- lookup, whether the parent's value is a row graphitron selected, records a producer handed over or an
-- object whose member hands them. A child call takes its keys the same way and is the service frame's,
-- not a read decided here, as a write's or a call's rows over such participants are their frame's.
SELECT p.graph_name, p.coordinate
  FROM graphitron_occurrence_producer p
 WHERE p.graph_name = ?1
   AND (p.kind IN ('SELECT', 'LOOKUP')
        AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                     WHERE x.graph_name = p.graph_name AND x.coordinate = p.coordinate
                       AND x.recognized_by = 'DISCRIMINATOR')
        OR p.start = 'CHILD' AND p.kind = 'SELECT'
        OR p.start = 'CHILD' AND p.kind = 'LOOKUP'
           AND EXISTS (SELECT 1 FROM graphitron_occurrence_source_key kr
                        WHERE kr.graph_name = p.graph_name AND kr.coordinate = p.coordinate))
