-- The directives a minted type inherits from the coordinate it was minted at: a @tag or @shareable
-- written there, or a tag its file's configuration applies there. Each minted type is read as this
-- stage stored it before running the rule, so a type an author declared, or one the applications
-- disagree about, inherits nothing.
SELECT m.graph_name, m.type_name, m.coordinate, d.directive_name, d.ordinal, a.value_sdl
  FROM graphitron_minted_coinage m
  JOIN graphitron_type t ON t.graph_name = m.graph_name AND t.type_name = m.type_name
   AND t.origin = 'MINTED'
  JOIN graphql_directive_application d
    ON d.graph_name = m.graph_name AND d.coordinate = m.coordinate
   AND d.directive_name IN ('tag', 'shareable')
  LEFT JOIN graphql_directive_application_arg a
    ON a.graph_name = d.graph_name AND a.coordinate = d.coordinate
   AND a.directive_name = d.directive_name AND a.ordinal = d.ordinal
   AND a.directive_argument_name = 'name'
 WHERE m.graph_name = ?1
UNION ALL
SELECT m.graph_name, m.type_name, m.coordinate, 'tag', c.ordinal, c.value_sdl
  FROM graphitron_minted_coinage m
  JOIN graphitron_type t ON t.graph_name = m.graph_name AND t.type_name = m.type_name
   AND t.origin = 'MINTED'
  JOIN graphitron_configured_tag c ON c.graph_name = m.graph_name AND c.coordinate = m.coordinate
 WHERE m.graph_name = ?1
