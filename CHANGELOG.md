<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# Rattle Changelog

## [Unreleased]

## [0.1.1] - 2026-12-21

### Added

- AnTT: a parser for declarations, the blocks of the offside rule and brackets. It reads the `.antt` files
  of `anthropics/rattle` with no syntax error.

### Changed

- The plugin is under the Apache License 2.0.

## [0.1.0] - 2026-12-21

### Added

- Rattle (`.rt`): lexer and parser after the grammar in the compiler's `syntax` crate. They read every
  `.rt` file of `anthropics/rattle` with no syntax error.
- Rattle: syntax highlighting, with the text of a clause, a ghost member or a `prove!` colored as AnTT.
- Rattle: semantic highlighting of declarations, calls, macros, attributes, types and the words that are
  keywords in one place each (`pin`, `raw`, `asm`, `safe`, `level`, `logic`, `finally`).
- Rattle: structure view, folding, breadcrumbs, commenting, brace matching, color settings.
- AnTT (`.antt`): lexer checked against the samples of AnTT's own lexer, syntax highlighting, commenting,
  brace matching, color settings.
