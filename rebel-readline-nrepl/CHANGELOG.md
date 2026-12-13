# Change Log

## [Unreleased]

### Changed

- Allow the startup help message to be suppressed with `:help-message false`,
  `--no-help-message`, or `-Drebel-readline.help-message=false`.

### Fixed

- Inline eval (`Ctrl-X Ctrl-E`) shows the error when an evaluation fails, rather
  than `nil` after a delay.
- `:repl/toggle-background-print` turns background printing off, and no longer
  makes other output print twice.

## [0.1.11] - 2026-06-20

### Added

- Detect `.nrepl-port` in the current directory when no explicit port is supplied.
- Support `:port-file` / `--port-file` for connecting from another directory.
- Document Git `clojure -Ttools install-latest` installation.

### Changed

- Depends on `com.bhauman/rebel-readline` 0.1.11.
