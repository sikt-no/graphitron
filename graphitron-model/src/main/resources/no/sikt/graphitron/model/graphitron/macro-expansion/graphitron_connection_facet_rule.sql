-- Each facet a carrier reaches through its filter arguments, a facet field reached through two of them
-- kept at the first: one no earlier argument, or earlier facet field, reaches under the same name.
-- Placed by how many of the carrier's kept facets come before it, argument first: dense from one.
-- The reach is a facet binding joined to an argument of its type on a carrier; the outer block, the
-- count and the two NOT EXISTS that keep a facet each spell it.
SELECT a.graph_name, a.type_name, a.field_name,
       CAST(1 + (SELECT COUNT(*)
                   FROM graphitron_facet_binding bfb
                   JOIN graphql_argument ba
                     ON ba.graph_name = bfb.graph_name AND ba.named_type = bfb.type_name
                   JOIN graphitron_connection_carrier bc
                     ON bc.graph_name = ba.graph_name AND bc.type_name = ba.type_name
                    AND bc.field_name = ba.field_name
                  WHERE ba.graph_name = a.graph_name AND ba.type_name = a.type_name
                    AND ba.field_name = a.field_name
                    AND (ba.ordinal, bfb.ordinal) < (a.ordinal, fb.ordinal)
                    AND NOT EXISTS (SELECT 1
                                      FROM graphitron_facet_binding efb
                                      JOIN graphql_argument ea
                                        ON ea.graph_name = efb.graph_name AND ea.named_type = efb.type_name
                                      JOIN graphitron_connection_carrier ec
                                        ON ec.graph_name = ea.graph_name AND ec.type_name = ea.type_name
                                       AND ec.field_name = ea.field_name
                                     WHERE ea.graph_name = ba.graph_name AND ea.type_name = ba.type_name
                                       AND ea.field_name = ba.field_name AND efb.field_name = bfb.field_name
                                       AND (ea.ordinal, efb.ordinal) < (ba.ordinal, bfb.ordinal))) AS INT) AS position,
       a.argument_name AS filter_argument_name, fb.type_name AS facet_type_name,
       fb.field_name AS facet_field_name, fb.column_name, fb.value_type_name, fb.value_nullable,
       fb.source_name, fb.source_line, fb.source_column
  FROM graphitron_facet_binding fb
  JOIN graphql_argument a
    ON a.graph_name = fb.graph_name AND a.named_type = fb.type_name
  -- The carriers, asked for by name. This used to infer them from the expansion's own
  -- output, a minted field whose coining coordinate was its own, which made a reading of
  -- the carriers depend on the mint having already run.
  JOIN graphitron_connection_carrier c
    ON c.graph_name = a.graph_name AND c.type_name = a.type_name
   AND c.field_name = a.field_name
 WHERE a.graph_name = ?1
   AND NOT EXISTS (SELECT 1
                     FROM graphitron_facet_binding efb
                     JOIN graphql_argument ea
                       ON ea.graph_name = efb.graph_name AND ea.named_type = efb.type_name
                     JOIN graphitron_connection_carrier ec
                       ON ec.graph_name = ea.graph_name AND ec.type_name = ea.type_name
                      AND ec.field_name = ea.field_name
                    WHERE ea.graph_name = a.graph_name AND ea.type_name = a.type_name
                      AND ea.field_name = a.field_name AND efb.field_name = fb.field_name
                      AND (ea.ordinal, efb.ordinal) < (a.ordinal, fb.ordinal))
