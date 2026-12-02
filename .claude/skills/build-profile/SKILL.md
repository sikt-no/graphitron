---
name: build-profile
description: Measure where build and test time actually goes, using the JFR Maven extension this repo registers. Use before proposing any build or test performance work, and whenever a number you are about to act on came from summing reported test times. The setup is fiddly and has been rediscovered once already; the wrong method here produced an estimate that was out by a factor of twenty-two.
---

# Build profile

One extension is registered in `.mvn/extensions.xml`:

```xml
<extension>
  <groupId>com.github.marschall</groupId>
  <artifactId>jfr-maven-extension</artifactId>
  <version>0.2.0</version>
</extension>
```

It emits `JfrEventListener$MojoEvent` and `JfrEventListener$ProjectEvent` into whatever Flight
Recording is running. `MojoEvent` carries `duration`, `goal`, `phase`, `groupId`, `artifactId`,
`version`, `executionId`, `forked`, plus `startTime` and `eventThread`.

That last pair is why this is the only profiler here. A per-goal duration table can be had from
several tools, but `startTime` and `eventThread` are what answer *did these overlap*, and overlap is
the question that has produced every bad build measurement in this repo so far. One recording also
puts the mojo boundaries and the allocation, GC and execution samples inside them in the same file,
so "surefire is 58% of the module" and "here is the hot method" stop being two tools to correlate
by hand.

`fr.jcgay.maven:maven-profiler` was registered here for a while and has been removed. It answered
strictly less than the above and was a second thing to keep working.

## Recording a build

The extension records events but does **not** start a recording. JFR is started separately:

```bash
export MAVEN_OPTS="-XX:StartFlightRecording=filename=/abs/path/build.jfr,settings=default,dumponexit=true \
  -XX:FlightRecorderOptions=stackdepth=256 -Xmx4g"
mvn clean test -pl <module> -DforkCount=0
```

Four parts of that are load-bearing.

**`settings=default`** for timings. It costs about a percent. Switch to `settings=profile` only when
you need method-level stacks, and then stop quoting the durations: the run below came in at 8:13
against the module's usual 5:21, so profile settings and unforked tests together inflated it by half.

**`-DforkCount=0`** to see inside surefire. Surefire forks a JVM by default, so a recording taken in
the Maven JVM sees one opaque `MojoEvent` for the whole test run. Unforked, the tests execute in the
JVM being recorded and their allocation, GC, locks and stacks all land in the file.

**`-Xmx4g`** because unforked tests share the Maven heap, which is otherwise sized for Maven.

**`dumponexit=true`** because the file is written at exit. A recording that looks empty mid-run is
not broken.

### Recording the forks instead

When the cost you want is in the forked test JVMs, as it is for a module whose `-DforkCount=0` run
changes what it measures, record the forks and keep them forked:

```bash
JDK_JAVA_OPTIONS='-XX:StartFlightRecording=filename=/abs/dir/jfr-%p.jfr,settings=default,dumponexit=true' \
  mvn test -pl <module>
```

`JDK_JAVA_OPTIONS` is read by the `java` launcher in every JVM the build starts, so the Maven JVM,
each surefire fork and any process the build execs write one file apiece; `%p` keeps them apart.
Tell them apart by `jdk.JVMInformation.javaArguments`.

Do not set `MAVEN_OPTS` as well, or the Maven JVM records twice. And do not reach for `-DargLine`:
the root pom hard-sets every fork's `<argLine>`, so surefire ignores `-DargLine` in every module,
and `@{argLine}` is late-evaluated against *project* properties, which a `-D` user property does not
reach. Checked on LSP, MCP and the plugin, when each still set its own. Under `mvnd` the forks and
what the build execs still pick `JDK_JAVA_OPTIONS` up, since mvnd hands each build the client's
environment, but Maven's own JVM does not: mvnd 1.0.6 starts its daemon with a `JDK_JAVA_OPTIONS`
of its own. Record with plain `mvn` when the Maven JVM's file, the one with the Maven events, matters.

## Reading it

```bash
jfr summary build.jfr                                   # event counts; check the Maven events exist
python3 .claude/skills/build-profile/mojos.py build.jfr # per-goal table, ranked, with percentages
jfr print --events jdk.ExecutionSample build.jfr | head -100
```

Check the `JfrEventListener` events appear in `jfr summary` before trusting a run. If the extension
did not load you still get a valid JVM recording with no Maven structure in it, which looks exactly
like success.

**Parse durations from `--json`, never from `jfr print`'s text.** The text format renders long
durations as `4 m 45 s`. Anything that strips non-digits reads that as 445, so a 285-second goal
reports as 445 seconds and the error grows with the thing you are hunting. `mojos.py` uses
`--json`, which emits ISO-8601 (`PT4M45.2S`). This mistake was made here and caught only because a
second tool disagreed.

Sanity check any table against the reactor's own total. The sum of mojos should land just under
module wall clock; if it exceeds it, the parse is wrong or goals genuinely ran concurrently, and
`eventThread` tells you which.

## The reactor, measured

One forked `clean install` with `settings=default`, 22:26 wall. Mojo time sums to 1353 s against
1346 s of wall clock, so the reactor is sequential and a second removed from a goal is a second off
the build.

| goal, all modules | sec | share |
|---|---:|---:|
| `surefire:test` (12 modules) | 696.5 | 51.5% |
| `javadoc:javadoc-no-fork` | 189.7 | 14.0% |
| `graphitron:generate` | 113.5 | 8.4% |
| `compiler:compile` | 97.5 | 7.2% |
| `invoker:run` | 52.5 | 3.9% |
| `jooq-codegen-maven:generate` | 41.2 | 3.0% |

