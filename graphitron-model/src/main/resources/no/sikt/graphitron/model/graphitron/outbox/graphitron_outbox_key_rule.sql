-- One accessor of the handle class under the property name $session.<member> names, the slots the
-- class declares itself: graphitron_session_handle_member's rows, read off the tables it joins.
WITH handle_member (graph_name, member_name, source_name, class_name, method_name, descriptor) AS (
  SELECT handle.graph_name, slot.slot_name, slot.source_name, slot.class_name, slot.method_name,
         slot.descriptor
    FROM store_graph_session_handle handle
    JOIN code_graph_class source
      ON source.graph_name = handle.graph_name AND source.class_name = handle.handle_class
    JOIN code_read_slot slot
      ON slot.source_name = source.source_name AND slot.class_name = source.class_name
   WHERE handle.graph_name = ?1 AND (slot.declaring_class = slot.class_name)
),
written (graph_name, coordinate, ordinal, key_name, origin, position, bound_to) AS (
  SELECT m.graph_name, m.coordinate, m.ordinal, p.target_name, 'MESSAGE', p.position, p.bound_to
    FROM graphitron_outbox_message m
    JOIN graphitron_argmapping_site s
      ON s.graph_name = m.graph_name AND s.directive_name = 'outbox'
     AND s.coordinate = m.coordinate AND s.ordinal = m.ordinal
    JOIN graphitron_ast_argmapping_pair_entry p
      ON p.graph_name = s.graph_name AND p.source_name = s.source_name
     AND p.source_line = s.source_line AND p.source_column = s.source_column AND p.target_kind = 'NAME'
 WHERE m.graph_name = ?1
  UNION ALL
  SELECT m.graph_name, m.coordinate, m.ordinal, c.key_name, 'COMMON', c.position, c.bound_to
    FROM graphitron_outbox_message m
    -- Outer, so the message drives and each probes the handful of common entries; inner, the
    -- planner drives from the entries and reads the graph's messages once for each.
    LEFT JOIN store_graph_outbox_payload_entry c ON c.graph_name = m.graph_name
   WHERE m.graph_name = ?1 AND (c.key_name IS NOT NULL)
),
-- Each key once: the message's own entry before a common one, and of two the first written; an entry
-- none of the same key outranks.
ranked (graph_name, coordinate, ordinal, key_name, origin, position, bound_to) AS (
  SELECT w.graph_name, w.coordinate, w.ordinal, w.key_name, w.origin, w.position, w.bound_to
    FROM written w
   WHERE w.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM written b
                      WHERE b.graph_name = w.graph_name AND b.coordinate = w.coordinate
                        AND b.ordinal = w.ordinal AND b.key_name = w.key_name
                        AND ((b.origin = 'MESSAGE' AND w.origin = 'COMMON')
                          OR (b.origin = w.origin AND b.position < w.position))))
),
-- The types a payload carries: text, the numbers, a boolean, a character, a BigDecimal, a
-- BigInteger, a UUID or a java.time value, boxed or not.
carriable (class_name) AS (
  VALUES ('java.lang.String'), ('java.lang.Boolean'), ('java.lang.Byte'), ('java.lang.Short'),
         ('java.lang.Integer'), ('java.lang.Long'), ('java.lang.Float'), ('java.lang.Double'),
         ('java.lang.Character'), ('java.math.BigDecimal'), ('java.math.BigInteger'),
         ('java.util.UUID'), ('java.time.LocalDate'), ('java.time.LocalDateTime'),
         ('java.time.LocalTime'), ('java.time.OffsetDateTime'), ('java.time.Instant'),
         ('boolean'), ('byte'), ('short'), ('int'), ('long'), ('float'), ('double'), ('char')
),
-- The one node type bound to a table, and whether its node key is the table's primary key: what
-- a node id is encoded from without another read. Every reader asks for the table's only node.
node_table (graph_name, table_source_name, table_schema, table_name, node_type_name, node_types,
            key_is_primary) AS (
  SELECT t.graph_name, t.table_source_name, t.table_schema, t.table_name,
         t.node_type_name, t.node_count,
         CASE WHEN (SELECT COUNT(*) FROM graphitron_node_keycolumn k
                     WHERE k.graph_name = t.graph_name AND k.type_name = t.node_type_name)
                 = (SELECT COUNT(*) FROM sql_primary_key pk
                      JOIN sql_constraint_column cc
                        ON cc.source_name = pk.source_name AND cc.table_schema = pk.table_schema
                       AND cc.table_name = pk.table_name AND cc.constraint_name = pk.constraint_name
                     WHERE pk.source_name = t.table_source_name AND pk.table_schema = t.table_schema
                       AND pk.table_name = t.table_name)
               AND NOT EXISTS (SELECT 1 FROM graphitron_node_keycolumn k
                                WHERE k.graph_name = t.graph_name AND k.type_name = t.node_type_name
                                  AND NOT EXISTS (SELECT 1 FROM sql_primary_key pk
                                                   JOIN sql_constraint_column cc
                                                     ON cc.source_name = pk.source_name
                                                    AND cc.table_schema = pk.table_schema
                                                    AND cc.table_name = pk.table_name
                                                    AND cc.constraint_name = pk.constraint_name
                                                  WHERE pk.source_name = t.table_source_name
                                                    AND pk.table_schema = t.table_schema
                                                    AND pk.table_name = t.table_name
                                                    AND cc.column_name = k.column_name))
              THEN TRUE ELSE FALSE END
    FROM graphitron_node_table t
   WHERE t.graph_name = ?1 AND (t.node_count = 1)
)
SELECT r.graph_name,
       r.coordinate,
       r.ordinal,
       r.key_name,
       r.origin,
       r.position,
       CASE WHEN LEFT(r.bound_to, 7) = '$result' THEN 'RESULT'
            WHEN LEFT(r.bound_to, 7) = '$scope.' THEN 'SCOPE'
            WHEN LEFT(r.bound_to, 9) = '$session.' THEN 'SESSION_MEMBER'
            ELSE 'ARGUMENT' END AS fill,
       CASE WHEN r.bound_to = '$result' THEN 'ROOT'
            WHEN LEFT(r.bound_to, 8) = '$result.'
              THEN CASE WHEN nid.coordinate IS NOT NULL THEN 'NODE_ID' ELSE 'COLUMN' END END AS reads,
       CASE WHEN r.bound_to = '$result' THEN CAST(NULL AS VARCHAR)
            WHEN LEFT(r.bound_to, 8) = '$result.' THEN SUBSTRING(r.bound_to, 9)
            WHEN LEFT(r.bound_to, 7) = '$scope.' THEN SUBSTRING(r.bound_to, 8)
            WHEN LEFT(r.bound_to, 9) = '$session.' THEN SUBSTRING(r.bound_to, 10)
            ELSE r.bound_to END AS source_path,
       CASE WHEN LEFT(r.bound_to, 1) <> '$' THEN COALESCE(ld.landing_coordinate, dc.landing_coordinate)
            WHEN LEFT(r.bound_to, 8) = '$result.' THEN ld.landing_coordinate END AS landing_coordinate,
       CASE WHEN LEFT(r.bound_to, 1) <> '$' THEN dc.column_name ELSE tc.column_name END AS column_name,
       CASE WHEN r.bound_to = '$result' OR (LEFT(r.bound_to, 8) = '$result.' AND nid.coordinate IS NOT NULL)
            THEN nt.node_type_name
            WHEN LEFT(r.bound_to, 1) <> '$' THEN dc.node_type_name END AS node_type_name,
       dc.key_position,
       CAST(NULL AS VARCHAR) AS outcome_type_name,
       CAST(NULL AS VARCHAR) AS errors_field_name
  FROM ranked r
  JOIN graphitron_outbox_message m
    ON m.graph_name = r.graph_name AND m.coordinate = r.coordinate AND m.ordinal = r.ordinal
  LEFT JOIN graphitron_occurrence_producer_write w
    ON w.graph_name = m.graph_name AND w.coordinate = m.occurrence_coordinate_ref
  LEFT JOIN node_table nt
    ON nt.graph_name = r.graph_name AND nt.table_source_name = w.table_source_name
   AND nt.table_schema = w.table_schema AND nt.table_name = w.table_name AND nt.node_types = 1
  -- Where the key's path lands under the call, whole: every name consumed.
  LEFT JOIN (SELECT l.graph_name, l.coordinate, l.ordinal, l.target_name, MIN(l.call_coordinate),
                    MIN(l.landing_coordinate)
               FROM graphitron_argmapping_landing l
              WHERE l.graph_name = ?1 AND l.directive_name = 'outbox' AND l.trailing_name IS NULL
              GROUP BY l.graph_name, l.coordinate, l.ordinal, l.target_name)
            ld (graph_name, coordinate, ordinal, key_name, call_coordinate, landing_coordinate)
    ON ld.graph_name = r.graph_name AND ld.coordinate = r.coordinate AND ld.ordinal = r.ordinal
   AND ld.key_name = r.key_name
  -- The key column an argument path names past a node id, which the key decodes: the id it lands
  -- on, the node type whose id it is and the column.
  LEFT JOIN (SELECT DISTINCT kc.graph_name, kc.coordinate, kc.ordinal, kc.target_name,
                    kc.landing_coordinate, n.node_type_name, n.column_name, kc.position
               FROM graphitron_argmapping_landing_key_column kc
               JOIN graphitron_occurrence_node_id n
                 ON n.graph_name = kc.graph_name AND n.coordinate = kc.landing_coordinate
                AND n.bound = kc.bound AND n.position = kc.position
              WHERE kc.graph_name = ?1 AND kc.directive_name = 'outbox')
            dc (graph_name, coordinate, ordinal, key_name, landing_coordinate, node_type_name,
                column_name, key_position)
    ON dc.graph_name = r.graph_name AND dc.coordinate = r.coordinate AND dc.ordinal = r.ordinal
   AND dc.key_name = r.key_name AND LEFT(r.bound_to, 1) <> '$'
  -- The node id a $result field packs, off its landed occurrence, at the written table.
  LEFT JOIN (SELECT DISTINCT graph_name, coordinate, table_source_name, table_schema, table_name
               FROM graphitron_occurrence_node_id) nid
    ON nid.graph_name = r.graph_name AND nid.coordinate = ld.landing_coordinate
   AND LEFT(r.bound_to, 8) = '$result.'
   AND nid.table_source_name = w.table_source_name AND nid.table_schema = w.table_schema
   AND nid.table_name = w.table_name
  -- The column a $result field reads, off its landed occurrence, at the written table.
  LEFT JOIN graphitron_occurrence_column tc
    ON tc.graph_name = r.graph_name AND tc.coordinate = ld.landing_coordinate
   AND LEFT(r.bound_to, 8) = '$result.'
   AND tc.table_source_name = w.table_source_name AND tc.table_schema = w.table_schema
   AND tc.table_name = w.table_name
 WHERE r.graph_name = ?1 AND (((r.origin = 'MESSAGE' AND r.bound_to = '$result' AND w.kind IS NOT NULL AND m.written_in = 'FIELD_TRANSACTION'
         AND nt.node_type_name IS NOT NULL AND nt.key_is_primary)
     OR (r.origin = 'MESSAGE' AND LEFT(r.bound_to, 8) = '$result.' AND w.kind IS NOT NULL
         AND m.written_in = 'FIELD_TRANSACTION'
         AND POSITION('.' IN SUBSTRING(r.bound_to, 9)) = 0
         AND ((nid.coordinate IS NOT NULL AND nt.node_type_name IS NOT NULL AND nt.key_is_primary)
              OR (nid.coordinate IS NULL AND tc.column_name IS NOT NULL AND w.kind <> 'DELETE')))
     OR (LEFT(r.bound_to, 7) = '$scope.'
         AND SUBSTRING(r.bound_to, 8) IN ('coordinate', 'operationName', 'alias'))
     -- One member of the session handle, offered by exactly one accessor whose yield a payload can
     -- carry.
     OR (LEFT(r.bound_to, 9) = '$session.'
         AND (SELECT COUNT(*) FROM handle_member hm
               WHERE hm.graph_name = r.graph_name AND hm.member_name = SUBSTRING(r.bound_to, 10)) = 1
         AND EXISTS (SELECT 1 FROM handle_member hm
                       JOIN code_read_slot cs
                         ON cs.source_name = hm.source_name AND cs.class_name = hm.class_name
                        AND cs.method_name = hm.method_name AND cs.descriptor = hm.descriptor
                      WHERE hm.graph_name = r.graph_name AND hm.member_name = SUBSTRING(r.bound_to, 10)
                        AND cs.slot_type IN (SELECT class_name FROM carriable)))
     OR (r.origin = 'MESSAGE' AND LEFT(r.bound_to, 1) <> '$'
         AND (ld.landing_coordinate IS NOT NULL OR dc.landing_coordinate IS NOT NULL))))
