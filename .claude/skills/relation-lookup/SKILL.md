---
name: relation-lookup
description: Ask who writes and who reads a relation of the fact store, or one column of it, and get the rules, views, keys and Java classes in under ten seconds. Use before changing, renaming or deleting a relation, a column or a stage's rule file, before claiming that nothing reads one, and instead of grepping for its name. Not for what rows a store holds, nor for a slow relation, which is store-performance.
---

# Who writes and reads a relation

Ask before you change a relation or a column of the fact store, or claim that nothing reads it:

```bash
mvn -q -pl :graphitron-model resources:resources exec:java -Dexec.args='graphitron_occurrence_binding.kind'
```

Leave out `.kind` to ask about the whole relation. The answer names the owner, the stages that write
it, the rules and views that read it, the relations that reference it, and the Java classes that
name it.

- *Rules, views and references* are read from the files as they stand.
- *Rules listed as possible* spell the column without saying whose it is. Open them.
- *Java classes* are read as last compiled. A module that is not compiled, or older than its
  sources, is named. A name inside a string is missed, and so are tests.

The command needs graphitron-model's test classes, which `-Pquick` leaves out:
`mvn install -Plocal-db -DskipTests` compiles them.

To see what follows from a rule, open it and its stage's class, and ask about the relation it writes.
To see what follows from a view, ask about the view's own column.
