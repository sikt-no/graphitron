-- The defects the federation-applications stage raises, off the voucher transport it has just written.
-- A type marker that guards nothing, at the marker: every field of the accepting type is a field of a
-- key the representation carries, so no field takes the minted @requires, and the voucher field minted
-- @external beside them would be unused. Read off the transport rows written above, not the key fields;
-- the guard on the type itself, not on a field, is the one beside @accept.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'VOUCHER_GUARD_ONLY_KEY_FIELDS' AS code, g.coordinate AS detail, 'federation-applications' AS stage
  FROM graphitron_voucher_guard g
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = g.graph_name AND da.coordinate = g.coordinate AND da.directive_name = 'requiresVoucher'
 WHERE g.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_directive_application_authored a
                WHERE a.graph_name = g.graph_name AND a.coordinate = g.coordinate AND a.directive_name = 'accept')
   AND NOT EXISTS (SELECT 1 FROM graphitron_field f
                     JOIN graphitron_voucher_field v ON v.graph_name = f.graph_name AND v.type_name = f.type_name
                     JOIN graphitron_directive_application x
                       ON x.graph_name = f.graph_name AND x.coordinate = f.coordinate
                    WHERE f.graph_name = g.graph_name AND f.type_name = g.coordinate
                      AND f.field_name <> v.field_name AND x.source = 'VOUCHER_TRANSPORT')
UNION ALL
-- A @requires written on a field the voucher guards, at the @requires as written: graphitron mints the
-- field's @requires naming the voucher field, and a field takes one.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'VOUCHER_GUARD_REQUIRES_WRITTEN' AS code, da.coordinate AS detail, 'federation-applications' AS stage
  FROM graphitron_directive_application_authored da
 WHERE da.graph_name = ?1 AND (da.directive_name = 'requires'
   AND EXISTS (SELECT 1 FROM graphitron_directive_application x
                WHERE x.graph_name = da.graph_name AND x.coordinate = da.coordinate
                  AND x.directive_name = da.directive_name AND x.source = 'VOUCHER_TRANSPORT'))
