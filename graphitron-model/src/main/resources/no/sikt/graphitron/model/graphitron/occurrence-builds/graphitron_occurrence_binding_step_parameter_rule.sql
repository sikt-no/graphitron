-- Binding step parameter rule: the rows the occurrence-builds stage writes into
-- graphitron_occurrence_binding_step_parameter, from which the STEP_PARAMETER bindings are derived.
-- Each parameter of the routine a step of a join path calls that an argument or input field
-- supplies, as graphitron_join_path_step_parameter_argument states the argument binding it.
SELECT a.graph_name,
       a.argument_coordinate AS coordinate,
       a.coordinate AS step_coordinate,
       a.target_type,
       a.position,
       a.parameter_position,
       'STEP_PARAMETER' AS kind
  FROM graphitron_join_path_step_parameter_argument a
 WHERE a.graph_name = ?1