Largest single goals: `graphitron` tests 262.9 s, `sakila-example` tests 148.3 s, `graphitron-model`
javadoc 144.0 s, `sakila-example` `graphitron:generate` 113.5 s, `graphitron-model` tests 99.1 s.

`MojoEvent.artifactId` is the *plugin's*, not the module's. Attribute a goal to a module by nesting
its `startTime` inside the `ProjectEvent` windows, and check those windows are disjoint before
trusting the result. They are here, bar an 8.4 s `capture-only` nested build.

## The javadoc reference gate was 14% of a clean build

Retired: the gate is now javac's `-Xdoclint:reference/protected` in the main compile and costs
nothing beyond compiling. What follows is the measurement that justified moving it, and the method
lesson in it still applies.

`javadoc-no-fork` with `doclint=reference` ran at `verify` in every module. It was not waste: it
was the only check of `{@link}` and `{@see}` reference validity, and its sourcepath included
`target/generated-sources/jooq`, so it read the generated jOOQ sources too.

Measured on the worst module, `clean verify -pl graphitron-model -DskipTests`:

| | wall |
|---|---:|
| with the gate | 168 s |
| `-Dmaven.javadoc.skip=true` | 47 s |
| **gate** | **121 s** |

**It only cost anything on a clean build.** The plugin was stale-checked, so on a warm `target/` it
was a no-op; the first attempt to measure this ran without `clean` and showed 48 s against 47 s,
which reads as "the gate is free" and is wrong. Anything that is stale-checked has to be measured
from a clean tree.

## A long span is not an exclusive cost

The overlap error has a third form, and it survives knowing about the other two. Under a
profiled unforked run the read-cost gate of the time (`DerivedReadCostTest`, since retired) held a span of 259 s inside a 280 s test phase and
closed the phase, which reads exactly like a critical path. It is not. Deleting it from the run
saved **13 seconds of 135**.

Two things were wrong. The span was measured on a `settings=profile` run, where the phase was
280 s against 135 s unprofiled, and the inflation was not spread evenly: that class drives many
small H2 scans under a millisecond `ReadBudget`, so per-sample overhead compounds there far worse
than elsewhere. And a span that ends when the phase ends means only that it was still running at
the end, which under a saturated pool is true of whatever finishes last. Its 79 s of reported
elapsed time unprofiled overlaps some 66 s with other lanes.

**The only way to price a test class is to remove it and re-run.** Two runs, no `clean` so
codegen and compile do not vary, and compare wall clock:

```bash
mvn test -pl <module>
mvn test -pl <module> -Dtest='!<Class>' -DfailIfNoSpecifiedTests=false
```

Profile to find *where* time goes inside a layer. Never to decide what to delete.

## One run is not a measurement

Test-phase wall clock on this box drifts as it warms. Pricing the 11-class duplicate-footprint
group in `graphitron` over five interleaved pairs:

| pair | baseline | group removed | saving |
|---|---:|---:|---:|
| 1 | 245 | 261 | -16 |
| 2 | 244 | 176 | 68 |
| 3 | 215 | 175 | 40 |
| 4 | 208 | 185 | 23 |
| 5 | 207 | 173 | 34 |

The first pair says removing 98 tests makes the suite slower; the second says it saves 68 s. Both
are artifacts. The baseline falls from 245 to 207 across the session and stays there, so only the
settled pairs count, and they agree: **about 32 s, 15%**.

Interleave the arms so drift cannot favour one, discard the warmup pairs, and quote the spread
rather than a single figure. A one-shot A/B on this box can be out by 100% in either direction.

## Duplicate tests, and what a shared footprint means

`leaf-coverage.jsonl` is written by `ClassificationTrace` on every build, default-on, one JSONL
record per classifier decision tagged with the running test class and tier. Two test classes with
an identical set of `(op, leaf)` pairs have an identical classification footprint. In `graphitron`:
51805 records, 194 traced classes, 14 identical-footprint groups covering 51 classes, and 184
classes whose footprint is a strict subset of another's.

**A shared footprint is not redundancy.** The largest group, 11 classes over 68 leaves, prices at
32 s for all eleven, about 3 s each. They are cheap precisely *because* they share a fixture; the
consolidation that looked available has already happened. Use the footprint to find tests that
drive the same fixture, then price the set by removal before assuming there is anything to win.

**A scoped `-Dtest=` run destroys the data.** `truncate-leaf-coverage-trace` deletes the file at
`process-test-resources`, so it only ever holds the last run. Analyse a full-module run, and expect
to regenerate after any isolation run. The trace is deterministic: two full runs gave 51805 records
both times.

`graphitron-model` produces no trace at all, being upstream of `ClassificationTrace`. Only
`graphitron` and `sakila-example` carry usable data.

## Traps

**`forkCount=0` changes isolation and the working directory.** Forked surefire runs with the
working directory set to the module basedir; unforked it inherits Maven's. In `graphitron-model`
this fails `LintReadsRowsTest`, which resolves the relative path
`src/main/java/no/sikt/graphitron/model/lint`. A test depending on a fresh JVM can fail the same
way. Both are properties of the measurement run, not defects to go fixing, and a profiled run that
ends in `BUILD FAILURE` for only these is still readable.

**A failed build's numbers are not the build's numbers.** `generate-model-sources` was recorded here
as 1.813 s and written up as too small to bother with. That came from a run that failed after 3.662
s with the codegen barely started; the real figure is 31.1 s. Check for `BUILD SUCCESS` before
reading a profile.

**Killing a build mid-compile breaks the next one.** `graphitron-model` then fails at
`generate-model-sources` with a class it cannot find. Recover with `clean`; this has caught two
people, one of them the author of this file, an hour after writing the warning into the build skill.
