-- An input field read per element of a list its field compares as rows, the rows the
-- occurrence-bindings stage writes into graphitron_occurrence_row_element. For example
-- Query.filmsByCells(cells.filmId:) is read per element of Query.filmsByCells(cells:).
-- An input-field occurrence read per element of a list above it that is a row input, whose argument
-- is not a @lookupKey, whose fields are the lookup's key. One row per occurrence, whichever lists it
-- is read through and whichever tables it is a row input on.
SELECT DISTINCT o.graph_name, o.coordinate
  FROM graphitron_occurrence_list_element le
  JOIN graphitron_occurrence o ON o.graph_name = le.graph_name AND o.coordinate = le.coordinate
  JOIN graphitron_occurrence_row_input ri ON ri.graph_name = o.graph_name AND ri.coordinate = o.coordinate
  JOIN graphitron_occurrence ao ON ao.graph_name = o.graph_name AND ao.coordinate = o.argument_coordinate
 WHERE le.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application k
                    WHERE k.graph_name = ao.graph_name AND k.coordinate = ao.element_coordinate
                      AND k.directive_name = 'lookupKey')
