-- Ordering choice value rule: the rows the occurrence-orderings stage writes into
-- graphitron_occurrence_ordering_choice_value.
-- The enum value each ENUM_VALUE choice names, the value whose coordinate spells it.
SELECT c.graph_name, c.coordinate, c.choice, c.kind
  FROM graphitron_occurrence_ordering_choice c
  JOIN graphitron_enum_value ev ON ev.graph_name = c.graph_name AND ev.coordinate = c.choice
 WHERE c.graph_name = ?1 AND c.kind = 'ENUM_VALUE'