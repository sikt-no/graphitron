-- Identifying write match rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_occurrence_identifying_write_match, off graphitron_occurrence_identifying_write_key
-- staged before it. An update or a delete whose input covers no key matches many rows where
-- @mutation(multiRow: true) admits it; one covering a key matches one row by each input, whatever
-- multiRow says, though multiRow still makes it answer a list. An update matching many is refused
-- (WRITE_BY_FILTER_UNSUPPORTED), and its row says so all the same.
SELECT w.graph_name, w.coordinate,
       CASE WHEN w.matches = 'MANY'
                 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_key k
                                  WHERE k.graph_name = w.graph_name AND k.coordinate = w.coordinate)
            THEN 'MANY' ELSE 'ONE' END AS matches
  FROM graphitron_occurrence_producer_write w
 WHERE w.graph_name = ?1 AND w.kind IN ('UPDATE', 'DELETE')
