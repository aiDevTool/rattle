# Rattle for IntelliJ

An IntelliJ Platform plugin for [Rattle](https://github.com/anthropics/rattle), a Rust-like language whose
programs are verified down to their executable's bytes, and for AnTT, the proof assistant in which Rattle's
contracts, specifications and proofs are written.

The plugin is unofficial: it is not made or endorsed by the authors of Rattle.

## What it does

| | Rattle (`.rt`) | AnTT (`.antt`) |
|---|---|---|
| Parser | Full, after the compiler's own grammar | Declarations, layout and brackets |
| Highlighting | Syntax and semantic; a clause's text is colored as AnTT | Syntax |
| Navigation | Go to Declaration, Find Usages and Rename: variables, items, fields, methods, macros, modules, across files and crates, and the names in a clause; Go to Class and Symbol; Go to Implementation and Super with gutter arrows; Go to Type Declaration | Go to Declaration, Find Usages and Rename: definitions, constructors, modules by `antt-project.json`, `use` lines, variables; Go to Class and Symbol |
| Code insight | Completion (after a dot by the value's type; in a clause's text: parameters as the clause sees them, `result`, `specs.`, `types.`), Quick Documentation with contracts, Parameter Info, inlay hints for types, parameter names and chains | Completion (in proofs also after `now.` and `known.`), Quick Documentation |
| Macros | `macro_rules!` macros are run: what a call writes counts as declared, a call has the type of what it stands for, Show Macro Expansion shows it, and "Expand NAME!" replaces the call with it | |
| Refactorings | Rename, Introduce Variable, Constant and Parameter, Extract Function, Inline Variable and Function, Change Signature, Move | Rename |
| Editor | Structure view, folding, breadcrumbs, commenting, brace matching, indents by Reformat Code and Enter, Move Statement, Join Lines, Extend Selection, Surround With | Structure view, commenting, brace matching, Enter by layout, signs by `\name` |
| Intentions and inspections | Flip, invert `if`, De Morgan, `if let` ↔ `match`, remaining arms, braces of an arm, `pub`, lists on one line or several, `requires`/`ensures`, a clause's name, `#[derive(Drop)]`, a variable's type, imports; inspections for what Rattle refuses, forbidden characters, duplicate names, a clause's layout, modules without files, unknown imports in `ghost` items and `specs.`, the number of a call's arguments, unknown fields, linear values that nothing uses up, calls that turn into a `compile_error!` | ASCII spellings of signs, unknown modules and names in `use` lines |

## Tools

The plugin runs Rattle's tools where it finds them: on `PATH`, where a checkout of Rattle builds them,
or where **Settings | Languages & Frameworks | Rattle** says.

| | |
|---|---|
| Run configurations | `bazel build`, `run` and `test` of a target; `bazel run TARGET.dev`, the trial of a crate's proofs, for all of it or for the functions that `--only` names; `rattle build --unproved`. Arrows in the gutter at `main` and at each `#[test]`, and "Check NAME" on any function |
| Rattle Goals | After a build or a trial: each error, and each function's open goals with what every goal may use. The goals are marked in the code, a double click goes there, and what the compiler offers to paste goes into the crate's `proofs/` by one action. A proof's `known.` is completed with the steps that the check printed |
| Consoles | The places that the compiler names are links |
| AnTT | A file of a library with an `antt-project.json` is checked by `antt` when it is saved: errors, and the goal and context of each hole. "Type or Goal by AnTT" asks about the place of the caret |
| Formatting | Reformat Code by `rattle_format` and `antt fmt`, if Settings ask for it |

Rattle's compiler runs only on x86-64 Linux, and it has not been run with this plugin yet: what reads
its output follows the compiler's source, and is tested on texts written after it. `antt` builds
anywhere with Cargo (`cargo build --release -p antt` in the checkout's `antt/`), and the tests run it.

[`docs/PLAN.md`](docs/PLAN.md) has the plan for the rest: the refactorings that are still missing and
what is left of the tools.

## Installing

Take `rattle-VERSION.zip` from the [releases](../../releases), and in the IDE choose
**Settings | Plugins | ⚙ | Install Plugin from Disk**. It needs an IDE of version 2026.2 or later:
IntelliJ IDEA, RustRover, CLion or any other.

## Building

```sh
./gradlew buildPlugin      # build/distributions/rattle-VERSION.zip
./gradlew test             # the tests
./gradlew runIde           # an IDE with the plugin
./gradlew verifyPlugin -Prattle.verify.ides=/path/to/RustRover.app
```

## Tests

The lexers and the parser follow the compiler's `syntax` crate, and the tests hold them to it:

- **Corpus tests** read every `.rt` and `.antt` file of a checkout of `anthropics/rattle`, and fail on an
  unknown token or a syntax error. They look for the checkout in `reference/rattle-lang`, or where
  `-Prattle.corpus=PATH` says, and pass with a note if there is none.
- **AnTT's lexer** is checked against the samples of AnTT's own (`src/test/resources/antt/words.json`).
- **Parser tests** compare the trees of `src/test/testData/parser/*.rt` with the `.txt` files beside them.
- **Resolve tests** mark a name and the declaration that it has to lead to (`⟦name⟧` and `⟪name⟫`), in one
  file or several, and check Find Usages and Rename the same way. One of them resolves a program against
  Rattle's own `core` and `std` from the checkout.
- **Editor tests** run in a headless IDE: highlighting, structure view, folding, comments, braces.

## Layout

| Folder | Contents |
|---|---|
| `shared/` | The languages: lexers, parsers, the tree, name resolution, indexes, syntax highlighting, basic editing |
| `backend/` | What needs the tree: navigation, completion, inspections, refactorings, and under `tools/` the run configurations, the Rattle Goals window and the calls of `antt` |
| `frontend/` | User interface only |
| `src/test/` | All tests |
| `docs/` | The plan |
| `reference/` | Not in git: Rattle's repository, the Rust plugin and other plugins to learn from |

## License

[Apache License 2.0](LICENSE).
