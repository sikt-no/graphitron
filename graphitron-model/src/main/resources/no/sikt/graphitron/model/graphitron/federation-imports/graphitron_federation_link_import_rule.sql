-- What the author imports, as the graph's authored link writes it.
SELECT w.graph_name,
       w.ordinal,
       i.name,
       i.alias
  FROM graphitron_federation_link_authored_import w
  JOIN graphitron_ast_link_import_entry i
    ON i.graph_name = w.graph_name AND i.source_name = w.source_name
   AND i.source_line = w.source_line AND i.source_column = w.source_column
 WHERE w.graph_name = ?1
UNION ALL
-- What graphitron applies itself, read from what its applications are made of rather than from the
-- applications, which resolve to the definitions these imports name: the keys the graph mints, the
-- tags the configuration applies and the tags and @shareable the minted types inherit, the issuing
-- voucher field's @inaccessible, and the accepting type's transport, @external on its voucher field
-- and @requires on each field the router hands the voucher to, every field outside the type's
-- resolvable keys under a type marker and each marked field under field markers. Only what the
-- link's version lets it import and the link does not import already; the library is the one the
-- graph claims. Driven from the version's imports, a few dozen, each matched against the names
-- graphitron applies. After every authored import, in name order: placed by how many such names
-- come before it. The authored list is read whole, once per statement, rather than probed per name.
SELECT d.graph_name,
       CAST(COALESCE((SELECT MAX(w.ordinal) + 1 FROM graphitron_federation_link_authored_import w
                       WHERE w.graph_name = ?1), 0)
            + (SELECT COUNT(DISTINCT e.name)
                 FROM graphitron_federation_link el
                 JOIN store_graph_source em ON em.graph_name = el.graph_name
                 JOIN federation_version_import e
                   ON e.source_name = em.source_name AND e.version = el.version
                WHERE el.graph_name = ?1 AND el.graph_name = d.graph_name AND e.name < d.name
                  AND ((e.name = '@key'
                        AND EXISTS (SELECT 1 FROM graphitron_minted_key k WHERE k.graph_name = ?1))
                       OR (e.name = '@tag'
                           AND (EXISTS (SELECT 1 FROM graphitron_configured_tag c WHERE c.graph_name = ?1)
                                OR EXISTS (SELECT 1 FROM graphitron_inherited_directive i
                                            WHERE i.graph_name = ?1 AND i.directive_name = 'tag')))
                       OR (e.name = '@shareable'
                           AND EXISTS (SELECT 1 FROM graphitron_inherited_directive i
                                        WHERE i.graph_name = ?1 AND i.directive_name = 'shareable'))
                       OR (e.name = '@inaccessible'
                           AND EXISTS (SELECT 1 FROM graphitron_voucher_field v WHERE v.graph_name = ?1 AND v.role = 'ISSUE'))
                       OR (e.name = '@external'
                           AND EXISTS (SELECT 1 FROM graphitron_voucher_field v
                                        WHERE v.graph_name = ?1 AND v.role = 'ACCEPT'
                                          AND (EXISTS (SELECT 1 FROM graphitron_voucher_guard g
                                                        WHERE g.graph_name = v.graph_name AND g.coordinate = v.type_name)
                                               OR EXISTS (SELECT 1 FROM graphitron_field gf
                                                            JOIN graphitron_voucher_guard g
                                                              ON g.graph_name = gf.graph_name AND g.coordinate = gf.coordinate
                                                           WHERE gf.graph_name = v.graph_name AND gf.type_name = v.type_name))))
                       OR (e.name = '@requires'
                           AND EXISTS (SELECT 1 FROM graphitron_voucher_field v
                                         JOIN graphitron_field vf ON vf.graph_name = v.graph_name AND vf.type_name = v.type_name
                                        WHERE v.graph_name = ?1 AND v.role = 'ACCEPT' AND vf.field_name <> v.field_name
                                          AND (EXISTS (SELECT 1 FROM graphitron_voucher_guard g
                                                        WHERE g.graph_name = vf.graph_name AND g.coordinate = vf.coordinate)
                                               OR (EXISTS (SELECT 1 FROM graphitron_voucher_guard g
                                                            WHERE g.graph_name = v.graph_name AND g.coordinate = v.type_name)
                                                   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application k
                                                                     JOIN graphitron_ast_federation_key_entry ke
                                                                       ON ke.graph_name = k.graph_name AND ke.source_name = k.source_name
                                                                      AND ke.source_line = k.source_line AND ke.source_column = k.source_column
                                                                     JOIN graphitron_ast_federation_key_segment_entry s
                                                                       ON s.graph_name = ke.graph_name AND s.source_name = ke.source_name
                                                                      AND s.source_line = ke.source_line AND s.source_column = ke.source_column
                                                                      AND s.segment_position = 0
                                                                    WHERE k.graph_name = vf.graph_name AND k.coordinate = vf.type_name
                                                                      AND k.directive_name = 'key'
                                                                      AND (ke.resolvable IS NULL OR ke.resolvable = TRUE)
                                                                      AND s.segment_name = vf.field_name)
                                                   AND NOT EXISTS (SELECT 1 FROM graphitron_minted_key mk
                                                                    WHERE mk.graph_name = vf.graph_name AND mk.type_name = vf.type_name
                                                                      AND mk.resolvable AND mk.fields = vf.field_name))))))
                  AND e.name NOT IN (SELECT ai.name
                                       FROM graphitron_federation_link_authored_import w
                                       JOIN graphitron_ast_link_import_entry ai
                                         ON ai.graph_name = w.graph_name AND ai.source_name = w.source_name
                                        AND ai.source_line = w.source_line AND ai.source_column = w.source_column
                                      WHERE w.graph_name = ?1)) AS INT) AS ordinal,
       d.name,
       CAST(NULL AS VARCHAR) AS alias
  FROM (SELECT DISTINCT l.graph_name, f.name
          FROM graphitron_federation_link l
          JOIN store_graph_source m ON m.graph_name = l.graph_name
          JOIN federation_version_import f
            ON f.source_name = m.source_name AND f.version = l.version
         WHERE l.graph_name = ?1 AND (((f.name = '@key'
                                       AND EXISTS (SELECT 1 FROM graphitron_minted_key k WHERE k.graph_name = ?1))
                                      OR (f.name = '@tag'
                                          AND (EXISTS (SELECT 1 FROM graphitron_configured_tag c WHERE c.graph_name = ?1)
                                               OR EXISTS (SELECT 1 FROM graphitron_inherited_directive i
                                                           WHERE i.graph_name = ?1 AND i.directive_name = 'tag')))
                                      OR (f.name = '@shareable'
                                          AND EXISTS (SELECT 1 FROM graphitron_inherited_directive i
                                                       WHERE i.graph_name = ?1 AND i.directive_name = 'shareable'))
                                      OR (f.name = '@inaccessible'
                                          AND EXISTS (SELECT 1 FROM graphitron_voucher_field v WHERE v.graph_name = ?1 AND v.role = 'ISSUE'))
                                      OR (f.name = '@external'
                                          AND EXISTS (SELECT 1 FROM graphitron_voucher_field v
                                                       WHERE v.graph_name = ?1 AND v.role = 'ACCEPT'
                                                         AND (EXISTS (SELECT 1 FROM graphitron_voucher_guard g
                                                                       WHERE g.graph_name = v.graph_name AND g.coordinate = v.type_name)
                                                              OR EXISTS (SELECT 1 FROM graphitron_field gf
                                                                           JOIN graphitron_voucher_guard g
                                                                             ON g.graph_name = gf.graph_name AND g.coordinate = gf.coordinate
                                                                          WHERE gf.graph_name = v.graph_name AND gf.type_name = v.type_name))))
                                      OR (f.name = '@requires'
                                          AND EXISTS (SELECT 1 FROM graphitron_voucher_field v
                                                        JOIN graphitron_field vf ON vf.graph_name = v.graph_name AND vf.type_name = v.type_name
                                                       WHERE v.graph_name = ?1 AND v.role = 'ACCEPT' AND vf.field_name <> v.field_name
                                                         AND (EXISTS (SELECT 1 FROM graphitron_voucher_guard g
                                                                       WHERE g.graph_name = vf.graph_name AND g.coordinate = vf.coordinate)
                                                              OR (EXISTS (SELECT 1 FROM graphitron_voucher_guard g
                                                                           WHERE g.graph_name = v.graph_name AND g.coordinate = v.type_name)
                                                                  AND NOT EXISTS (SELECT 1 FROM graphql_directive_application k
                                                                                    JOIN graphitron_ast_federation_key_entry ke
                                                                                      ON ke.graph_name = k.graph_name AND ke.source_name = k.source_name
                                                                                     AND ke.source_line = k.source_line AND ke.source_column = k.source_column
                                                                                    JOIN graphitron_ast_federation_key_segment_entry s
                                                                                      ON s.graph_name = ke.graph_name AND s.source_name = ke.source_name
                                                                                     AND s.source_line = ke.source_line AND s.source_column = ke.source_column
                                                                                     AND s.segment_position = 0
                                                                                   WHERE k.graph_name = vf.graph_name AND k.coordinate = vf.type_name
                                                                                     AND k.directive_name = 'key'
                                                                                     AND (ke.resolvable IS NULL OR ke.resolvable = TRUE)
                                                                                     AND s.segment_name = vf.field_name)
                                                                  AND NOT EXISTS (SELECT 1 FROM graphitron_minted_key mk
                                                                                   WHERE mk.graph_name = vf.graph_name AND mk.type_name = vf.type_name
                                                                                     AND mk.resolvable AND mk.fields = vf.field_name))))))
           AND f.name NOT IN (SELECT ai.name
                                 FROM graphitron_federation_link_authored_import w
                                 JOIN graphitron_ast_link_import_entry ai
                                   ON ai.graph_name = w.graph_name AND ai.source_name = w.source_name
                                  AND ai.source_line = w.source_line AND ai.source_column = w.source_column
                                WHERE w.graph_name = ?1))) d
 WHERE d.graph_name = ?1
