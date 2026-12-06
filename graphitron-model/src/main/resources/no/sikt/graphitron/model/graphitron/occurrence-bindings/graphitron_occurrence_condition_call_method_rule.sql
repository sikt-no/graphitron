-- Condition call method rule: the CONDITION rows the occurrence-bindings stage writes into
-- graphitron_occurrence_call_method, from which their graphitron_occurrence_call rows are derived.
-- A condition call takes its candidate where it is the only one: the candidates are the overloads
-- taking the call's table at the best fit, so two of them tie, an overload set whose shape disagrees,
-- and the call takes neither. A call with one candidate takes it, filled or not, so a parameter
-- nothing fills is that method's defect rather than no call at all.
SELECT c.graph_name,
       c.coordinate,
       c.call,
       c.call_kind,
       c.method_source_name,
       c.method_class_name,
       c.method_name,
       c.method_descriptor
  FROM graphitron_occurrence_call_candidate c
 WHERE c.graph_name = ?1 AND c.call_kind = 'CONDITION'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_candidate o
                    WHERE o.graph_name = c.graph_name AND o.coordinate = c.coordinate
                      AND o.call = c.call AND o.method_descriptor <> c.method_descriptor)