UNION ALL
-- A $result over a service's returned value: bare, a scalar return a payload can carry; a path read
-- whole ending on a member a payload can carry; or ending after a record lifted onto a node type's
-- table, on that node's id whose key is the table's primary key. Gated on when the message is
-- written, not on its outcome: only a message written in the field's transaction, after the service
-- returned, has a returned value to read. A message written in each transaction a service that owns
-- its transactions commits is written before it returns, so its $result is left unkeyed, for the
-- defect rule to refuse.
SELECT r.graph_name,
       r.coordinate,
       r.ordinal,
       r.key_name,
       r.origin,
       r.position,
       'RESULT' AS fill,
       CASE WHEN r.bound_to = '$result' THEN 'ROOT'
            WHEN rec.step_coordinate IS NOT NULL THEN 'NODE_ID' ELSE 'MEMBER' END AS reads,
       CASE WHEN r.bound_to = '$result' THEN CAST(NULL AS VARCHAR) ELSE SUBSTRING(r.bound_to, 9) END AS source_path,
       ld.landing_coordinate,
       CAST(NULL AS VARCHAR) AS column_name,
       CASE WHEN rec.step_coordinate IS NOT NULL
            THEN (SELECT MIN(oni.node_type_name) FROM graphitron_occurrence_node_id oni
                   WHERE oni.graph_name = r.graph_name AND oni.coordinate = ld.landing_coordinate) END AS node_type_name,
       CAST(NULL AS INT) AS key_position,
       CAST(NULL AS VARCHAR) AS outcome_type_name,
       CAST(NULL AS VARCHAR) AS errors_field_name
  FROM ranked r
  JOIN graphitron_outbox_message m
    ON m.graph_name = r.graph_name AND m.coordinate = r.coordinate AND m.ordinal = r.ordinal
  JOIN graphitron_occurrence_producer op
    ON op.graph_name = m.graph_name AND op.coordinate = m.occurrence_coordinate_ref
   AND op.kind = 'SERVICE'
  JOIN graphitron_field rf ON rf.graph_name = m.graph_name AND rf.coordinate = m.coordinate
  JOIN graphitron_field_target rt
    ON rt.graph_name = rf.graph_name AND rt.type_name = rf.type_name AND rt.field_name = rf.field_name
  -- Where the key's path lands under the call, whole: every name consumed.
  LEFT JOIN (SELECT l.graph_name, l.coordinate, l.ordinal, l.target_name, MIN(l.call_coordinate),
                    MIN(l.landing_coordinate)
               FROM graphitron_argmapping_landing l
              WHERE l.graph_name = ?1 AND l.directive_name = 'outbox' AND l.trailing_name IS NULL
              GROUP BY l.graph_name, l.coordinate, l.ordinal, l.target_name)
            ld (graph_name, coordinate, ordinal, key_name, call_coordinate, landing_coordinate)
    ON ld.graph_name = r.graph_name AND ld.coordinate = r.coordinate AND ld.ordinal = r.ordinal
   AND ld.key_name = r.key_name
  LEFT JOIN graphitron_occurrence_binding_value last
    ON last.graph_name = r.graph_name AND last.coordinate = ld.landing_coordinate
   AND last.slot_method_name IS NOT NULL
  -- The step before a $result path's last, where it reads the record a member hands back and the
  -- field lifts onto its table, through no list.
  LEFT JOIN (SELECT st.graph_name, st.coordinate, st.ordinal, st.target_name, st.step_coordinate
               FROM graphitron_argmapping_step st
               JOIN graphitron_occurrence so
                 ON so.graph_name = st.graph_name AND so.coordinate = st.step_coordinate
               JOIN graphitron_field sf
                 ON sf.graph_name = so.graph_name AND sf.coordinate = so.element_coordinate
              WHERE st.graph_name = ?1 AND st.directive_name = 'outbox'
                AND LEFT(st.bound_to, 8) = '$result.' AND st.consumed = st.segments - 1
                AND NOT sf.is_list
                AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer_lift pl
                             WHERE pl.graph_name = st.graph_name AND pl.coordinate = st.step_coordinate
                               AND pl.read = 'ACCESSOR' AND pl.arity = 'ONE'))
            rec (graph_name, coordinate, ordinal, key_name, step_coordinate)
    ON rec.graph_name = r.graph_name AND rec.coordinate = r.coordinate AND rec.ordinal = r.ordinal
   AND rec.key_name = r.key_name
 WHERE r.graph_name = ?1 AND (r.origin = 'MESSAGE' AND NOT rf.is_list AND m.written_in = 'FIELD_TRANSACTION'
   AND ((r.bound_to = '$result'
         AND EXISTS (SELECT 1 FROM graphitron_type st
                      WHERE st.graph_name = rt.graph_name AND st.type_name = rt.target_type_name
                        AND st.kind IN ('SCALAR', 'ENUM'))
         -- The method the field's @service reference resolved to, read off the reference itself.
         AND EXISTS (SELECT 1 FROM graphitron_code_reference rr
                       JOIN code_method mm
                         ON mm.source_name = rr.method_source_name AND mm.class_name = rr.method_class_name
                        AND mm.method_name = rr.method_name AND mm.descriptor = rr.method_descriptor
                      WHERE rr.graph_name = r.graph_name AND rr.type_name = rf.type_name
                        AND rr.field_name = rf.field_name AND rr.directive_name = 'service'
                        AND mm.result_erased_class IN (SELECT class_name FROM carriable)))
     OR (LEFT(r.bound_to, 8) = '$result.' AND last.coordinate IS NOT NULL
         -- A service path read whole: every step before the last reads a value off its object and
         -- holds one, so the last is reached through members and objects passed through; and the
         -- last is no list.
         AND EXISTS (SELECT 1
                       FROM (SELECT st.graph_name, st.coordinate, st.ordinal, st.target_name, st.consumed,
                                    st.segments, sf.is_list,
                                    CASE WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_binding_value v
                                                       WHERE v.graph_name = st.graph_name
                                                         AND v.coordinate = st.step_coordinate)
                                         THEN 1 ELSE 0 END
                               FROM graphitron_argmapping_step st
                               JOIN graphitron_occurrence so
                                 ON so.graph_name = st.graph_name AND so.coordinate = st.step_coordinate
                               JOIN graphitron_field sf
                                 ON sf.graph_name = so.graph_name AND sf.coordinate = so.element_coordinate
                              WHERE st.graph_name = ?1 AND st.directive_name = 'outbox'
                                AND LEFT(st.bound_to, 8) = '$result.')
                            sr (graph_name, coordinate, ordinal, key_name, consumed, segments, is_list,
                                value_read)
                      WHERE sr.graph_name = r.graph_name AND sr.coordinate = r.coordinate
                        AND sr.ordinal = r.ordinal AND sr.key_name = r.key_name
                      GROUP BY sr.graph_name, sr.coordinate, sr.ordinal, sr.key_name
                     HAVING COUNT(*) = MIN(sr.segments)
                        AND SUM(CASE WHEN sr.consumed < sr.segments AND (sr.is_list OR sr.value_read = 0)
                                     THEN 1 ELSE 0 END) = 0
                        AND SUM(CASE WHEN sr.consumed = sr.segments AND sr.is_list THEN 1 ELSE 0 END) = 0)
         AND EXISTS (SELECT 1 FROM code_read_slot cs
                      WHERE cs.source_name = last.slot_source_name AND cs.class_name = last.slot_class_name
                        AND cs.method_name = last.slot_method_name AND cs.descriptor = last.slot_descriptor
                        AND COALESCE(cs.delivery, 'DIRECT') <> 'MANY'
                        AND cs.slot_type IN (SELECT class_name FROM carriable)))
     OR (LEFT(r.bound_to, 8) = '$result.' AND rec.step_coordinate IS NOT NULL
         -- Every step before that one reads a value off its object and holds one.
         AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_step pr
                           JOIN graphitron_occurrence pso
                             ON pso.graph_name = pr.graph_name AND pso.coordinate = pr.step_coordinate
                           JOIN graphitron_field psf
                             ON psf.graph_name = pso.graph_name AND psf.coordinate = pso.element_coordinate
                          WHERE pr.graph_name = r.graph_name AND pr.coordinate = r.coordinate
                            AND pr.ordinal = r.ordinal AND pr.target_name = r.key_name
                            AND pr.directive_name = 'outbox' AND LEFT(pr.bound_to, 8) = '$result.'
                            AND pr.consumed < pr.segments - 1
                            AND (psf.is_list
                                 OR NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_value pv
                                                 WHERE pv.graph_name = pr.graph_name
                                                   AND pv.coordinate = pr.step_coordinate)))
         AND EXISTS (SELECT 1 FROM graphitron_occurrence_node_id oni
                      JOIN node_table nt2
                        ON nt2.graph_name = oni.graph_name AND nt2.table_source_name = oni.table_source_name
                       AND nt2.table_schema = oni.table_schema AND nt2.table_name = oni.table_name
                       AND nt2.node_types = 1 AND nt2.key_is_primary
                       AND nt2.node_type_name = oni.node_type_name
                     WHERE oni.graph_name = r.graph_name AND oni.coordinate = ld.landing_coordinate))))
