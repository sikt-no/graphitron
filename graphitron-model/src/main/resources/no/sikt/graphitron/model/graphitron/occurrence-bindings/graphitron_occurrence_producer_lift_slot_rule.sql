-- A lift whose query answers each key in a slot of its own: it walks one need's path, and that path
-- reaches at most one row per key with no condition holding one back, or the need has no join path
-- and the query binds the key's own table by its primary key. A call's lift, or one of several needs,
-- walks no one path and answers no slots.
SELECT l.graph_name,
       l.coordinate
  FROM graphitron_occurrence_producer_lift l
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = l.graph_name AND jp.coordinate = l.coordinate AND jp.target_type = l.path_target_type
  LEFT JOIN graphitron_join_path_reach r
    ON r.graph_name = l.graph_name AND r.coordinate = l.coordinate AND r.target_type = l.path_target_type
 WHERE l.graph_name = ?1 AND (l.path_target_type IS NOT NULL
   AND (jp.coordinate IS NULL OR r.reach = 'ONE' AND NOT r.filtered))
