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
            WHEN LEFT(r.bound_to, 9) = '$session.'
              THEN (SELECT sm.member_name FROM graphitron_spelled_session_member sm
                     WHERE sm.graph_name = r.graph_name AND sm.spelling = r.bound_to)
            ELSE r.bound_to END AS source_path,
       CASE WHEN LEFT(r.bound_to, 1) <> '$' THEN COALESCE(ld.landing_coordinate, dc.landing_coordinate)
            WHEN LEFT(r.bound_to, 8) = '$result.' THEN COALESCE(ld.landing_coordinate, dc.landing_coordinate) END AS landing_coordinate,
       CASE WHEN LEFT(r.bound_to, 1) <> '$' OR dc.key_position IS NOT NULL THEN dc.column_name
            ELSE tc.column_name END AS column_name,
       CASE WHEN r.bound_to = '$result' OR (LEFT(r.bound_to, 8) = '$result.' AND nid.coordinate IS NOT NULL)
            THEN nt.node_type_name
            WHEN LEFT(r.bound_to, 1) <> '$' THEN dc.node_type_name END AS node_type_name,
       dc.key_position,
       CAST(NULL AS VARCHAR) AS outcome_type_name,
       CAST(NULL AS VARCHAR) AS errors_field_name
  FROM graphitron_outbox_written_key r
  JOIN graphitron_outbox_message m
    ON m.graph_name = r.graph_name AND m.coordinate = r.coordinate AND m.ordinal = r.ordinal
  LEFT JOIN graphitron_occurrence_producer_write w
    ON w.graph_name = m.graph_name AND w.coordinate = m.occurrence_coordinate_ref
  -- The one node bound to the written table, where its key is the table's primary key: what a node
  -- id is encoded from without another read.
  LEFT JOIN (SELECT t.graph_name, t.table_source_name, t.table_schema, t.table_name, t.node_type_name
               FROM graphitron_node_table t
               JOIN graphitron_node_key_is_primary kp
                 ON kp.graph_name = t.graph_name AND kp.type_name = t.node_type_name
              WHERE t.graph_name = ?1 AND t.node_count = 1) nt
    ON nt.graph_name = r.graph_name AND nt.table_source_name = w.table_source_name
   AND nt.table_schema = w.table_schema AND nt.table_name = w.table_name
  -- Where the key's path lands under the call, whole: every name consumed.
  LEFT JOIN (SELECT l.graph_name, l.coordinate, l.ordinal, l.target_name, MIN(l.call_coordinate),
                    MIN(l.landing_coordinate)
               FROM graphitron_argmapping_landing_occurrence l
              WHERE l.graph_name = ?1 AND l.directive_name = 'outbox' AND l.trailing_name IS NULL
              GROUP BY l.graph_name, l.coordinate, l.ordinal, l.target_name)
            ld (graph_name, coordinate, ordinal, key_name, call_coordinate, landing_coordinate)
    ON ld.graph_name = r.graph_name AND ld.coordinate = r.coordinate AND ld.ordinal = r.ordinal
   AND ld.key_name = r.key_name
  -- The key column an argument or $result path names past a node id: the id it lands on, the node
  -- type whose id it is and the column, or the key slot of a node a @construct builds, which has no
  -- column. An argument key decodes it out of the id; a $result key reads it off the written row.
  LEFT JOIN (SELECT DISTINCT kc.graph_name, kc.coordinate, kc.ordinal, kc.target_name,
                    kc.landing_coordinate, kc.node_type_name, COALESCE(n.column_name, w.spelling), kc.position
               FROM graphitron_argmapping_landing_key_column kc
               LEFT JOIN graphitron_occurrence_node_id n
                 ON n.graph_name = kc.graph_name AND n.coordinate = kc.landing_coordinate
                AND n.node_type_name = kc.node_type_name AND n.position = kc.position
               LEFT JOIN graphitron_node_key_written w
                 ON w.graph_name = kc.graph_name AND w.type_name = kc.node_type_name
                AND w.position = kc.position AND w.backing = 'CONSTRUCTED'
              WHERE kc.graph_name = ?1 AND kc.directive_name = 'outbox'
                AND (n.column_name IS NOT NULL OR w.spelling IS NOT NULL))
            dc (graph_name, coordinate, ordinal, key_name, landing_coordinate, node_type_name,
                column_name, key_position)
    ON dc.graph_name = r.graph_name AND dc.coordinate = r.coordinate AND dc.ordinal = r.ordinal
   AND dc.key_name = r.key_name AND (LEFT(r.bound_to, 1) <> '$' OR LEFT(r.bound_to, 8) = '$result.')
  -- The node id a $result field packs, off its landed occurrence, at the written table: where the
  -- path stops on it, or names a key column past it.
  LEFT JOIN (SELECT DISTINCT graph_name, coordinate, table_source_name, table_schema, table_name
               FROM graphitron_occurrence_node_id) nid
    ON nid.graph_name = r.graph_name AND nid.coordinate = COALESCE(ld.landing_coordinate, dc.landing_coordinate)
   AND LEFT(r.bound_to, 8) = '$result.'
   AND nid.table_source_name = w.table_source_name AND nid.table_schema = w.table_schema
   AND nid.table_name = w.table_name
  -- The column a $result field reads, off its landed occurrence, at the written table.
  LEFT JOIN graphitron_occurrence_column tc
    ON tc.graph_name = r.graph_name AND tc.coordinate = ld.landing_coordinate
   AND LEFT(r.bound_to, 8) = '$result.'
   AND tc.table_source_name = w.table_source_name AND tc.table_schema = w.table_schema
   AND tc.table_name = w.table_name
 WHERE r.graph_name = ?1 AND (((r.origin = 'MESSAGE' AND r.bound_to = '$result' AND w.kind IS NOT NULL AND m.written_in IN ('FIELD_TRANSACTION', 'AFTER_SERVICE')
         AND nt.node_type_name IS NOT NULL)
     OR (r.origin = 'MESSAGE' AND LEFT(r.bound_to, 8) = '$result.' AND w.kind IS NOT NULL
         AND m.written_in IN ('FIELD_TRANSACTION', 'AFTER_SERVICE')
         AND (POSITION('.' IN SUBSTRING(r.bound_to, 9)) = 0 OR dc.key_position IS NOT NULL)
         AND ((nid.coordinate IS NOT NULL AND nt.node_type_name IS NOT NULL)
              OR (nid.coordinate IS NULL AND tc.column_name IS NOT NULL AND w.kind <> 'DELETE')))
     OR (r.origin = 'MESSAGE' AND LEFT(r.bound_to, 7) = '$scope.'
         AND SUBSTRING(r.bound_to, 8) IN (SELECT sc.name FROM graphitron_outbox_scope_member sc))
     -- One member of the session handle, offered by exactly one accessor whose yield a payload can
     -- carry, the member being the one the spelling names. A common payload's entries are judged
     -- once for the graph, by the payload key rule, and copied below.
     OR (r.origin = 'MESSAGE' AND (SELECT COUNT(*) FROM graphitron_spelled_session_member sm
            JOIN graphitron_session_handle_member hm
              ON hm.graph_name = sm.graph_name AND hm.member_name = sm.member_name
           WHERE sm.graph_name = r.graph_name AND sm.spelling = r.bound_to) = 1
         AND EXISTS (SELECT 1 FROM graphitron_spelled_session_member sm
                       JOIN graphitron_session_handle_member hm
                         ON hm.graph_name = sm.graph_name AND hm.member_name = sm.member_name
                       JOIN code_read_slot cs
                         ON cs.source_name = hm.source_name AND cs.class_name = hm.class_name
                        AND cs.method_name = hm.method_name AND cs.descriptor = hm.descriptor
                      WHERE sm.graph_name = r.graph_name AND sm.spelling = r.bound_to
                        AND cs.slot_type IN (SELECT class_name FROM graphitron_outbox_carriable_class)))
     OR (r.origin = 'MESSAGE' AND LEFT(r.bound_to, 1) <> '$'
         AND (ld.landing_coordinate IS NOT NULL OR dc.landing_coordinate IS NOT NULL))))