UNION ALL
-- An $error path on an ERROR message, resolved against the errors field graphitron_producer_outcome
-- names for the field: __typename, the error type's name, which no type declares as a field; or a
-- field every error type the errors field holds declares, with one type among them, so the payload
-- has one shape whichever error it was.
SELECT r.graph_name,
       r.coordinate,
       r.ordinal,
       r.key_name,
       r.origin,
       r.position,
       'ERROR' AS fill,
       CAST(NULL AS VARCHAR) AS reads,
       SUBSTRING(r.bound_to, 8) AS source_path,
       CAST(NULL AS VARCHAR) AS landing_coordinate,
       CAST(NULL AS VARCHAR) AS column_name,
       CAST(NULL AS VARCHAR) AS node_type_name,
       CAST(NULL AS INT) AS key_position,
       po.outcome_type_name,
       po.errors_field_name
  FROM ranked r
  JOIN graphitron_outbox_message m
    ON m.graph_name = r.graph_name AND m.coordinate = r.coordinate AND m.ordinal = r.ordinal
  JOIN graphitron_field f ON f.graph_name = m.graph_name AND f.coordinate = m.coordinate
  JOIN graphitron_producer_outcome po
    ON po.graph_name = f.graph_name AND po.type_name = f.type_name AND po.field_name = f.field_name
 WHERE r.graph_name = ?1 AND (r.origin = 'MESSAGE' AND m.outcome = 'ERROR' AND LEFT(r.bound_to, 7) = '$error.'
   AND (SUBSTRING(r.bound_to, 8) = '__typename'
        -- The error types the errors field holds: the members of the union or interface it is typed
        -- as, or the one @error type itself.
        OR (NOT EXISTS (SELECT 1
                          FROM (SELECT er.graph_name, er.type_name, er.field_name, tm.member_type_name
                                  FROM graphitron_errors_field er
                                  JOIN graphitron_type_member tm
                                    ON tm.graph_name = er.graph_name AND tm.container_name = er.container_name
                                   AND tm.member_kind = 'OBJECT'
                                 WHERE er.graph_name = ?1
                                UNION ALL
                                SELECT er.graph_name, er.type_name, er.field_name, er.container_name
                                  FROM graphitron_errors_field er
                                  JOIN graphitron_type t ON t.graph_name = er.graph_name AND t.type_name = er.container_name
                                 WHERE er.graph_name = ?1 AND t.kind = 'OBJECT')
                               em (graph_name, type_name, field_name, member_type_name)
                         WHERE em.graph_name = po.graph_name AND em.type_name = po.outcome_type_name
                           AND em.field_name = po.errors_field_name
                           AND NOT EXISTS (SELECT 1 FROM graphitron_field ef
                                            WHERE ef.graph_name = em.graph_name
                                              AND ef.type_name = em.member_type_name
                                              AND ef.field_name = SUBSTRING(r.bound_to, 8)))
            AND (SELECT COUNT(DISTINCT ef.type_sdl)
                   FROM (SELECT er.graph_name, er.type_name, er.field_name, tm.member_type_name
                               FROM graphitron_errors_field er
                               JOIN graphitron_type_member tm
                                 ON tm.graph_name = er.graph_name AND tm.container_name = er.container_name
                                AND tm.member_kind = 'OBJECT'
                              WHERE er.graph_name = ?1
                             UNION ALL
                             SELECT er.graph_name, er.type_name, er.field_name, er.container_name
                               FROM graphitron_errors_field er
                               JOIN graphitron_type t ON t.graph_name = er.graph_name AND t.type_name = er.container_name
                              WHERE er.graph_name = ?1 AND t.kind = 'OBJECT')
                            em (graph_name, type_name, field_name, member_type_name)
                   JOIN graphitron_field ef
                     ON ef.graph_name = em.graph_name AND ef.type_name = em.member_type_name
                    AND ef.field_name = SUBSTRING(r.bound_to, 8)
                  WHERE em.graph_name = po.graph_name AND em.type_name = po.outcome_type_name
                    AND em.field_name = po.errors_field_name) = 1)))
