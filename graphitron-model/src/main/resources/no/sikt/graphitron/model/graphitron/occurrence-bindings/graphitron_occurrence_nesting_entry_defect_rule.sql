-- A nesting type reached again inside itself, at the field closing the cycle: a nesting field read off
-- its parent's row whose type is already on the occurrence's chain, as graphitron_occurrence_chain
-- states it, so the occurrence that would close the cycle grows no fields and a read of it would have
-- no last level. FilmDetails.nested under Film.details is one, FilmDetails being on the chain the
-- nested field is declared under. Reported at the field's declaration, the detail the type it reaches
-- again; a field reached under several parents is one finding.
SELECT DISTINCT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'NESTING_TYPE_REACHES_ITSELF' AS code,
       n.target_type AS detail,
       'occurrence-bindings' AS stage
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence_chain ch
    ON ch.graph_name = n.graph_name AND ch.coordinate = n.coordinate AND ch.type_name = n.target_type
  JOIN graphitron_occurrence o ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE n.graph_name = ?1
