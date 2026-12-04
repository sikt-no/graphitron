-- The $parentKeys defects the occurrence-bindings stage writes into graphitron_entry_defect, at the
-- argMapping string a @condition's $parentKeys pair is written in: where the fill rule wrote no
-- SOURCE fill for it, why, read off the producer and its load or lift; where it did, a parameter
-- declared in a shape the batch's keys cannot be handed in. One row per string and code, the detail
-- the first the string's pairs give, raised from the entries
-- graphitron_occurrence_condition_parent_keys_entry_defect_pair_rule states, which the stage stores
-- first.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, d.code, MIN(d.detail) AS detail,
       'occurrence-bindings' AS stage
  FROM graphitron_argmapping_pair_defect d
 WHERE d.graph_name = ?1 AND d.stage = 'occurrence-bindings'
 GROUP BY d.graph_name, d.source_name, d.source_line, d.source_column, d.code
