#!/usr/bin/env bash
# Runs a command and watches its output. When the output has been silent for STALL_DUMP_MINUTES
# (default 20), it prints a thread dump of every JVM on the runner, twice and a minute apart, so a
# stuck thread can be told from a slow one. When the output has been silent for STALL_KILL_MINUTES
# (default 45), it dumps once more, stops the command and everything the command started, and
# fails. A build that hangs then fails within the hour with the stacks that say why, instead of at
# the job's six-hour limit with nothing.
#
# The dump is taken from outside the JVM on purpose. A thread waiting on another thread's class
# initialization is invisible to the JVM's deadlock detector, and no JUnit timeout can interrupt it;
# jcmd still prints it, as "waiting on the Class initialization monitor for <class>".
#
# A workflow step runs this as its shell, `shell: bash .github/scripts/stall-dumps.sh bash -e {0}`,
# rather than calling it from its script. A cancelled job or a timed-out step signals only the
# step's entry process, and a shell running this as a child would hold the signal back and then die
# without passing it on, leaving the build running.
#
# Usage: stall-dumps.sh <command> [args...]
set -uo pipefail

dump_after=${STALL_DUMP_SECONDS:-$(( ${STALL_DUMP_MINUTES:-20} * 60 ))}
kill_after=${STALL_KILL_SECONDS:-$(( ${STALL_KILL_MINUTES:-45} * 60 ))}
poll=${STALL_POLL_SECONDS:-30}
jcmd=${JAVA_HOME:+$JAVA_HOME/bin/}jcmd
log=$(mktemp)
trap 'rm -f "$log"' EXIT

span() { printf '%dm%02ds' $(( $1 / 60 )) $(( $1 % 60 )); }

dump_all() {
  echo "::group::stall-dumps: no output for $(span "$1"); thread dumps of every JVM"
  for pid in $(pgrep -x java); do
    echo "===== pid $pid: $(tr '\0' ' ' < "/proc/$pid/cmdline" 2>/dev/null | cut -c1-300)"
    # A JVM that cannot answer holds up neither the others' dumps nor the stop that follows them.
    timeout 60 "$jcmd" "$pid" Thread.print -l 2>&1 || echo "(jcmd did not answer for pid $pid)"
  done
  echo "::endgroup::"
}

# In its own session, so stopping it stops Maven and every fork Maven started, and nothing else.
setsid "$@" > >(tee "$log") 2>&1 &
cmd=$!
napper=

# Being stopped stops the build. The runner follows its first signal with SIGKILL some ten seconds
# later, so the build gets five seconds to go before it is killed, and a second signal meanwhile
# changes nothing.
stop() {
  trap '' TERM INT
  kill -TERM -- "-$cmd" 2>/dev/null
  for _ in 1 2 3 4 5; do
    kill -0 -- "-$cmd" 2>/dev/null || break
    sleep 1
  done
  kill -KILL -- "-$cmd" 2>/dev/null
  exit 143
}
trap stop TERM INT

# Sleeps, waking early when the build ends. Waited on rather than run in the foreground, so a signal
# is acted on at once.
nap() { sleep "$1" & napper=$!; wait -n "$napper" "$cmd" 2>/dev/null; kill "$napper" 2>/dev/null; }

dumped=0
while kill -0 "$cmd" 2>/dev/null; do
  nap "$poll"
  quiet=$(( $(date +%s) - $(stat -c %Y "$log") ))
  if (( quiet < dump_after )); then
    dumped=0
  elif (( dumped == 0 )); then
    dump_all "$quiet"
    nap "${STALL_REDUMP_SECONDS:-60}"
    dump_all "$(( $(date +%s) - $(stat -c %Y "$log") ))"
    dumped=1
  elif (( quiet >= kill_after )); then
    dump_all "$quiet"
    echo "stall-dumps: no output for $(span "$quiet"); stopping the build"
    kill -TERM -- "-$cmd" 2>/dev/null
    sleep 20 & wait $!
    kill -KILL -- "-$cmd" 2>/dev/null
    wait "$cmd" 2>/dev/null
    exit 1
  fi
done
wait "$cmd"
