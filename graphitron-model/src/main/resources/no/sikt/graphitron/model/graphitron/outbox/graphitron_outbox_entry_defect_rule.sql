-- An @outbox that is not on a mutation writer that writes a table with @mutation or calls a
-- @service: no write, no message. A routine write is a writer whose @outbox is refused, its
-- transaction holding only the configured begin message; a field no occurrence reaches writes
-- nothing either.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_NOT_A_WRITE' AS code,
       CAST(NULL AS VARCHAR) AS detail, 'outbox' AS stage
  FROM graphitron_outbox_message m
 WHERE m.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_occurrence_mutation_writer w
                    WHERE w.graph_name = m.graph_name AND w.coordinate = m.occurrence_coordinate_ref
                      AND w.kind <> 'ROUTINE'))
UNION ALL
-- An @outbox in a build that configures no outbox target. The configuration has no SDL position, so
-- the fault is reported at every @outbox it leaves without one.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_NO_TARGET',
       CAST(NULL AS VARCHAR), 'outbox'
  FROM graphitron_outbox_message m
 WHERE m.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM store_graph_outbox b
                    WHERE b.graph_name = m.graph_name
                      AND (b.table_name IS NOT NULL OR b.function_name IS NOT NULL)))
UNION ALL
-- A configured target that does not resolve, reported at every @outbox it serves, the detail naming
-- why, as graphitron_outbox_target_fault states it once for the graph.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_TARGET_INVALID',
       f.fault, 'outbox'
  FROM graphitron_outbox_message m
  JOIN graphitron_outbox_target_fault f ON f.graph_name = m.graph_name
 WHERE m.graph_name = ?1
UNION ALL
-- Two @outbox with one event, at each of the two. A begin message is no part of it: every field's
-- context may carry the configured event, the field telling them apart.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_DUPLICATE_EVENT', m.event, 'outbox'
  FROM graphitron_outbox_message m
 WHERE m.graph_name = ?1 AND (m.outcome <> 'BEGIN'
   AND EXISTS (SELECT 1 FROM graphitron_outbox_message o
                WHERE o.graph_name = m.graph_name AND o.event = m.event AND o.outcome <> 'BEGIN'
                  AND (o.coordinate <> m.coordinate OR o.ordinal <> m.ordinal)))
UNION ALL
-- A key bound twice in one mapping, or also a key of the common payload: one row per @outbox, the
-- first offending key as written; the author fixes it and the next one is reported. An entry of the
-- @outbox's own mapping offends where the mapping binds its key at another position too, or the
-- common payload names it; the first is the one no offending entry precedes, by position, then by
-- where its mapping string sits. An @outbox at the same position is found through its application,
-- whose position a message carries.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_KEY_CONFLICT', p.target_name, 'outbox'
  FROM graphitron_outbox_message m
  JOIN graphitron_argmapping_site s
    ON s.graph_name = m.graph_name AND s.directive_name = 'outbox'
   AND s.coordinate = m.coordinate AND s.ordinal = m.ordinal
  JOIN graphitron_ast_argmapping_pair_entry p
    ON p.graph_name = s.graph_name AND p.source_name = s.source_name
   AND p.source_line = s.source_line AND p.source_column = s.source_column AND p.target_kind = 'NAME'
 WHERE m.graph_name = ?1 AND ((EXISTS (SELECT 1 FROM graphitron_ast_argmapping_pair_entry p2
                      WHERE p2.graph_name = p.graph_name AND p2.source_name = p.source_name
                        AND p2.source_line = p.source_line AND p2.source_column = p.source_column
                        AND p2.target_name = p.target_name AND p2.target_kind = p.target_kind
                        AND p2.position <> p.position)
          OR EXISTS (SELECT 1 FROM store_graph_outbox_payload_entry c
                      WHERE c.graph_name = m.graph_name AND c.payload = 'COMMON'
                        AND c.key_name = p.target_name))
   AND NOT EXISTS (SELECT 1
                     FROM graphql_directive_application ea
                     JOIN graphitron_outbox_message em
                       ON em.graph_name = ea.graph_name AND em.coordinate = ea.coordinate
                      AND em.ordinal = ea.ordinal
                     JOIN graphitron_argmapping_site es
                       ON es.graph_name = em.graph_name AND es.directive_name = 'outbox'
                      AND es.coordinate = em.coordinate AND es.ordinal = em.ordinal
                     JOIN graphitron_ast_argmapping_pair_entry ep
                       ON ep.graph_name = es.graph_name AND ep.source_name = es.source_name
                      AND ep.source_line = es.source_line AND ep.source_column = es.source_column
                      AND ep.target_kind = 'NAME'
                    WHERE ea.graph_name = m.graph_name AND ea.source_name = m.source_name
                      AND ea.source_line = m.source_line AND ea.source_column = m.source_column
                      AND ea.directive_name = 'outbox'
                      AND (ep.position < p.position
                           OR (ep.position = p.position
                               AND (es.source_name < s.source_name
                                    OR (es.source_name = s.source_name
                                        AND (es.source_line < s.source_line
                                             OR (es.source_line = s.source_line
                                                 AND es.source_column < s.source_column))))))
                      AND (EXISTS (SELECT 1 FROM graphitron_ast_argmapping_pair_entry ep2
                                    WHERE ep2.graph_name = ep.graph_name AND ep2.source_name = ep.source_name
                                      AND ep2.source_line = ep.source_line
                                      AND ep2.source_column = ep.source_column
                                      AND ep2.target_name = ep.target_name
                                      AND ep2.target_kind = ep.target_kind AND ep2.position <> ep.position)
                           OR EXISTS (SELECT 1 FROM store_graph_outbox_payload_entry ec
                                       WHERE ec.graph_name = em.graph_name AND ec.payload = 'COMMON'
                                         AND ec.key_name = ep.target_name))))
UNION ALL
-- The configured payloads' faults, reported at every @outbox: an entry the graph's payload keys
-- leave out, which is a key one payload names twice, a begin key the common payload names, or an
-- entry no fill reaches. Each is a fact of the graph, so the first refused entry is reported, the
-- common payload's before the begin one's, each by position.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_PAYLOAD_INVALID',
       c.key_name || ': ' || c.bound_to, 'outbox'
  FROM graphitron_outbox_message m
  JOIN store_graph_outbox_payload_entry c ON c.graph_name = m.graph_name
 WHERE m.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_outbox_payload_key k
                    WHERE k.graph_name = c.graph_name AND k.payload = c.payload AND k.position = c.position)
   AND NOT EXISTS (SELECT 1 FROM store_graph_outbox_payload_entry ec
                    WHERE ec.graph_name = c.graph_name
                      AND ((ec.payload = c.payload AND ec.position < c.position)
                           OR (ec.payload = 'COMMON' AND c.payload = 'BEGIN'))
                      AND NOT EXISTS (SELECT 1 FROM graphitron_outbox_payload_key ek
                                       WHERE ek.graph_name = ec.graph_name AND ek.payload = ec.payload
                                         AND ek.position = ec.position))
