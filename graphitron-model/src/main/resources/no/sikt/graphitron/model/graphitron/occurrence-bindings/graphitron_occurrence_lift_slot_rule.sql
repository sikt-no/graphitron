-- A lift whose query answers each key in a slot of its own: it walks one need's path, and that path
-- reaches at most one row per key with no condition holding one back, or the need has no join path
-- and the query binds the key's own table by its primary key. A lift of one of several needs walks no
-- one path and answers no slots. The re-read of records an occurrence returned that starts at their
-- own table walks no path either, but binds that table by its primary key, one row per key.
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
