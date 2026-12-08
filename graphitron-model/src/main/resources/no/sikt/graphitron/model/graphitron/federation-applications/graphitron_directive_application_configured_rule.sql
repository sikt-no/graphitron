-- Each tag the configuration applies, under the name the link binds @tag to.
SELECT c.graph_name,
       c.coordinate,
       df.directive_name,
       c.ordinal
  FROM graphitron_configured_tag c
  JOIN graphitron_federation_definition f
    ON f.graph_name = c.graph_name AND f.name = '@tag' AND f.kind = 'DIRECTIVE'
  JOIN graphitron_directive_federation df
    ON df.graph_name = f.graph_name AND df.local_name = f.local_name
 WHERE c.graph_name = ?1
