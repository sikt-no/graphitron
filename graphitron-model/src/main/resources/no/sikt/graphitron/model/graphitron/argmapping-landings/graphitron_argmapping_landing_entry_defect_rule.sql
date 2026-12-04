-- The argMapping landings stage's own defects, off the steps and landings it has just written over
-- the occurrences: a written path that lands under no occurrence of its call.
-- Each string one of whose entries the stage refuses, once per code, raised from the entries
-- graphitron_argmapping_landing_entry_defect_pair_rule states, which the stage stores first.
SELECT DISTINCT d.graph_name, d.source_name, d.source_line, d.source_column, d.code,
       CAST(NULL AS VARCHAR) AS detail, 'argmapping-landings' AS stage
  FROM graphitron_argmapping_pair_defect d
 WHERE d.graph_name = ?1 AND d.stage = 'argmapping-landings'
