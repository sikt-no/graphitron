-- Each @key on a table-bound object type, authored or minted, with whether this subgraph resolves the
-- entity by it and whether it binds in full: every field it selects binds at the type's table, as
-- graphitron_key_field_binding, which the stage writes first, states position by position. An authored
-- key's resolvable is as written, true where the author left it out; it binds in full when it selects
-- at least one field and no selection's position lacks a binding, the predicate the KEY_FIELD_NOT_A_COLUMN
-- arm negates.
SELECT a.graph_name,
       a.coordinate AS type_name,
       a.directive_name,
       a.ordinal,
       COALESCE(k.resolvable, TRUE) AS resolvable,
       (EXISTS (SELECT 1 FROM graphitron_ast_federation_key_selection_entry p
                 WHERE p.graph_name = a.graph_name AND p.source_name = a.source_name
                   AND p.source_line = a.source_line AND p.source_column = a.source_column)
        AND NOT EXISTS (SELECT 1 FROM graphitron_ast_federation_key_selection_entry p
                         WHERE p.graph_name = a.graph_name AND p.source_name = a.source_name
                           AND p.source_line = a.source_line AND p.source_column = a.source_column
                           AND NOT EXISTS (SELECT 1 FROM graphitron_key_field_binding b
                                            WHERE b.graph_name = a.graph_name AND b.type_name = a.coordinate
                                              AND b.directive_name = a.directive_name
                                              AND b.ordinal = a.ordinal AND b.position = p.position)))
         AS binds_in_full
  FROM graphitron_directive_application a
  JOIN graphitron_tabletype tt
    ON tt.graph_name = a.graph_name AND tt.type_name = a.coordinate AND tt.named_type_kind = 'OBJECT'
  LEFT JOIN graphitron_ast_federation_key_entry k
    ON k.graph_name = a.graph_name AND k.source_name = a.source_name
   AND k.source_line = a.source_line AND k.source_column = a.source_column
 WHERE a.graph_name = ?1 AND (a.directive_name = 'key' AND a.origin = 'AUTHORED')
UNION ALL
-- A minted key's resolvable is its minting rule's, and its one field, at position 0, binds or not: an
-- @issue's voucher key never does, being resolved by the subgraph the voucher is accepted in.
SELECT a.graph_name,
       a.coordinate AS type_name,
       a.directive_name,
       a.ordinal,
       mk.resolvable,
       EXISTS (SELECT 1 FROM graphitron_key_field_binding b
                WHERE b.graph_name = a.graph_name AND b.type_name = a.coordinate
                  AND b.directive_name = a.directive_name AND b.ordinal = a.ordinal AND b.position = 0)
         AS binds_in_full
  FROM graphitron_directive_application a
  JOIN graphitron_minted_key mk
    ON mk.graph_name = a.graph_name AND mk.type_name = a.coordinate AND mk.ordinal = a.ordinal
  JOIN graphitron_tabletype tt
    ON tt.graph_name = a.graph_name AND tt.type_name = a.coordinate AND tt.named_type_kind = 'OBJECT'
 WHERE a.graph_name = ?1 AND (a.directive_name = 'key' AND a.origin = 'MINTED')
