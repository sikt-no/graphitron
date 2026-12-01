SELECT f.graph_name,
       f.type_name,
       f.field_name
  FROM graphql_directive_application d
  JOIN graphql_field_element f ON f.graph_name = d.graph_name AND f.type_name = d.coordinate
 WHERE d.graph_name = ?1 AND (d.directive_name = 'issue'
   -- The name the voucher field is minted under: an authored field of it is refused at the @issue,
   -- and stays the author's field rather than being sealed under the name of the thing sealing it.
   AND f.field_name <> 'internalGraphitronVoucher')
