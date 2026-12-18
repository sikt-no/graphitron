-- Read admission defect rule: the rows the occurrence-read-admissions stage writes into
-- graphitron_entry_defect.
-- A field marker on a connection over an interface a discriminator tells apart that the store does not
-- load, at the marker, the detail naming the field: the fetchers stage lets such a connection through,
-- since the keyed page and its lookups run every statement on the connection the voucher keys, but only
-- the page reads it so, and the walk would read one it does not take on the caller's own. The reads it
-- does not load are the stored exclusions, so the refusal empties as the load takes them. A list over
-- the same participants is the fetchers stage's.
SELECT DISTINCT s.graph_name, s.source_name, s.source_line, s.source_column,
       'VOUCHER_GUARD_TARGET_UNSUPPORTED' AS code, g.coordinate AS detail, 'occurrence-read-admissions' AS stage
  FROM graphitron_occurrence_connection_part vp
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = vp.graph_name AND p.coordinate = vp.coordinate AND p.start = 'CHILD'
  JOIN graphitron_occurrence_producer_connection cn
    ON cn.graph_name = p.graph_name AND cn.coordinate = p.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_voucher_guard g ON g.graph_name = o.graph_name AND g.coordinate = o.element_coordinate
  JOIN graphitron_directive_application_authored s
    ON s.graph_name = g.graph_name AND s.coordinate = g.coordinate
   AND s.directive_name = 'requiresVoucher'
 WHERE vp.graph_name = ?1 AND vp.part = 'VOUCHED_FOR'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                WHERE x.graph_name = p.graph_name AND x.coordinate = p.coordinate
                  AND x.recognized_by = 'DISCRIMINATOR')
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_read_exclusion e
                WHERE e.graph_name = p.graph_name AND e.coordinate = p.coordinate)
