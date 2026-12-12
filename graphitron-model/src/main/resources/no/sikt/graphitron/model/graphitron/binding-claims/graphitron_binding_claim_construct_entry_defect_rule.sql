-- The binding-claims stage's defects of a @construct, judged at the definition it is written on.
-- A @construct builds one object, of a type bound to no table, from its parent's row: a list has no
-- one object to build, a @table type is read from its own table, and an interface, a union, a scalar
-- or an enum has no fields reading slots for the mapping to fill. Reported at the @construct, the
-- detail what the field returns.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'CONSTRUCT_TARGET_INVALID' AS code,
       CASE WHEN f.list_depth > 0 THEN 'a list of ' || f.named_type
            WHEN tt.coordinate IS NOT NULL THEN 'the @table type ' || f.named_type
            WHEN t.kind = 'INTERFACE' THEN 'the interface ' || f.named_type
            WHEN t.kind = 'UNION' THEN 'the union ' || f.named_type
            WHEN t.kind = 'ENUM' THEN 'the enum ' || f.named_type
            ELSE 'the scalar ' || f.named_type END AS detail,
       'binding-claims' AS stage
  FROM graphitron_directive_application_authored da
  JOIN graphitron_field f
    ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  LEFT JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type
  -- the @table as written, so a table the catalog lacks makes the type no less a @table type
  LEFT JOIN graphitron_directive_application tt
    ON tt.graph_name = f.graph_name AND tt.coordinate = f.named_type
   AND tt.directive_name = 'table' AND tt.ordinal = 0
 WHERE da.graph_name = ?1 AND (da.directive_name = 'construct' AND da.source_line IS NOT NULL
   AND (f.list_depth > 0 OR tt.coordinate IS NOT NULL OR t.kind IS NULL OR t.kind <> 'OBJECT'))
