-- One pair of a written argMapping, named: the mapping's site and the parameter the pair binds, the
-- first written of two naming one parameter kept. The entry's position rides along for a defect.
-- An entry whose sigil is written in a shape its grammar does not take names nothing and is no
-- pair: $parentKeys takes no name after it, $session one at most, $source (but at @construct, where
-- it reads the row) and $scope exactly one, $result and $error any number, and none an empty name.
-- A $context entry is judged by its own rule. The entry with no pair is the defect's: repeated
-- where an earlier entry names its target, malformed otherwise.
SELECT s.graph_name,
       s.coordinate,
       s.directive_name,
       s.ordinal,
       s.owner,
       e.target_kind,
       e.target_name,
       e.bound_to,
       e.source_name,
       e.source_line,
       e.source_column,
       e.position
  FROM graphitron_ast_argmapping_pair_entry e
  JOIN graphitron_argmapping_site s
    ON s.graph_name = e.graph_name AND s.source_name = e.source_name
   AND s.source_line = e.source_line AND s.source_column = e.source_column
 -- No entry of the same mapping names the parameter earlier.
 WHERE e.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_ast_argmapping_pair_entry b
                    WHERE b.graph_name = e.graph_name AND b.source_name = e.source_name
                      AND b.source_line = e.source_line AND b.source_column = e.source_column
                      AND b.target_kind = e.target_kind AND b.target_name = e.target_name
                      AND b.position < e.position)
   AND NOT (LEFT(e.bound_to, 12) = '$parentKeys.'
        OR (LEFT(e.bound_to, 9) = '$session.'
            AND (CHAR_LENGTH(e.bound_to) = 9 OR POSITION('.' IN SUBSTRING(e.bound_to, 10)) > 0))
        OR (s.directive_name <> 'construct'
            AND (e.bound_to = '$source'
                 OR (LEFT(e.bound_to, 8) = '$source.'
                     AND (CHAR_LENGTH(e.bound_to) = 8 OR POSITION('.' IN SUBSTRING(e.bound_to, 9)) > 0))))
        OR e.bound_to = '$scope'
        OR (LEFT(e.bound_to, 7) = '$scope.'
            AND (CHAR_LENGTH(e.bound_to) = 7 OR POSITION('.' IN SUBSTRING(e.bound_to, 8)) > 0))
        OR ((LEFT(e.bound_to, 8) = '$result.' OR LEFT(e.bound_to, 7) = '$error.')
            AND (RIGHT(e.bound_to, 1) = '.' OR POSITION('..' IN e.bound_to) > 0))))
