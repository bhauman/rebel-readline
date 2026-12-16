# Change Log
All notable changes to this project will be documented in this file. This change log follows the conventions of [keepachangelog.com](http://keepachangelog.com/).

## [0.2.0] - Unreleased
### Changed
- Depends on `com.bhauman/rebel-readline` 0.2.0, which uses JLine 4.

## [0.1.12] - 2026-12-14
### Changed
- The startup help message can be suppressed with `:help-message false` or
  `-Drebel-readline.help-message=false`.
- Depends on `com.bhauman/rebel-readline` 0.1.12.

### Fixed
- Fixed inline eval (Ctrl-X Ctrl-E) in the Node REPL, which always failed with a
  Java error.
- Ctrl-C at the prompt no longer stops the Node process, which made the next
  evaluation hang.

## [0.1.11] - 2026-06-20
### Changed
- Depends on `com.bhauman/rebel-readline` 0.1.11.

## [0.1.10] - 2026-06-20
### Changed
- Updated ClojureScript to 1.12.145.
- Switched the dev entrypoint to a Node-backed ClojureScript REPL.
- Depends on `com.bhauman/rebel-readline` 0.1.10.

### Fixed
- Fixed alias completions by passing the current namespace as `:context-ns`.

## [0.1.1] - 2018-02-05
### Changed
- Documentation on how to make the widgets.

### Removed
- `make-widget-sync` - we're all async, all the time.

### Fixed
- Fixed widget maker to keep working when daylight savings switches over.

## 0.1.0 - 2018-02-05
### Added
- Files from the new template.
- Widget maker public API - `make-widget-sync`.

[Unreleased]: https://github.com/your-name/rebel-readline-cljs-service/compare/0.1.1...HEAD
[0.1.1]: https://github.com/your-name/rebel-readline-cljs-service/compare/0.1.0...0.1.1
