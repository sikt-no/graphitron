-- The places values that are no node id land on, and whether each fits: the class a place takes one
-- value as, whether it takes many and in what, as graphitron_occurrence_value_place states it, beside whether the
-- value arrives as many and which arrival answers the class. A parameter's value arrives as many where
-- its path reads through a list; a member's where its own input field is a list, a list of the objects
-- above it building each one in turn. A generated scalar's component, which a pair names past it,
-- arrives as its component's class; any other value as graphitron_type_arrival says, an exact class
-- first, then Object or Map taking it whole, then a class outside java. an enum is taken as by its
-- constant or an input object is built into. A value whose type arrives as no known class has no place
-- here.
-- The stage's share of graphitron_occurrence_value_slot and its subtypes: the places of the kind ?2
-- a @condition's call states, its CONDITION rows, whose service and root routine places the
-- occurrence-producers stage writes from files of its own.
SELECT pl.graph_name,
       pl.coordinate,
       pl.slot,
       pl.kind,
       pl.stated_by,
       pl.element_class,
       pl.takes_many,
       pl.container,
       CASE WHEN pl.kind = 'MEMBER' THEN it.is_list
            ELSE EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step st
                          WHERE st.graph_name = pl.graph_name AND st.coordinate = pl.coordinate AND st.is_list) END AS arrives_many,
       CASE WHEN pl.component_class IS NOT NULL
            THEN CASE WHEN pl.element_class = pl.component_class THEN 'COMPONENT'
                      -- A service's or a condition's Object takes the component whole.
                      WHEN pl.stated_by IN ('SERVICE', 'CONDITION') AND pl.element_class = 'java.lang.Object' THEN 'UNTYPED' END
            WHEN EXISTS (SELECT 1 FROM graphitron_type_arrival ar
                          WHERE ar.graph_name = it.graph_name AND ar.type_name = it.type_name
                            AND ar.arrival_kind = 'EXACT' AND ar.arrival_class = pl.element_class) THEN 'EXACT'
            WHEN EXISTS (SELECT 1 FROM graphitron_type_arrival ar
                          WHERE ar.graph_name = it.graph_name AND ar.type_name = it.type_name
                            AND ar.arrival_kind = 'UNTYPED' AND ar.arrival_class = pl.element_class) THEN 'UNTYPED'
            WHEN POSITION('.' IN pl.element_class) > 0 AND LEFT(pl.element_class, 5) <> 'java.'
             AND EXISTS (SELECT 1 FROM graphitron_type_arrival ar
                          WHERE ar.graph_name = it.graph_name AND ar.type_name = it.type_name
                            AND ar.arrival_kind = 'ANY_NON_JDK')
             -- A table parameter takes the table's class, which no input object is built into and no
             -- enum is a constant of.
             AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_declared_parameter_class dc
                              WHERE dc.graph_name = pl.graph_name AND dc.coordinate = pl.call_coordinate
                                AND dc.call = pl.call AND dc.position = pl.position AND dc.takes_table)
            THEN 'ANY_NON_JDK' END AS arrival_kind
  FROM graphitron_occurrence_value_place pl
  JOIN graphitron_occurrence_input_type it ON it.graph_name = pl.graph_name AND it.coordinate = pl.coordinate
 WHERE pl.graph_name = ?1 AND pl.kind = ?2 AND pl.stated_by = 'CONDITION'
   AND (pl.component_class IS NOT NULL
    OR EXISTS (SELECT 1 FROM graphitron_type_arrival ar
                WHERE ar.graph_name = it.graph_name AND ar.type_name = it.type_name
                  AND ar.arrival_kind <> 'UNTYPED'))
