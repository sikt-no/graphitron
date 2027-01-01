-- The argMapping pairs stage's own defects, off the entries, the sites it names its pairs by, the
-- code references and the classpath: a sigil naming something the graph does not offer.
-- $tenant names the tenant of a @service's call; anywhere else nothing reads it yet. The detail is
-- the directive the mapping is written under.
SELECT DISTINCT p.graph_name, p.source_name, p.source_line, p.source_column, 'TENANT_SITE_UNSUPPORTED' AS code,
       s.directive_name AS detail, 'argmapping-pairs' AS stage
  FROM graphitron_ast_argmapping_pair_entry p
  JOIN graphitron_argmapping_site s
    ON s.graph_name = p.graph_name AND s.source_name = p.source_name
   AND s.source_line = p.source_line AND s.source_column = p.source_column
 WHERE p.graph_name = ?1 AND (p.target_kind = 'TENANT'
   AND NOT (s.directive_name = 'service' AND s.owner = 'service' AND s.kind = 'ROOT')
   -- With no tenant column nothing routes by it anywhere, which TENANT_ROUTES_NOTHING says.
   AND EXISTS (SELECT 1 FROM store_graph_tenant_column t WHERE t.graph_name = p.graph_name))
UNION ALL
-- A mapping written on a directive that binds no parameter by it, at the string: an @externalField's
-- method takes the table alone and an @enum names a class it calls nothing on, so the entries would
-- bind nothing. Which sites those are, graphitron_argmapping_site_kind states. The detail is the
-- directive.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'ARGMAPPING_NOT_TAKEN' AS code,
       s.directive_name AS detail, 'argmapping-pairs' AS stage
  FROM graphitron_argmapping_site s
  JOIN graphitron_argmapping_site_kind k
    ON k.directive_name = s.directive_name AND k.kind = s.kind
 WHERE s.graph_name = ?1 AND k.takes_mapping = FALSE
UNION ALL
-- A mapping that does not parse, at the string: it writes no entries, so every parameter would be
-- bound by name as though nothing were written. The detail is what the parse said.
SELECT u.graph_name, u.source_name, u.source_line, u.source_column, 'ARGMAPPING_UNPARSEABLE' AS code,
       u.message AS detail, 'argmapping-pairs' AS stage
  FROM graphitron_ast_argmapping_unparsed_entry u
 WHERE u.graph_name = ?1
