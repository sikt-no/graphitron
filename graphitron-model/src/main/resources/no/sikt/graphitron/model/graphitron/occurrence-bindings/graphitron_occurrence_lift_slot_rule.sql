-- A lift whose query answers each key in a slot of its own: it walks one need's path, and that path
-- reaches at most one row per key with no condition holding one back, or the need has no join path
-- and the query binds the key's own table by its primary key. The re-read of records an occurrence
-- returned that starts at their own table walks no path, but binds that table by its primary key,
-- one row per key.
--
-- Not where the field reads the records a member of its parent's object hands over and has a filter, a
-- condition method on its table: a record the filter excludes is left out of the list, as one a
-- condition on a path excludes is, rather than answered null in its place. The filter is the field's
-- whatever a request supplies, so a record whose row is gone is left out too, supplied a value or not.
-- A re-read of what a @service or a write returned keeps its slots under a filter, its rows being
-- placed back at their records' positions.
SELECT l.graph_name,
       l.coordinate,
       l.landing_type
  FROM graphitron_occurrence_lift l
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = l.graph_name AND jp.coordinate = l.coordinate AND jp.target_type = l.path_target_type
  LEFT JOIN graphitron_join_path_reach r
    ON r.graph_name = l.graph_name AND r.coordinate = l.coordinate AND r.target_type = l.path_target_type
 WHERE l.graph_name = ?1 AND (l.path_target_type IS NOT NULL
   AND (jp.coordinate IS NULL OR r.reach = 'ONE' AND NOT r.filtered)
    OR l.origin = 'TARGET' AND l.start = 'KEY_TABLE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key k
                     JOIN graphitron_occurrence_condition_signature cs
                       ON cs.graph_name = k.graph_name AND cs.coordinate = k.coordinate
                    WHERE k.graph_name = l.graph_name AND k.coordinate = l.source_key_coordinate
                      AND k.read = 'ACCESSOR' AND k.key_of = 'TARGET')
