-- The defects the macro-expansion stage raises, off the expanded schema it has just written: its
-- fields, connections, connection carriers and arguments, beside the transcription.
-- The @routine that heads a chain: the last one written at a mutation-root field.
-- An application counts where it names a routine, which is where it has a graphitron_ast_routine_entry.
WITH head (graph_name, type_name, field_name, coordinate, source_name, source_line, source_column) AS (
  SELECT r.graph_name, fe.type_name, fe.field_name, r.coordinate, r.source_name, r.source_line,
         r.source_column
    FROM graphql_directive_application r
    JOIN graphitron_ast_routine_entry re
      ON re.graph_name = r.graph_name AND re.source_name = r.source_name
     AND re.source_line = r.source_line AND re.source_column = r.source_column
    JOIN graphql_field_element fe
      ON fe.graph_name = r.graph_name AND fe.coordinate = r.coordinate
    JOIN graphql_root_operation ro
      ON ro.graph_name = fe.graph_name AND ro.type_name = fe.type_name
     AND ro.operation = 'MUTATION'
   WHERE r.graph_name = ?1 AND (r.directive_name = 'routine'
     AND r.ordinal = (SELECT MAX(r2.ordinal) FROM graphql_directive_application r2
                        JOIN graphitron_ast_routine_entry re2
                          ON re2.graph_name = r2.graph_name AND re2.source_name = r2.source_name
                         AND re2.source_line = r2.source_line AND re2.source_column = r2.source_column
                       WHERE r2.graph_name = r.graph_name AND r2.coordinate = r.coordinate
                         AND r2.directive_name = 'routine'))
)
-- A condition on the step out of a @routine write's result, at the element that writes it. The
-- write's statement holds its locks and joins nothing onward, so what it returns is re-read by its
-- key in a statement of its own, which the function's result is not part of for a condition to
-- join from; a later step's condition joins two tables of that statement and is no defect.
SELECT ce.graph_name, ce.source_name, ce.source_line, ce.source_column,
       'CONDITION_ON_WRITE_RESULT' AS code, CAST(NULL AS VARCHAR) AS detail, 'macro-expansion' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_field gf
  JOIN graphql_root_operation ro
    ON ro.graph_name = gf.graph_name AND ro.type_name = gf.type_name AND ro.operation = 'MUTATION'
  JOIN graphql_ast_element_entry el
    ON el.graph_name = gf.graph_name AND el.coordinate = gf.coordinate
  JOIN graphitron_ast_path_entry head
    ON head.graph_name = el.graph_name AND head.source_name = el.source_name
   AND head.anchor_line = el.source_line AND head.anchor_column = el.source_column AND head.place = 0
  JOIN graphitron_ast_routine_entry re
    ON re.graph_name = head.graph_name AND re.source_name = head.source_name
   AND re.source_line = head.element_line AND re.source_column = head.element_column
  JOIN graphitron_ast_path_entry first_step
    ON first_step.graph_name = head.graph_name AND first_step.source_name = head.source_name
   AND first_step.anchor_line = head.anchor_line AND first_step.anchor_column = head.anchor_column
   AND first_step.place = 1
  JOIN graphitron_ast_reference_condition_step_entry ce
    ON ce.graph_name = first_step.graph_name AND ce.source_name = first_step.source_name
   AND ce.source_line = first_step.element_line AND ce.source_column = first_step.element_column
 WHERE gf.graph_name = ?1
UNION ALL
-- A paginated return on a write. Stated for every write and not only for the chain shape:
-- the wrapper and the write are both seat-independent facts, and this relation ranks nothing,
-- so a coordinate the seat would have answered about its carrier says this as well.
SELECT h.graph_name, h.source_name, h.source_line, h.source_column,
       'CONNECTION_RETURN' AS code, NULL AS detail, 'macro-expansion' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM head h
  JOIN graphitron_field cf
    ON cf.graph_name = h.graph_name AND cf.type_name = h.type_name
   AND cf.field_name = h.field_name
  JOIN graphitron_connection ce
    ON ce.graph_name = cf.graph_name AND ce.type_name = cf.named_type
 WHERE h.graph_name = ?1
UNION ALL
-- A facets field an author declared on a connection type no @asConnection mints, at the field's
-- declaration: a connection's facets field and its facets type are graphitron's, generated from the
-- @asFacet filters of the fields returning it, and a declared one names a facets record nothing
-- builds. A declaration standing in for a type @asConnection mints is checked against the mint by
-- MINTED_TYPE_DECLARED_SHORT instead. The detail is the connection type.
SELECT fp.graph_name, el.source_name, el.source_line, el.source_column,
       'CONNECTION_FACETS_FIELD_DECLARED' AS code, fp.type_name AS detail, 'macro-expansion' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_field_position fp
  JOIN graphql_ast_element_entry el
    ON el.graph_name = fp.graph_name AND el.coordinate = fp.type_name || '.' || fp.field_name
 WHERE fp.graph_name = ?1 AND (fp.position = 'FACETS'
   AND NOT EXISTS (SELECT 1 FROM graphitron_connection_carrier c
                    WHERE c.graph_name = fp.graph_name AND c.connection_name = fp.type_name))