UNION ALL
-- A common payload's key, as the graph's payload keys resolved it once.
SELECT r.graph_name,
       r.coordinate,
       r.ordinal,
       r.key_name,
       r.origin,
       r.position,
       pk.fill,
       CAST(NULL AS VARCHAR) AS reads,
       pk.source_path,
       CAST(NULL AS VARCHAR) AS landing_coordinate,
       CAST(NULL AS VARCHAR) AS column_name,
       CAST(NULL AS VARCHAR) AS node_type_name,
       CAST(NULL AS INT) AS key_position,
       CAST(NULL AS VARCHAR) AS outcome_type_name,
       CAST(NULL AS VARCHAR) AS errors_field_name
  FROM graphitron_outbox_written_key r
  JOIN graphitron_outbox_payload_key pk
    ON pk.graph_name = r.graph_name AND pk.payload = 'COMMON' AND pk.position = r.position
 WHERE r.graph_name = ?1 AND (r.origin = 'COMMON')
UNION ALL
-- A $result over a service's returned value: bare, a scalar return a payload can carry; a path read
-- whole ending on a member a payload can carry; or ending after a record lifted onto a node type's
-- table, on that node's id whose key is the table's primary key, or on a key column named past that
-- id, read off the record. Gated on when the message is
-- written, not on its outcome: only a message written after the call returned, in the field's
-- transaction or after a service that owns its transactions, has a returned value to read; a begin
-- message is written before it, so its $result is left unkeyed, for the defect rule to refuse.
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
       COALESCE(ld.landing_coordinate, rk.landing_coordinate) AS landing_coordinate,
       rk.column_name,
       CASE WHEN rec.step_coordinate IS NOT NULL
            THEN COALESCE(rk.node_type_name,
                          (SELECT MIN(oni.node_type_name) FROM graphitron_occurrence_node_id oni
                            WHERE oni.graph_name = r.graph_name AND oni.coordinate = ld.landing_coordinate)) END AS node_type_name,
       rk.key_position,
       CAST(NULL AS VARCHAR) AS outcome_type_name,
       CAST(NULL AS VARCHAR) AS errors_field_name
  FROM graphitron_outbox_written_key r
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
               FROM graphitron_argmapping_landing_occurrence l
              WHERE l.graph_name = ?1 AND l.directive_name = 'outbox' AND l.trailing_name IS NULL
              GROUP BY l.graph_name, l.coordinate, l.ordinal, l.target_name)
            ld (graph_name, coordinate, ordinal, key_name, call_coordinate, landing_coordinate)
    ON ld.graph_name = r.graph_name AND ld.coordinate = r.coordinate AND ld.ordinal = r.ordinal
   AND ld.key_name = r.key_name
  -- The key column a $result path names past a node id, as an argument path's is resolved.
  LEFT JOIN (SELECT DISTINCT kc.graph_name, kc.coordinate, kc.ordinal, kc.target_name,
                    kc.landing_coordinate, n.node_type_name, n.column_name, kc.position
               FROM graphitron_argmapping_landing_key_column kc
               JOIN graphitron_occurrence_node_id n
                 ON n.graph_name = kc.graph_name AND n.coordinate = kc.landing_coordinate
                AND n.node_type_name = kc.node_type_name AND n.position = kc.position
              WHERE kc.graph_name = ?1 AND kc.directive_name = 'outbox')
            rk (graph_name, coordinate, ordinal, key_name, landing_coordinate, node_type_name,
                column_name, key_position)
    ON rk.graph_name = r.graph_name AND rk.coordinate = r.coordinate AND rk.ordinal = r.ordinal
   AND rk.key_name = r.key_name AND LEFT(r.bound_to, 8) = '$result.'
  LEFT JOIN graphitron_occurrence_binding_value last
    ON last.graph_name = r.graph_name AND last.coordinate = ld.landing_coordinate
   AND last.slot_method_name IS NOT NULL
  -- The step before the one a $result path lands on, the last it consumes, where it reads the record a
  -- member hands back and the field lifts onto its table, through no list.
  LEFT JOIN (SELECT st.graph_name, st.coordinate, st.ordinal, st.target_name, st.step_coordinate, st.consumed
               FROM graphitron_argmapping_step st
               JOIN graphitron_argmapping_landing_occurrence la
                 ON la.graph_name = st.graph_name AND la.coordinate = st.coordinate
                AND la.directive_name = st.directive_name AND la.ordinal = st.ordinal AND la.owner = st.owner
                AND la.target_kind = st.target_kind AND la.target_name = st.target_name
                AND la.call_coordinate = st.call_coordinate
               JOIN graphitron_occurrence so
                 ON so.graph_name = st.graph_name AND so.coordinate = st.step_coordinate
               JOIN graphitron_field sf
                 ON sf.graph_name = so.graph_name AND sf.coordinate = so.element_coordinate
              WHERE st.graph_name = ?1 AND st.directive_name = 'outbox'
                AND LEFT(st.bound_to, 8) = '$result.'
                AND st.consumed = st.segments - CASE WHEN la.trailing_name IS NULL THEN 1 ELSE 2 END
                AND NOT sf.is_list
                AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer_lift pl
                             WHERE pl.graph_name = st.graph_name AND pl.coordinate = st.step_coordinate
                               AND pl.read = 'ACCESSOR' AND pl.arity = 'ONE'))
            rec (graph_name, coordinate, ordinal, key_name, step_coordinate, consumed)
    ON rec.graph_name = r.graph_name AND rec.coordinate = r.coordinate AND rec.ordinal = r.ordinal
   AND rec.key_name = r.key_name
 WHERE r.graph_name = ?1 AND (r.origin = 'MESSAGE' AND NOT rf.is_list AND m.written_in IN ('FIELD_TRANSACTION', 'AFTER_SERVICE')
   AND ((r.bound_to = '$result'
         AND EXISTS (SELECT 1 FROM graphitron_type st
                      WHERE st.graph_name = rt.graph_name AND st.type_name = rt.target_type_name
                        AND st.kind IN ('SCALAR', 'ENUM'))
         -- The method the field's @service reference resolved to, read off the reference itself.
         AND EXISTS (SELECT 1 FROM graphitron_code_reference rr
                       JOIN graphitron_code_reference_resolution rs
                         ON rs.graph_name = rr.graph_name AND rs.coordinate = rr.coordinate
                        AND rs.directive_name = rr.directive_name AND rs.ordinal = rr.ordinal
                        AND rs.owner = rr.owner
                       JOIN code_method mm
                         ON mm.source_name = rs.source_name AND mm.class_name = rs.class_name
                        AND mm.method_name = rs.method_name AND mm.descriptor = rs.descriptor
                      WHERE rr.graph_name = r.graph_name AND rr.type_name = rf.type_name
                        AND rr.field_name = rf.field_name AND rr.directive_name = 'service'
                        AND mm.result_erased_class IN (SELECT class_name FROM graphitron_outbox_carriable_class)))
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
                        AND cs.slot_type IN (SELECT class_name FROM graphitron_outbox_carriable_class)))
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
                            AND pr.consumed < rec.consumed
                            AND (psf.is_list
                                 OR NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_value pv
                                                 WHERE pv.graph_name = pr.graph_name
                                                   AND pv.coordinate = pr.step_coordinate)))
         -- A key column named past the id; or else the one node bound to the id's table, whose key is
         -- the table's primary key, which the id is encoded from.
         AND (rk.key_position IS NOT NULL OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id oni
                      JOIN graphitron_node_table nt2
                        ON nt2.graph_name = oni.graph_name AND nt2.table_source_name = oni.table_source_name
                       AND nt2.table_schema = oni.table_schema AND nt2.table_name = oni.table_name
                       AND nt2.node_count = 1 AND nt2.node_type_name = oni.node_type_name
                      JOIN graphitron_node_key_is_primary kp
                        ON kp.graph_name = nt2.graph_name AND kp.type_name = nt2.node_type_name
                     WHERE oni.graph_name = r.graph_name AND oni.coordinate = ld.landing_coordinate)))))
