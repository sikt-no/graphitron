-- On an accepting type, the transport: @external on its voucher field, which another subgraph
-- resolves, and @requires(fields: "internalGraphitronVoucher") on each field the router hands the
-- voucher to, every field outside the type's resolvable keys under a type marker and each marked
-- field under field markers. Each after every authored application of the same directive on the
-- field, under the name the link binds the directive to.
SELECT f.graph_name,
       f.type_name,
       f.field_name,
       df.directive_name,
       CAST((SELECT COUNT(*) FROM graphql_directive_application d
              WHERE d.graph_name = f.graph_name AND d.coordinate = f.coordinate
                AND d.directive_name = df.directive_name) AS INT) AS ordinal
  FROM graphitron_voucher_field v
  JOIN graphitron_field f ON f.graph_name = v.graph_name AND f.type_name = v.type_name
  JOIN graphitron_element e ON e.graph_name = f.graph_name AND e.coordinate = f.coordinate
  JOIN graphitron_federation_definition fd
    ON fd.graph_name = v.graph_name AND fd.kind = 'DIRECTIVE'
   AND fd.name = CASE WHEN f.field_name = v.field_name THEN '@external' ELSE '@requires' END
  JOIN graphitron_directive df
    ON df.graph_name = fd.graph_name AND df.directive_name = SUBSTRING(fd.local_name, 2)
   AND df.origin = 'FEDERATION'
 WHERE v.graph_name = ?1 AND v.role = 'ACCEPT'
   -- Only where a marker guards the type or a field of it: an unguarded @external is refused.
   AND (EXISTS (SELECT 1 FROM graphitron_voucher_guard g
                 WHERE g.graph_name = v.graph_name AND g.coordinate = v.type_name)
        OR EXISTS (SELECT 1 FROM graphitron_field gf
                     JOIN graphitron_voucher_guard g ON g.graph_name = gf.graph_name AND g.coordinate = gf.coordinate
                    WHERE gf.graph_name = v.graph_name AND gf.type_name = v.type_name))
   AND (f.field_name = v.field_name
        OR EXISTS (SELECT 1 FROM graphitron_voucher_guard g
                    WHERE g.graph_name = f.graph_name AND g.coordinate = f.coordinate)
        OR (EXISTS (SELECT 1 FROM graphitron_voucher_guard g
                     WHERE g.graph_name = v.graph_name AND g.coordinate = v.type_name)
            -- A field of a resolvable key is in every representation, never fetched through @requires;
            -- a field only a resolvable: false key selects is not, so it is fetched like any other.
            AND NOT EXISTS (SELECT 1 FROM graphql_directive_application k
                              JOIN graphitron_ast_federation_key_entry ke
                                ON ke.graph_name = k.graph_name AND ke.source_name = k.source_name
                               AND ke.source_line = k.source_line AND ke.source_column = k.source_column
                              JOIN graphitron_ast_federation_key_segment_entry s
                                ON s.graph_name = ke.graph_name AND s.source_name = ke.source_name
                               AND s.source_line = ke.source_line AND s.source_column = ke.source_column
                               AND s.segment_position = 0
                             WHERE k.graph_name = f.graph_name AND k.coordinate = f.type_name
                               AND k.directive_name = 'key' AND (ke.resolvable IS NULL OR ke.resolvable = TRUE)
                               AND s.segment_name = f.field_name)
            -- A field of a resolvable key graphitron mints, a node's id where its author keyed it otherwise.
            AND NOT EXISTS (SELECT 1 FROM graphitron_minted_key mk
                             WHERE mk.graph_name = f.graph_name AND mk.type_name = f.type_name
                               AND mk.resolvable AND mk.fields = f.field_name)))