UNION ALL
-- A connection carrier whose resolved first default is larger than the build's maximum page size,
-- so the schema advertises a default no request can receive. Reported where the author wrote the
-- default: at the first argument's declaration where the carrier declares first itself, and
-- otherwise at the @asConnection application whose defaultFirstValue set it. The minted default
-- never fires it, being lowered to the maximum where it is minted. The detail says which of the two
-- was written, the value and the maximum. A connection type an author declared without @asConnection is no carrier and is not
-- judged here; the runtime serves its oversized default at the maximum like any value a client
-- sends.
SELECT p.graph_name, p.source_name, p.source_line, p.source_column,
       'DEFAULT_PAGE_SIZE_ABOVE_MAXIMUM' AS code, p.detail, 'macro-expansion' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM (SELECT c.graph_name,
               COALESCE(el.source_name, c.source_name) AS source_name,
               COALESCE(el.source_line, c.source_line) AS source_line,
               COALESCE(el.source_column, c.source_column) AS source_column,
               CASE WHEN el.source_line IS NOT NULL THEN 'first = ' ELSE 'defaultFirstValue: ' END
                 || ga.default_value_sdl || ' against a maximum of ' || mx.max_page_size AS detail
          FROM graphitron_connection_carrier c
          JOIN store_graph_max_allowed_page_size mx ON mx.graph_name = c.graph_name
          JOIN graphitron_argument ga
            ON ga.graph_name = c.graph_name AND ga.type_name = c.type_name
           AND ga.field_name = c.field_name AND ga.argument_name = 'first'
          LEFT JOIN graphql_ast_element_entry el
            ON el.graph_name = c.graph_name AND el.coordinate = c.coordinate || '(first:)'
         -- An integer literal short enough to cast; a longer one is no Int at all, which the
         -- schema build refuses on its own.
         WHERE REGEXP_LIKE(ga.default_value_sdl, '^[0-9]{1,18}$')
           AND CAST(ga.default_value_sdl AS BIGINT) > mx.max_page_size) p
 WHERE p.graph_name = ?1 AND (p.source_line IS NOT NULL)
UNION ALL
-- A name the expansion would mint that its applications disagree about. The coordinate is in
-- graphitron_minted_conflict and nothing is minted there, so each application coining it is told so
-- at its @asConnection, one row per carrier naming the first contested coordinate it coins by name. An
-- argument's carrier is the field the argument sits on.
SELECT k.graph_name, c.source_name, c.source_line, c.source_column,
       'MINTED_NAME_CONTESTED' AS code, MIN(k.coordinate) AS detail,
       'macro-expansion' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM (SELECT t.graph_name, t.carrier_coordinate, t.type_name AS coordinate
          FROM graphitron_minted_conflict m
          JOIN graphitron_type_minted_candidate t
            ON t.graph_name = m.graph_name AND t.type_name = m.coordinate
         WHERE m.element_kind = 'NAMED_TYPE'
        UNION
        SELECT f.graph_name, f.carrier_coordinate, f.coordinate
          FROM graphitron_minted_conflict m
          JOIN graphitron_field_minted_candidate f
            ON f.graph_name = m.graph_name AND f.coordinate = m.coordinate
         WHERE m.element_kind = 'FIELD'
        UNION
        SELECT a.graph_name, a.type_name || '.' || a.field_name, a.coordinate
          FROM graphitron_minted_conflict m
          JOIN graphitron_argument_minted_candidate a
            ON a.graph_name = m.graph_name AND a.coordinate = m.coordinate
         WHERE m.element_kind = 'FIELD_ARGUMENT') k
  JOIN graphitron_connection_carrier c
    ON c.graph_name = k.graph_name AND c.coordinate = k.carrier_coordinate
 WHERE k.graph_name = ?1
 GROUP BY k.graph_name, c.source_name, c.source_line, c.source_column
UNION ALL
-- @issue on a type a root operation field returns, directly or as a list: the vouched decision is
-- the path from a parent A's rules admitted. A mutation payload's field is no root field.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, 'VOUCHER_ISSUE_ON_ROOT_TYPE' AS code,
       d.coordinate AS detail, 'macro-expansion' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphql_directive_application d
  JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
 WHERE d.graph_name = ?1 AND (d.directive_name = 'issue'
   AND EXISTS (SELECT 1 FROM graphql_root_operation ro
                 JOIN graphitron_field rf
                   ON rf.graph_name = ro.graph_name AND rf.type_name = ro.type_name
                WHERE ro.graph_name = i.graph_name AND rf.named_type = i.type_name))
