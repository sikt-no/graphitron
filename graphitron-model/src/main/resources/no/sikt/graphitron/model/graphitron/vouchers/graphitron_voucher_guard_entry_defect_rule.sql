-- The guard's refusals, each reported at the @requiresVoucher it is about, or, for an accepting type
-- nothing guards, at its @accept. A field marker's accepting type is its own type.
-- A type marker on a type with no @accept, which receives no voucher.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_GUARD_WITHOUT_ACCEPT' AS code,
       g.coordinate AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_guard g
  JOIN graphitron_type t ON t.graph_name = g.graph_name AND t.type_name = g.coordinate
  JOIN graphql_directive_application s
    ON s.graph_name = g.graph_name AND s.coordinate = g.coordinate
   AND s.directive_name = 'requiresVoucher' AND s.ordinal = 0
 WHERE g.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_voucher_marker m
                    WHERE m.graph_name = t.graph_name AND m.coordinate = t.type_name
                      AND m.directive_name = 'accept')
UNION ALL
-- A field marker on a field of a type with no @accept.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_GUARD_WITHOUT_ACCEPT' AS code,
       g.coordinate AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_guard g
  JOIN graphitron_field f ON f.graph_name = g.graph_name AND f.coordinate = g.coordinate
  JOIN graphql_directive_application s
    ON s.graph_name = g.graph_name AND s.coordinate = g.coordinate
   AND s.directive_name = 'requiresVoucher' AND s.ordinal = 0
 WHERE g.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_voucher_marker m
                    WHERE m.graph_name = f.graph_name AND m.coordinate = f.type_name
                      AND m.directive_name = 'accept')
UNION ALL
-- A field marker on a type that is marked itself.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_GUARD_BOTH_MODES' AS code,
       g.coordinate AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_guard g
  JOIN graphitron_field f ON f.graph_name = g.graph_name AND f.coordinate = g.coordinate
  JOIN graphitron_voucher_guard tg ON tg.graph_name = f.graph_name AND tg.coordinate = f.type_name
  JOIN graphql_directive_application s
    ON s.graph_name = g.graph_name AND s.coordinate = g.coordinate
   AND s.directive_name = 'requiresVoucher' AND s.ordinal = 0
 WHERE g.graph_name = ?1
UNION ALL
-- A field marker on a field of one of its accepting type's resolvable keys, which the representation
-- carries: a field of an authored key or of one graphitron mints. A field only a resolvable: false key
-- selects is not in the representation.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_GUARD_ON_KEY_FIELD' AS code,
       g.coordinate AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_guard g
  JOIN graphitron_field f ON f.graph_name = g.graph_name AND f.coordinate = g.coordinate
  JOIN graphql_directive_application s
    ON s.graph_name = g.graph_name AND s.coordinate = g.coordinate
   AND s.directive_name = 'requiresVoucher' AND s.ordinal = 0
 WHERE g.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_voucher_marker m
                WHERE m.graph_name = f.graph_name AND m.coordinate = f.type_name
                  AND m.directive_name = 'accept')
   AND (EXISTS (SELECT 1 FROM graphql_directive_application k
                  JOIN graphitron_ast_federation_key_entry ke
                    ON ke.graph_name = k.graph_name AND ke.source_name = k.source_name
                   AND ke.source_line = k.source_line AND ke.source_column = k.source_column
                  JOIN graphitron_ast_federation_key_segment_entry ks
                    ON ks.graph_name = ke.graph_name AND ks.source_name = ke.source_name
                   AND ks.source_line = ke.source_line AND ks.source_column = ke.source_column
                   AND ks.segment_position = 0
                 WHERE k.graph_name = f.graph_name AND k.coordinate = f.type_name
                   AND k.directive_name = 'key' AND (ke.resolvable IS NULL OR ke.resolvable = TRUE)
                   AND ks.segment_name = f.field_name)
        OR EXISTS (SELECT 1 FROM graphitron_minted_key mk
                    WHERE mk.graph_name = f.graph_name AND mk.type_name = f.type_name
                      AND mk.resolvable AND mk.fields = f.field_name))
UNION ALL
-- A non-null field marker, whose null answer would carry up to its entity.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_GUARD_NON_NULL' AS code,
       g.coordinate AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_guard g
  JOIN graphitron_field f ON f.graph_name = g.graph_name AND f.coordinate = g.coordinate
  JOIN graphql_directive_application s
    ON s.graph_name = g.graph_name AND s.coordinate = g.coordinate
   AND s.directive_name = 'requiresVoucher' AND s.ordinal = 0
 WHERE g.graph_name = ?1 AND f.non_null = TRUE
UNION ALL
-- An accepting type with no marker on itself or its fields: its voucher field would be an @external
-- nothing requires.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_ACCEPT_UNGUARDED' AS code,
       m.coordinate AS detail, 'vouchers' AS stage
  FROM graphitron_voucher_marker m
  JOIN graphql_directive_application s
    ON s.graph_name = m.graph_name AND s.coordinate = m.coordinate
   AND s.directive_name = m.directive_name AND s.ordinal = m.ordinal
 WHERE m.graph_name = ?1 AND m.directive_name = 'accept'
   AND NOT EXISTS (SELECT 1 FROM graphitron_voucher_guard g
                    WHERE g.graph_name = m.graph_name AND g.coordinate = m.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_field f
                     JOIN graphitron_voucher_guard g ON g.graph_name = f.graph_name AND g.coordinate = f.coordinate
                    WHERE f.graph_name = m.graph_name AND f.type_name = m.coordinate)
