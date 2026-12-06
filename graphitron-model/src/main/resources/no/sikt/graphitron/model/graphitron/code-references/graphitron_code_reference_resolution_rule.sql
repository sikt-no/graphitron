-- Code reference resolution rule: graphitron_code_reference's rows again, each with the one method
-- it resolves to, which the code-references stage merges into the references once their overloads
-- are written. The method is a count off the overloads: the reference's one overload where it has
-- exactly one, and none where its name answers none or several.
SELECT r.graph_name,
       r.coordinate,
       r.directive_name,
       r.ordinal,
       r.owner,
       r.kind,
       r.source_name,
       r.source_line,
       r.source_column,
       r.type_name,
       r.field_name,
       r.class_name,
       r.named_method,
       o.source_name AS method_source_name,
       o.class_name AS method_class_name,
       o.method_name,
       o.descriptor AS method_descriptor
  FROM graphitron_code_reference r
  LEFT JOIN (SELECT o.graph_name, o.coordinate, o.directive_name, o.ordinal, o.owner,
                    MAX(o.source_name) AS source_name, MAX(o.class_name) AS class_name,
                    MAX(o.method_name) AS method_name, MAX(o.descriptor) AS descriptor
               FROM graphitron_code_reference_overload o
              WHERE o.graph_name = ?1
              GROUP BY o.graph_name, o.coordinate, o.directive_name, o.ordinal, o.owner
             HAVING COUNT(*) = 1) o
    ON o.graph_name = r.graph_name AND o.coordinate = r.coordinate
   AND o.directive_name = r.directive_name AND o.ordinal = r.ordinal AND o.owner = r.owner
 WHERE r.graph_name = ?1
