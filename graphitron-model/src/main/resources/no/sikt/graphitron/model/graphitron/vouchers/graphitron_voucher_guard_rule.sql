-- Each @requiresVoucher application, at the type or field it marks. The directive is not repeatable, so
-- one application marks one element.
SELECT d.graph_name,
       d.coordinate
  FROM graphitron_directive_application_authored d
 WHERE d.graph_name = ?1 AND (d.directive_name = 'requiresVoucher')
