-- A generated scalar's component landing where its call is still rendered without the store, the rows
-- the occurrence-producers stage writes into graphitron_argmapping_landing_deferral. For example the
-- pair t: filter.sti.startType in the @condition on Query.filteredFilms(filter:) is one.
-- A landing receiving a component under a @condition, or under a @routine that is not a mutation
-- root's write: a child routine's step or a query's call.
SELECT l.graph_name, l.coordinate, l.directive_name, l.ordinal, l.owner, l.target_kind, l.target_name,
       l.call_coordinate
  FROM graphitron_argmapping_landing l
 WHERE l.graph_name = ?1 AND l.receives = 'COMPONENT'
   AND (l.directive_name = 'condition'
        OR l.directive_name = 'routine'
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call c
                             JOIN graphitron_occurrence co
                               ON co.graph_name = c.graph_name AND co.coordinate = c.coordinate
                             JOIN graphitron_field cf
                               ON cf.graph_name = co.graph_name AND cf.coordinate = co.element_coordinate
                             JOIN graphql_root_operation ro
                               ON ro.graph_name = cf.graph_name AND ro.type_name = cf.type_name
                              AND ro.operation = 'MUTATION'
                            WHERE c.graph_name = l.graph_name AND c.coordinate = l.call_coordinate
                              AND c.call_kind = 'ROUTINE'))
