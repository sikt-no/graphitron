-- Call candidate rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call_candidate.
-- A call's candidate methods, each of whose parameters the fills below are stated for, and the one
-- the call pins: the fills decide the pin, so a call with several candidates takes the one every
-- position fills. Stored before any fill, so no fill or pin rule reads a view for them.
-- A service producer's call: the method the reference written in the field's @service resolves to,
-- graphitron_code_reference_resolution, the one overload its name denotes in its class;
-- the reference's owner completes its key.
SELECT p.graph_name,
       p.coordinate,
       'producer' AS call,
       'SERVICE' AS call_kind,
       rs.source_name AS method_source_name,
       rs.class_name AS method_class_name,
       rs.method_name,
       rs.descriptor AS method_descriptor,
       d.coordinate AS application_coordinate,
       d.directive_name AS application_directive,
       d.ordinal AS application_ordinal,
       r.owner AS application_owner
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_directive_application d
    ON d.graph_name = f.graph_name AND d.coordinate = f.coordinate AND d.directive_name = 'service'
   AND d.ordinal = 0
  JOIN graphitron_code_reference r
    ON r.graph_name = d.graph_name AND r.coordinate = d.coordinate
   AND r.directive_name = d.directive_name AND r.ordinal = d.ordinal AND r.kind = 'ROOT'
  JOIN graphitron_code_reference_resolution rs
    ON rs.graph_name = r.graph_name AND rs.coordinate = r.coordinate
   AND rs.directive_name = r.directive_name AND rs.ordinal = r.ordinal AND rs.owner = r.owner
 WHERE p.graph_name = ?1 AND (p.kind = 'SERVICE')
