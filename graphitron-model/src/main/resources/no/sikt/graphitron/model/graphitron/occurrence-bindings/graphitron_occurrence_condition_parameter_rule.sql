-- The named rungs of the manual's @condition reference, How the method's parameters are bound: the
-- table parameter takes the table the call is applied to unless a pair names an argument for it; any
-- other takes, first that applies, a
-- $session pair, a pair's path or a contextArguments key of its name, all three written, then an
-- element of its name, and nothing by its type alone. Each arm reads the method each CONDITION call pinned, m, the call
-- itself, oc, whose application's key finds what the author wrote, and the call's declared
-- parameters, p, which state the table whose generated record a parameter takes. What is written for
-- a parameter, by name, is graphitron_call_written_parameter's, w.
-- The arms of its union are bracketed as a balanced tree, about log2 n deep rather than one level
-- an arm: H2 keeps a parsed copy of a union at every level of its nesting.
(
(
-- A table parameter takes the table the condition is applied to, the call's bound table, unless a
-- pair names an argument path for it: that pair fills it as it fills any other parameter, and what
-- the argument delivers is judged against the table's class like any other value.
SELECT m.graph_name, m.coordinate, m.call, m.call_kind, p.position, 'TABLE' AS fill,
       CAST(NULL AS VARCHAR) AS landing_coordinate
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter p
    ON p.graph_name = m.graph_name AND p.coordinate = m.coordinate AND p.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter_class pc
    ON pc.graph_name = p.graph_name AND pc.coordinate = p.coordinate AND pc.call = p.call
   AND pc.position = p.position
 WHERE m.graph_name = ?1 AND m.call_kind = 'CONDITION'
   AND pc.takes_table
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing_occurrence l
                    WHERE l.graph_name = oc.graph_name AND l.coordinate = oc.application_coordinate
                      AND l.directive_name = oc.application_directive AND l.ordinal = oc.application_ordinal
                      AND l.owner = oc.application_owner AND l.target_name = p.parameter_name
                      AND l.target_kind = 'NAME' AND l.call_coordinate = oc.coordinate)
UNION ALL
-- $session, or one member of it, named by a pair: a member where what the pair wrote names one, sm.
SELECT m.graph_name, m.coordinate, m.call, m.call_kind, p.position,
       CASE WHEN sm.member_name IS NULL THEN 'SESSION' ELSE 'SESSION_MEMBER' END,
       CAST(NULL AS VARCHAR)
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter p
    ON p.graph_name = m.graph_name AND p.coordinate = m.coordinate AND p.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter_class pc
    ON pc.graph_name = p.graph_name AND pc.coordinate = p.coordinate AND pc.call = p.call
   AND pc.position = p.position
  JOIN graphitron_call_written_parameter w
    ON w.graph_name = oc.graph_name AND w.coordinate = oc.application_coordinate
   AND w.directive_name = oc.application_directive AND w.ordinal = oc.application_ordinal
   AND w.owner = oc.application_owner AND w.parameter_name = p.parameter_name
  LEFT JOIN graphitron_spelled_session_member sm
    ON sm.graph_name = w.graph_name AND sm.spelling = w.bound_to
 WHERE m.graph_name = ?1 AND m.call_kind = 'CONDITION'
   AND (w.bound_to = '$session' OR sm.member_name IS NOT NULL)
   AND NOT pc.takes_table
)
UNION ALL
(
-- The argument path a pair names, where it lands under this occurrence of the condition.
SELECT m.graph_name, m.coordinate, m.call, m.call_kind, p.position, 'ARGUMENT',
       l.landing_coordinate
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter p
    ON p.graph_name = m.graph_name AND p.coordinate = m.coordinate AND p.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter_class pc
    ON pc.graph_name = p.graph_name AND pc.coordinate = p.coordinate AND pc.call = p.call
   AND pc.position = p.position
  JOIN graphitron_argmapping_landing_occurrence l
    ON l.graph_name = oc.graph_name AND l.coordinate = oc.application_coordinate
   AND l.directive_name = oc.application_directive AND l.ordinal = oc.application_ordinal
   AND l.owner = oc.application_owner
   AND l.target_name = p.parameter_name AND l.target_kind = 'NAME' AND l.call_coordinate = oc.coordinate
 WHERE m.graph_name = ?1 AND m.call_kind = 'CONDITION'
UNION ALL
-- An element of the parameter's name, where nothing is written for it.
SELECT m.graph_name, m.coordinate, m.call, m.call_kind, p.position, 'ARGUMENT',
       e.argument_coordinate
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter p
    ON p.graph_name = m.graph_name AND p.coordinate = m.coordinate AND p.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter_class pc
    ON pc.graph_name = p.graph_name AND pc.coordinate = p.coordinate AND pc.call = p.call
   AND pc.position = p.position
  JOIN graphitron_occurrence_call_argument e
    ON e.graph_name = m.graph_name AND e.coordinate = m.coordinate AND e.call_kind = m.call_kind
  JOIN graphitron_occurrence eo
    ON eo.graph_name = e.graph_name AND eo.coordinate = e.argument_coordinate AND eo.name = p.parameter_name
 WHERE m.graph_name = ?1 AND m.call_kind = 'CONDITION'
   AND NOT pc.takes_table
   AND NOT EXISTS (SELECT 1 FROM graphitron_call_written_parameter w
                    WHERE w.graph_name = oc.graph_name AND w.coordinate = oc.application_coordinate
                      AND w.directive_name = oc.application_directive AND w.ordinal = oc.application_ordinal
                      AND w.owner = oc.application_owner AND w.parameter_name = p.parameter_name)
)
)
UNION ALL
(
-- A contextArguments key of its name, where no pair is written for it: written, it outranks an
-- element of its name.
SELECT m.graph_name, m.coordinate, m.call, m.call_kind, p.position, 'CONTEXT_KEY',
       CAST(NULL AS VARCHAR)
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter p
    ON p.graph_name = m.graph_name AND p.coordinate = m.coordinate AND p.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter_class pc
    ON pc.graph_name = p.graph_name AND pc.coordinate = p.coordinate AND pc.call = p.call
   AND pc.position = p.position
  JOIN graphitron_call_written_parameter k
    ON k.graph_name = oc.graph_name AND k.coordinate = oc.application_coordinate
   AND k.directive_name = oc.application_directive AND k.ordinal = oc.application_ordinal
   AND k.owner = oc.application_owner AND k.parameter_name = p.parameter_name
 WHERE m.graph_name = ?1 AND m.call_kind = 'CONDITION'
   AND NOT pc.takes_table AND k.context_key IS NOT NULL AND k.bound_to IS NULL
)