UNION ALL
-- An $error path on an ERROR message, resolved against the errors field graphitron_producer_outcome
-- names for the field: __typename, the error type's name, which no type declares as a field; or a
-- field every error type the errors field holds declares, with one type among them, so the payload
-- has one shape whichever error it was. A field whose type is an object is read only where a
-- @construct builds it on every such error type: whole, as the object it builds, or one step deeper,
-- the path's second name a String field of that object. A construct on an @error type is one of texts,
-- so its object holds texts only.
SELECT r.graph_name,
       r.coordinate,
       r.ordinal,
       r.key_name,
       r.origin,
       r.position,
       'ERROR' AS fill,
       CASE WHEN LOCATE('.', SUBSTRING(r.bound_to, 8)) > 0 THEN 'CONSTRUCT_FIELD'
            WHEN EXISTS (SELECT 1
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
                           JOIN graphitron_binding_claim c
                             ON c.graph_name = em.graph_name AND c.kind = 'CONSTRUCT'
                            AND c.coordinate = em.member_type_name || '.' || SUBSTRING(r.bound_to, 8)
                          WHERE em.graph_name = po.graph_name AND em.type_name = po.outcome_type_name
                            AND em.field_name = po.errors_field_name)
              THEN 'CONSTRUCT' END AS reads,
       SUBSTRING(r.bound_to, 8) AS source_path,
       CAST(NULL AS VARCHAR) AS landing_coordinate,
       CAST(NULL AS VARCHAR) AS column_name,
       CAST(NULL AS VARCHAR) AS node_type_name,
       CAST(NULL AS INT) AS key_position,
       po.outcome_type_name,
       po.errors_field_name
  FROM graphitron_outbox_written_key r
  JOIN graphitron_outbox_message m
    ON m.graph_name = r.graph_name AND m.coordinate = r.coordinate AND m.ordinal = r.ordinal
  JOIN graphitron_field f ON f.graph_name = m.graph_name AND f.coordinate = m.coordinate
  JOIN graphitron_producer_outcome po
    ON po.graph_name = f.graph_name AND po.type_name = f.type_name AND po.field_name = f.field_name
 WHERE r.graph_name = ?1 AND (r.origin = 'MESSAGE' AND m.outcome = 'ERROR' AND LEFT(r.bound_to, 7) = '$error.'
   AND (SUBSTRING(r.bound_to, 8) = '__typename'
        -- The error types the errors field holds: the members of the union or interface it is typed
        -- as, or the one @error type itself. Each declares the path's first field.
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
                                              AND ef.field_name = CASE WHEN LOCATE('.', SUBSTRING(r.bound_to, 8)) = 0 THEN SUBSTRING(r.bound_to, 8) ELSE LEFT(SUBSTRING(r.bound_to, 8), LOCATE('.', SUBSTRING(r.bound_to, 8)) - 1) END))
            -- with one type among them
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
                    AND ef.field_name = CASE WHEN LOCATE('.', SUBSTRING(r.bound_to, 8)) = 0 THEN SUBSTRING(r.bound_to, 8) ELSE LEFT(SUBSTRING(r.bound_to, 8), LOCATE('.', SUBSTRING(r.bound_to, 8)) - 1) END
                  WHERE em.graph_name = po.graph_name AND em.type_name = po.outcome_type_name
                    AND em.field_name = po.errors_field_name) = 1
            -- and, where that type is an object, a @construct building it on every one of them, the
            -- path ending there or on a String field of it.
            AND (SELECT COUNT(*)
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
                    AND ef.field_name = CASE WHEN LOCATE('.', SUBSTRING(r.bound_to, 8)) = 0 THEN SUBSTRING(r.bound_to, 8) ELSE LEFT(SUBSTRING(r.bound_to, 8), LOCATE('.', SUBSTRING(r.bound_to, 8)) - 1) END
                   JOIN graphitron_type et ON et.graph_name = ef.graph_name AND et.type_name = ef.named_type
                  WHERE em.graph_name = po.graph_name AND em.type_name = po.outcome_type_name
                    AND em.field_name = po.errors_field_name AND et.kind = 'OBJECT'
                    AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim c
                                     WHERE c.graph_name = ef.graph_name AND c.coordinate = ef.coordinate
                                       AND c.kind = 'CONSTRUCT')) = 0
            AND (NOT (LOCATE('.', SUBSTRING(r.bound_to, 8)) > 0)
                 OR EXISTS (SELECT 1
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
                               AND ef.field_name = CASE WHEN LOCATE('.', SUBSTRING(r.bound_to, 8)) = 0 THEN SUBSTRING(r.bound_to, 8) ELSE LEFT(SUBSTRING(r.bound_to, 8), LOCATE('.', SUBSTRING(r.bound_to, 8)) - 1) END
                              JOIN graphitron_binding_claim c
                                ON c.graph_name = ef.graph_name AND c.coordinate = ef.coordinate
                               AND c.kind = 'CONSTRUCT'
                              JOIN graphitron_field tf
                                ON tf.graph_name = ef.graph_name AND tf.type_name = ef.named_type
                               AND tf.field_name = SUBSTRING(SUBSTRING(r.bound_to, 8), LOCATE('.', SUBSTRING(r.bound_to, 8)) + 1)
                             WHERE em.graph_name = po.graph_name AND em.type_name = po.outcome_type_name
                               AND em.field_name = po.errors_field_name
                               AND tf.named_type = 'String' AND NOT tf.is_list)))))
