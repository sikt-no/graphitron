-- Where the path stops: every name consumed, or every name but one where the occurrence reached
-- opens into the last name. A node id opens into a key column of it, as its NODE_ID binding claim
-- says, the path end's to resolve; a generated scalar opens into the components its kind decodes a
-- value into (graphitron_generated_scalar_component), its kind read off the scalar's
-- @generatedScalar entry. Past anything else, a String, an enum, an ID declaring no @nodeId, an
-- input object with no field of that name or a generated scalar's name that is none of its kind's
-- components, one name more opens nothing: there is no landing, and the stage's defect rule raises
-- the path where it is written. Only an argument or $result path takes steps, so every landing here
-- is on an occurrence.
SELECT s.graph_name,
       s.coordinate,
       s.directive_name,
       s.ordinal,
       s.owner,
       s.target_kind,
       s.target_name,
       s.call_coordinate,
       'OCCURRENCE' AS kind,
       s.step_coordinate AS landing_coordinate,
       CASE WHEN s.consumed = s.segments THEN CAST(NULL AS VARCHAR) ELSE s.rest END AS trailing_name,
       s.repeats_own_name,
       -- Past the slot the path opens: a field's argument, or the argument or input field the
       -- directive is written on.
       CASE WHEN co.kind = 'FIELD' THEN lo.parent_coordinate IS DISTINCT FROM co.coordinate
            ELSE lo.coordinate <> co.coordinate END AS descends,
       -- What the landing hands over. A component named past a generated scalar is that component,
       -- first, since a name past anything is otherwise a key column. A key column named past a node
       -- id is that column, and only a node id has another name past it here. A path naming nothing
       -- past the id hands it over whole, wherever it stops: a key column is one the path names.
       CASE WHEN gc.component IS NOT NULL THEN 'COMPONENT'
            WHEN s.consumed < s.segments THEN 'COLUMN'
            ELSE 'WHOLE' END AS receives,
       gc.kind AS component_kind
  FROM graphitron_argmapping_step s
  JOIN graphitron_occurrence co ON co.graph_name = s.graph_name AND co.coordinate = s.call_coordinate
  JOIN graphitron_occurrence lo ON lo.graph_name = s.graph_name AND lo.coordinate = s.step_coordinate
  -- The component the one name left names, where the occurrence reached is a generated scalar whose
  -- kind has it: one row at most, a scalar having one kind.
  LEFT JOIN (SELECT it.graph_name, it.coordinate, c.component, c.kind
               FROM graphitron_occurrence_input_type it
               JOIN graphitron_scalar_class sc
                 ON sc.graph_name = it.graph_name AND sc.type_name = it.type_name AND sc.source = 'GENERATED'
               JOIN graphitron_directive_application_authored gd
                 ON gd.graph_name = sc.graph_name AND gd.coordinate = sc.type_name
                AND gd.directive_name = 'generatedScalar'
               JOIN graphitron_ast_generated_scalar_entry ge
                 ON ge.graph_name = gd.graph_name AND ge.source_name = gd.source_name
                AND ge.source_line = gd.source_line AND ge.source_column = gd.source_column
               JOIN graphitron_generated_scalar_component c ON c.kind = ge.kind) gc
    ON gc.graph_name = lo.graph_name AND gc.coordinate = lo.coordinate
   AND s.consumed = s.segments - 1 AND gc.component = s.rest
 WHERE s.graph_name = ?1 AND ((s.consumed = s.segments
        OR (s.consumed = s.segments - 1
            AND (gc.component IS NOT NULL
                 OR EXISTS (SELECT 1 FROM graphitron_binding_claim bc
                             WHERE bc.graph_name = lo.graph_name AND bc.coordinate = lo.element_coordinate
                               AND bc.kind = 'NODE_ID'))))
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_step d
                    WHERE d.graph_name = s.graph_name AND d.coordinate = s.coordinate
                      AND d.directive_name = s.directive_name AND d.ordinal = s.ordinal
                      AND d.owner = s.owner AND d.target_name = s.target_name AND d.target_kind = s.target_kind
                      AND d.call_coordinate = s.call_coordinate
                      AND d.consumed > s.consumed))
