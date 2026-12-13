# Integration tests

Starts a real REPL, either rebel-readline or rebel-readline-nrepl, in a child
JVM attached to a pseudo-terminal, types keys into it, and checks what an
emulated screen shows.

Run from this directory:

```bash
# both clients, from this checkout
clojure -M:test

# a released version, as the baseline for expected behavior
clojure -M:test --target 0.1.11

# the checkout with a different JLine
clojure -M:test --jline 4.7.1

# one client: clojure or nrepl
clojure -M:test --client nrepl

# only the tests whose namespace/name contains some text
clojure -M:test --only smoke
clojure -M:test --only inspection-test/apropos
```

When preparing a release, run the suite against the previous release and then
against the checkout. A test that passes on the first and fails on the second is
a regression.

A full run starts about 150 REPLs, four at a time, and takes about two minutes. Use
`--jobs` to change how many run at once.

| Namespace | Covers |
|---|---|
| `smoke-test` | one check per major feature |
| `completion-test` | vars, namespaces, locals, Java members, commands, the menu |
| `inspection-test` | eldoc, docs, source, apropos, inline eval, the pager |
| `editing-test` | movement, kill and yank, undo, indenting, paste, resize |
| `history-test` | recall, search, duplicates, restarts |
| `command-test` | the `:repl/` commands |
| `config-test` | command line flags and `rebel_readline.edn` |
| `evaluation-test` | results, errors, standard input, namespaces |
| `nrepl-test` | finding the port, shared state, streamed and background output, interrupts, a lost server |

Every namespace except `nrepl-test` runs against both clients, since they should
behave the same. Mark a test with `^{:only-client :clojure}` where they do not,
and say why. The nREPL client connects to a server on a fixed nREPL version.

Each test gets its own REPL, temporary home directory and history file, so your
own rebel-readline config has no effect. Wait for a screen state with `wait-for`
rather than sleeping. A failure prints the final screen and the last raw output.

The suite needs the `clojure` command and has been run on macOS with Java 17.
The interrupt test expects `ThreadDeath`, which depends on `Thread.stop`, and
that no longer works from Java 20 on.
