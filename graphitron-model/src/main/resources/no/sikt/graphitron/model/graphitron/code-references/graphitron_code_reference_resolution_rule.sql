-- Code reference resolution rule: the rows the code-references stage writes into
-- graphitron_code_reference_resolution once the overloads are written. A count off the overloads:
-- the reference's one overload where it has exactly one, and no row where its name answers none or
-- several.
SELECT o.graph_name,
       o.coordinate,
       o.directive_name,
       o.ordinal,
       o.owner,
       MAX(o.descriptor) AS descriptor,
       MAX(o.source_name) AS source_name,
       MAX(o.class_name) AS class_name,
       MAX(o.method_name) AS method_name
  FROM graphitron_code_reference_overload o
 WHERE o.graph_name = ?1
 GROUP BY o.graph_name, o.coordinate, o.directive_name, o.ordinal, o.owner
HAVING COUNT(*) = 1
