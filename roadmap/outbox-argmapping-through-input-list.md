---
id: R1249
title: "@outbox argMapping through a list of input objects carries every element's value, or is refused at build"
status: Backlog
bucket: bug
priority: 3
theme: mutation-write
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# @outbox argMapping through a list of input objects carries every element's value, or is refused at build

## Goal

An `@outbox` whose `argMapping` reaches a leaf through a list of input objects (`booking: input.links.bookingId`) either puts every element's value in the event payload or is refused at build with a message saying why; today the build accepts it and the key is always absent at run time. Origin: [issue 588](https://github.com/sikt-no/graphitron/issues/588).
