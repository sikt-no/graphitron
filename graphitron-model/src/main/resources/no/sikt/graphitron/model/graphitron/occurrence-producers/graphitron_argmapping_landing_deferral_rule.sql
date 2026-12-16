-- A generated scalar's component landing where its call is still rendered without the store, the rows
-- the occurrence-producers stage writes into graphitron_argmapping_landing_deferral. For example the
-- pair t: filter.sti.startType in the @condition on Query.filteredFilms(filter:) is one.
-- A landing receiving a component under a @condition, or under a @routine that is not a root's: a
-- child routine's step. A root ROUTINE producer, a read on the query root or a write on the mutation
-- root, is rendered from the store with its arguments.
SELECT l.graph_name, l.coordinate, l.directive_name, l.ordinal, l.owner, l.target_kind, l.target_name,
       l.call_coordinate
  FROM graphitron_argmapping_landing_occurrence l
 WHERE l.graph_name = ?1 AND l.receives = 'COMPONENT'
   AND (l.directive_name = 'condition'
        OR l.directive_name = 'routine'
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call c
                             JOIN graphitron_occurrence_producer p
                               ON p.graph_name = c.graph_name AND p.coordinate = c.coordinate
                              AND p.kind = 'ROUTINE' AND p.start = 'ROOT'
                            WHERE c.graph_name = l.graph_name AND c.coordinate = l.call_coordinate
                              AND c.call_kind = 'ROUTINE'))
