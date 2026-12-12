# Integration tests

Starts a real rebel-readline REPL in a child JVM attached to a pseudo-terminal,
types keys into it, and checks what an emulated screen shows.

Run from this directory:

```bash
# the ../rebel-readline checkout
clojure -M:test

# a released version, as the baseline for expected behavior
clojure -M:test --target 0.1.11

# the checkout with a different JLine
clojure -M:test --jline 4.7.1

# a single test
clojure -M:test --only eldoc
```

When preparing a release, run the suite against the previous release and then
against the checkout. A test that passes on the first and fails on the second is
a regression.

Each test gets its own REPL, temporary home directory and history file, so your
own rebel-readline config has no effect. Wait for a screen state with `wait-for`
rather than sleeping. A failure prints the final screen and the last raw output.

The suite needs the `clojure` command and has been run on macOS with Java 17.
The interrupt test expects `ThreadDeath`, which depends on `Thread.stop`, and
that no longer works from Java 20 on.
