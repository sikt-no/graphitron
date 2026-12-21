-- The published types every reference starts from, at depth 0: each type graphitron works with that
-- the bundled directive vocabulary, the source ?2 binds, does not declare. The author's types, the
-- ones a macro mints and the federation vocabulary's all publish; the bundled vocabulary's support
-- types publish only where graphitron_type_published_step_rule reaches them. A support type is told
-- by its declaration site, so an author redeclaring one keeps it a support type.
SELECT t.graph_name, t.type_name, 0 AS depth
  FROM graphitron_type t
 WHERE t.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphql_type_declaration d
                    WHERE d.graph_name = t.graph_name AND d.type_name = t.type_name
                      AND d.source_name = ?2)
