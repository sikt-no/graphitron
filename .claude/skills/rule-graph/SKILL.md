---
name: rule-graph
description: Look up who writes and reads a relation or column of the fact store, what follows from it, and how one relation reaches another, exactly and from the working tree. Use before changing a relation, a column or a rule file in graphitron-model, and instead of grepping for a relation's name, which also matches the longer names it starts and the comments naming it.
---

# Rule graph

Run with plain `java`; it builds nothing, keeps no index and takes about two seconds.

```bash
G=.claude/skills/rule-graph/RuleGraph.java
java $G graphitron_occurrence                     # what it is, who writes it, who reads it
java $G graphitron_occurrence_binding.kind        # who reads one column
java $G graphitron_occurrence_column_rule         # what one rule reads, by column, and writes
java $G --impact graphitron_construct_slot_column # everything derived from it
java $G --upstream graphitron_construct_slot_column
java $G --path graphitron_construct_slot_column graphitron_accept_shape
```

What to trust:

- **What a rule or view reads** is exact.
- **What a rule writes** is exact unless the answer says it is guessed from the rule's columns.
- **What Java reads and writes** is read off the text: a relation passed around as a variable is missed, and
  what Java derives is listed as possible, apart from the rest.

## What the tests run

`Census.java` reads what a test run recorded and says which rule files ran, which arms of their unions
never yielded a row, and which tables no query of main code reads, with the plan weight
`ViewComplexityTest` gives each such arm. H2 parses every statement over the store's own DDL.

```bash
mvn install -Plocal-db -T 1C -Dgraphitron.statementCensus=$DIR
java -cp <h2.jar>:<graphitron-store-functions.jar> .claude/skills/rule-graph/Census.java $DIR report.html
```

It also writes `report.html.edges`, `.readers` and `.cost.tsv`. An arm it lists is one no test makes
yield: write the fact document that does, or delete the arm if nothing can.
