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
UNION ALL
-- A child read the store loads at some occurrences of its field and not at others, at the field, the
-- detail naming an occurrence held back: the field has one fetcher, which chooses the occurrence a fetch
-- serves by its execution path, so it loads every occurrence or none. Only a reason an occurrence has
-- alone, such as its table's key, holds one back and not the others.
SELECT DISTINCT r.graph_name, el.source_name, el.source_line, el.source_column,
       'CHILD_READ_PARTLY_LOADED', held.coordinate, 'occurrence-read-admissions'
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence o ON o.graph_name = r.graph_name AND o.coordinate = r.coordinate
  JOIN graphitron_occurrence held
    ON held.graph_name = o.graph_name AND held.element_coordinate = o.element_coordinate
   AND held.coordinate <> o.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE r.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_read_exclusion e
                    WHERE e.graph_name = r.graph_name AND e.coordinate = r.coordinate)
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_read_exclusion e
                WHERE e.graph_name = held.graph_name AND e.coordinate = held.coordinate)
UNION ALL
-- A child read run once on each tenant the request may see that the store does not load, at the
-- @tenantFanOut, the detail naming the first reason by name: only the store's load runs a read once
-- per tenant, and the schema walk would run it on one connection. Which fields take the marker is
-- refused on its own terms elsewhere, so a read reaching here is one those refusals miss; it empties
-- as the load takes the stored exclusions. One detail, not one per reason: the code is a backstop no
-- valid schema reaches, and one reason is enough to say why. A root is not judged here: what holds a
-- root back is decided where its query is built, not stored as an exclusion.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column,
       'TENANT_FAN_OUT_NOT_LOADED', MIN(e.exclusion), 'occurrence-read-admissions'
  FROM graphitron_occurrence_fan_out fo
  JOIN graphitron_occurrence_read_exclusion e ON e.graph_name = fo.graph_name AND e.coordinate = fo.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = fo.graph_name AND o.coordinate = fo.coordinate
  JOIN graphitron_directive_application_authored s
    ON s.graph_name = o.graph_name AND s.coordinate = o.element_coordinate
   AND s.directive_name = 'tenantFanOut'
 WHERE fo.graph_name = ?1
 GROUP BY s.graph_name, s.source_name, s.source_line, s.source_column
UNION ALL
-- A child read over participants on tables of their own that no key read off the parent's value
-- keys, at the field, the detail the class the parent holds where the object rules claim one: only
-- the store's load reads children over such participants, and with no key it has nothing to batch
-- the parents by. The author's fix is NO_KEY_FROM_PARENT's, a member of the parent's class returning
-- records of the table the field's path starts at.
SELECT o.graph_name, el.source_name, el.source_line, el.source_column,
       'NO_KEY_FROM_PARENT', MIN(co.class_name), 'occurrence-read-admissions'
  FROM graphitron_occurrence_read_exclusion e
  JOIN graphitron_occurrence o ON o.graph_name = e.graph_name AND o.coordinate = e.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  LEFT JOIN graphitron_occurrence_source_claim_object co
    ON co.graph_name = e.graph_name AND co.coordinate = e.coordinate
 WHERE e.graph_name = ?1 AND e.exclusion = 'KEY'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                WHERE x.graph_name = e.graph_name AND x.coordinate = e.coordinate
                  AND x.recognized_by = 'TABLE')
 GROUP BY o.graph_name, el.source_name, el.source_line, el.source_column
