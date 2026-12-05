-- The claim each need of an occurrence at the depth ?2 that this reading stated follows, with where
-- the need starts and lands: the needs the walk takes, each from its start, and the claim off
-- graphitron_path_need_followed_claim.
SELECT n.coordinate, n.target_type, n.start_source_name, n.start_schema, n.start_table,
       n.landing_source_name, n.landing_schema, n.landing_table, cr.claim_coordinate,
       cr.claim_target_type, cr.origin
  FROM graphitron_path_need_table n
  JOIN graphitron_path_need_followed_claim cr
    ON cr.graph_name = n.graph_name AND cr.coordinate = n.coordinate AND cr.target_type = n.target_type
  JOIN graphitron_occurrence o
    ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate AND o.depth = ?2
 WHERE n.graph_name = ?1
