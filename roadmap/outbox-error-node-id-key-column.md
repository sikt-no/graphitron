---
id: R1264
title: "An @outbox argMapping path on $error that ends on a node id may name a key column after it"
status: Backlog
bucket: feature
priority: 5
theme: runtime-connection
depends-on: []
created: 2026-12-13
last-updated: 2026-12-13
---

# An @outbox argMapping path on $error that ends on a node id may name a key column after it

## Goal

An `@outbox` `ERROR` message can carry one key column of a node id read off the field's error, as `$error.<field>.<column>`, the way the argument form carries one off an input id (`input.bookingId.customer_id`) and a `$result` path will once its own item lands. Today an `$error.<field>` key is matched by field name across the members of the errors field and read through each error type's fetcher; it never goes through the argMapping path resolution, and nothing declares an `@error` type's field a node id. So the item has to settle what makes an error field a node id and of which node, how the members of an error union must agree on that node (one key column is decoded whichever error it was), and where the key column resolves and a name that is no key column is refused, whether error-type fields gain the occurrences the landing rules already cover or a named second path. Split out of the `$result` key-column item at its Spec review, 2026-12-13, Alf: "The $error can be moved out." No consumer needs it yet: FS opptak's error types carry only `message` and `path`.
