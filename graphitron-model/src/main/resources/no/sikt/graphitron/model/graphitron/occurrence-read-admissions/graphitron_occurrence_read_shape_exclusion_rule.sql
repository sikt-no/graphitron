-- Why the store does not load a child read it decides on, by what the keyed page cannot read yet: no
-- key read off the parent's value. Each row a reason that holds; the reads are the stored
-- graphitron_occurrence_read rows, written first.
-- KEY: the producer takes no keys off the parent's value, by any basis
-- graphitron_occurrence_source_key_subject states. A subject whose key table has no key is no
-- exclusion: KEY_TABLE_WITHOUT_PRIMARY_KEY refuses it at the field.
SELECT r.graph_name, r.coordinate, 'KEY' AS exclusion
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
 WHERE r.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key_subject s
                    WHERE s.graph_name = p.graph_name AND s.coordinate = p.coordinate)
