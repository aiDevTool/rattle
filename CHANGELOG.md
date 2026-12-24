<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# Rattle Changelog

## [Unreleased]

## [0.8.3] - 2026-12-24

### Added

- Move takes items to a file of another crate. What is named across the two crates becomes `pub`, `crate::`
  in the moved code is written with the old crate's name, and each crate gets the other among the `deps`
  of its `BUILD.bazel` if it now names it. The move is refused if two crates would need each other, if
  what stays is not `pub`, and for a module with its files or a `macro_rules!`.
- Tools | Read Rattle's Output from a File: what `rattle` or Bazel printed on another machine is shown in
  the Rattle Goals window and in the code, as after a check.
- Duplicates: operands of `+`, `*`, `&`, `|`, `^`, `==`, `!=`, `&&` and `||` that changed places are the
  same code.

### Fixed

- Remote Development: brackets are paired, a doc comment goes on after Enter and AnTT symbols are typed in
  the client. The handlers were registered for the client alone, which gives the keys to the host.

## [0.8.2] - 2026-12-24

### Added

- An inspection for a call that is a `compile_error!` or turns into one, as a macro's rule for the input
  that it doesn't take does: the call is marked with the message, as the compiler refuses it. Nothing is
  marked under `#[cfg(..)]`.
- `#[derive(Debug)]` writes its impl, as the compiler's built-in rule does, so Show Macro Expansion shows
  the `fmt` that a struct or an enum gets. The built-in rules `with_tests` and `with_io_tests` are run
  too, with an empty list of tests.

### Fixed

- "Check" and the trial of a crate's proofs are offered only where Bazel has the target `NAME.dev`: not
  for a crate with `proved = False`, nor for one whose name has a dot, such as `stack_depth.proved`. A
  rule of a `BUILD.bazel` whose name is put together, as `name = mode + "_library"`, is no longer taken
  for a rule called `_library`. The plugin's targets were compared with those of `bazel query` on the
  Rattle repository.
- An impl that a macro writes is found when that macro is called from a rule of another macro, however
  deep, and when the type's name is in the rule of the outer one: `cards!()` whose rule is
  `ranked!(Card)`.

## [0.8.1] - 2026-12-24

### Added

- Search Structurally: a variable stands for a member of an impl, a trait or a module, and for a field
  of a struct: `impl $Trait$ for $Type$ { '_members* }`, `mod $name$ { '_items* }`. The templates
  "Impls of a trait" and "Traits" come with the plugin.
- Search Structurally: the filter "Type" of a variable that is an expression. A type is named as the code
  writes it (`Option<u8>`), by its name alone (`Option`) or by a regular expression.
- The descriptions of the live templates, and the words such as "function" and "struct" in completion,
  Find Usages and messages, are in the plugin's bundles, to be translated with the rest.

### Fixed

- An impl that a macro of one file writes at its call in another file is found from every file: methods
  of `sized!(u16)` on a `u16`, and the impls of a trait that such calls write.

## [0.8.0] - 2026-12-24

### Added

- A `.rs` file of a crate of Rattle is in the Rust dialect and can't have a contract or ghost code. Each
  clause, ghost field or member, level, `prove!` and proof attribute in one is marked as the compiler would
  refuse it, with a fix that renames the file to `.rt` and adds `#![dialect(Rust)]`. As in the compiler,
  `requires`, `ensures` and `ghost` are names there wherever the file reads so.
- Copyright: Code | Update Copyright and the notice on commit work for `.rt` and `.antt` files, with their own
  tabs in Settings | Editor | Copyright | Formatting. The notice is the comments at a file's top.
- Duplicates: the inspection "Duplicated code fragment" reads Rattle's code, in the IDEs that have it.
  Comments and commas don't count, and Settings | Editor | Duplicates say whether literals, variables'
  names, and the names of fields and of what is called make two fragments differ.
- Search Structurally and Replace Structurally for Rattle, in the IDEs that have them. A template is code
  with variables: `$value$.unwrap()`, `let $name$ = $value$;`, `struct $Name$ { '_fields* }`,
  `fn $name$('_parameters*) requires { $condition$ } { '_statements* }`. A variable stands for a name, an
  expression, a type, a pattern or all the text of a clause, and with a count for several arguments,
  fields or statements. Seven templates come with the plugin.
- Macros keep their names apart, as the compiler does: a variable or a label that a macro's rules
  declare is seen only by the names of those rules, and a name of the rules does not see the variables
  around the call. A name that the call passes keeps its meaning, and a macro that is defined in a body
  sees the variables above it.
- A `let` that a statement's macro writes with a passed name declares that variable for the statements
  below the call: `declare!(x); x + 1`.
- A macro in a pattern's place is run: `if let just!(found) = value` declares `found`, with its type.
- Names among a macro's arguments, where the arguments are no plain expressions, and names in what a
  macro's rules write, are references: Go to Declaration, Find Usages and Rename reach them. A name that
  the macro declares, as the `made` of `make!(fn made)`, is where its function is shown, and Find Usages
  starts from it.
- A macro that a macro writes, as `macro_rules! $name { .. }` in a rule does, is found by its calls, in
  its own file and in the others.
- `#[derive(Name)]` runs the `derive()` rule of a macro `Name` on its item, as the compiler does: without
  the item's derives and its ghost fields. What the rule writes, such as an impl, is resolved, typed and
  found like any other code.
- The rules that say `builtin # NAME`, whose text the compiler writes, are run: `format_args!` and the
  macros on top of it (`format!`, `println!`, `write!`, `assert!` with a message), `stringify!`, `pin!`,
  `cfg!`, `line!` and the like. So their calls have types, and their arguments are the code's.
- A name in a format string, as the `count` of `println!("{count} left")`, is a reference to the variable:
  Go to Declaration, Find Usages and Rename reach it.
- Reformat Code puts the spaces of a line as Rattle's own formatter does: `fn add ( a:u8 )->u8{a+b}`
  becomes `fn add(a: u8) -> u8 { a + b }`. The rules are what that formatter did in every file of
  Rattle's repository. A macro's tokens, a clause's text, and an item with a derive or
  `#[rattlefmt::skip]` keep their spaces, as they do there. Line breaks stay as they are written.
- The inspection of linear values follows the code's paths: it marks a value of a type with no `Drop`
  that one branch of an `if` or one arm of a `match` uses up and another leaves, and one that is only
  borrowed before its scope ends. It says nothing where it can't tell, as in a loop, a closure or a
  macro's tokens.
- In Remote Development the pairing of brackets, AnTT's signs by their short names, Enter in a doc
  comment and Backspace in an empty pair are answered by the client, with no trip to the host.
- The plugin's messages can be translated: the texts of inspections, intentions, refactorings, the
  parsers, the run configurations and the settings are in `messages/RattleBundle.properties` and
  `messages/RattleSharedBundle.properties`, and the XML names inspections and actions by their keys.
  The English texts are as they were.
- Move (F6) takes a `macro_rules!` and a module. A macro goes above its calls in the file that it goes
  to; one without `#[macro_export]` is refused if a call elsewhere would no longer see it. For
  `mod name;` the line goes to the other file, the module's file and the folder of its own modules go
  under that file's module, the paths and imports that named the module name its new place, and what
  the module's code named by `super` is written in full. A module that uses what is private above it
  is refused.
- A clause's view of more types, in completion, in the documentation and in the proof state: a `char` is a
  `ℕ`, a float a `Float`, `()` a `⊤`, a `&str` a `List ℕ`, and a tuple of up to twelve fields a product,
  `ℕ × Bool`. A type with an `impl Model` is the `Value` that it gives, with the type's arguments in it,
  and any other struct or enum is `types.NAME`. What a `&pin const` points to is `x.reference.now`.

### Fixed

- The inspection of linear values marked a value of a type that a module with `#![dialect(Rust)]`
  declares. Every type of such a module, and of the modules below it, can be dropped.

### Changed

- A function, a type or a variable that a macro declares is shown at its name among the call's arguments,
  and no longer at the call as a whole, where the call passes that name.

## [0.7.1] - 2026-12-23

### Added

- A number with no suffix has the type that the code around it asks for, as the compiler gives it: a
  written type, the parameter it is given for, a field, what the function returns, the other side of an
  operator, an index, the length of an array. A variable that holds such a number has the type that its
  first use asks for, and shows it as a hint: `let mut i/*: usize*/ = 0; while i < n { .. }`. Where
  nothing in sight decides, it stays `{integer}` and gets no hint.

### Fixed

- Move (F6) at a name that means an item moves that item, and no longer the one in which the name
  stands.
- Rattle Goals: the line that the compiler offers for the default tactic ("to have the default tactic try
  every goal, put this line in proofs/Lib.antt:") is a row to paste, and no longer a remark.
- Rattle Goals: an error that lists no goals but offers text for `proofs/`, as the one that asks for a
  recursion's size does, has that text as a row to paste under it.

### Changed

- The reading of the compiler's reports, the links in a console and the command of
  `rattle build --unproved` are now checked against the compiler itself: the tests read reports that it
  wrote for errors of types, names, borrows, moves, macros and syntax, and for open goals of loops,
  overflows, bounds, recursion and marks.

## [0.7.0] - 2026-12-22

### Added

- Inline Function (Refactor | Inline, on a function or one of its calls). At a call it replaces that call
  with the body; at the function's name it replaces every call and removes the function. A plain argument
  is written where its parameter was, and any other is computed once in a `let` before the body. It
  refuses, and says why, wherever the code could come to mean something else: a contract that the callers
  would lose, a `return` or a `?`, generic parameters, a trait's method, a call from another module, a
  receiver that would be computed twice.
- Change Signature (Refactor | Change Signature, on a function or one of its calls): the name, the order,
  names and types of the parameters, new parameters and ones taken away, and what the function returns.
  Every call follows — its arguments go in the new order, and a new parameter gets the value given for
  its callers, or its own name where the function calls itself. A trait's method changes together with
  the methods of the impls that stand for it. `self` stays. A list that is written on lines stays on
  lines, with its comments. It refuses to take away a parameter that is still used, to reorder under a
  use of the function as a value, and a name that the function already uses.
- Move (Refactor | Move, F6) for what a file holds at its top: functions, structs, enums, traits,
  constants, statics and type aliases go to another file of the same crate, and a struct's or an enum's
  impls go with it. Paths and imports that named the item name its new place; code that used its bare
  name gets an import; what the moved code itself names is imported where it goes, and its `self::` and
  `super::` paths are written out. An item that is still used from outside its new module becomes
  `pub(crate)`. It refuses a move that would hide something private from code that needs it, a name
  that means another thing in the target file, and an item that the crate's proofs name by its module.
- Spelling is checked in Rattle's comments, declared names and quoted text, and in AnTT's comments and
  names. TODO comments of both languages are in the TODO window.

### Fixed

- A macro whose rules take their input a token at a time, or one that fails in some other way, no longer
  keeps its file out of the index.
- Refactor | Change Signature and the other refactorings that the platform asks a language's first
  provider for are now found: the plugin had two providers for Rattle, and the wrong one came first.

## [0.6.0] - 2026-12-22

### Added

- The plugin runs `macro_rules!` macros. A call is matched against the macro's rules as the compiler does
  it: each fragment (`expr`, `ty`, `pat`, `path`, `item`, `stmt` and the rest) ends where Rattle's grammar
  says, and a `$( .. )*` is taken as often as the rest of the rule allows. What a rule writes is read as
  code that stands where the call does, so it sees the variables and the items around the call. A
  variable inside a clause's AnTT text is replaced too, and `$crate` is the macro's own crate.
- What a macro writes counts as declared. The functions, types and impls of a call among the items, or
  inside an `impl` or a `trait`, are found by Go to Declaration, completion, the types and the inspections,
  and navigation to one of them goes to the call. The methods that a macro gives to `u8`, `usize` and
  the like are found from other files as well, when the macro is defined in the file that calls it.
- The type of a macro's call that is an expression or a type is that of what the macro writes.
- Show Macro Expansion (Ctrl+Alt+Shift+M, and in the editor's menu) shows what the call at the caret
  turns into, with the macros that it calls run too, and its lines indented.
- The intention "Expand NAME!" at a call's name replaces the call with what the macro writes.

### Changed

- Of the method calls in Rattle's own library, 96% now resolve (89% before): most of what was missing
  is written by macros. Each of the 739 calls of the library's own macros expands to code that parses.

## [0.5.0] - 2026-12-22

### Added

- Settings | Languages & Frameworks | Rattle: where `bazel`, `rattle`, `antt`, `rattle_format` and the
  checkout of Rattle's repository are. Each one that is left empty is looked for on `PATH`, and then
  where the checkout builds it. The paths are kept in the workspace file, since they are one machine's.
- Run configurations of the kind "Rattle", for a Bazel target such as `//tests/programs/cat`:
  `bazel build`, which alone gives a verdict; `bazel run`; `bazel test`; `bazel run TARGET.dev`, the
  trial that rechecks what changed, with `--only` for the functions whose names in proofs start so;
  and `rattle build --unproved`, with the crates below the target listed after the recipe of Rattle's
  README.
- An arrow in the gutter at `main` of a `rattle_binary` and at each `#[test]` whose crate has a
  `rattle_test`. Run on any function's header offers "Check NAME", the trial of that function alone,
  and on a rule of a `BUILD.bazel` its trial, build, run or test.
- In a console, the places that the compiler names (`--> PATH:LINE:COLUMN`, and a note's `at`) are
  links, found under the folder of the build or by the path's end in the project.
- The Rattle Goals window. When a build or a trial ends, it lists each error, and for each function
  the goals that are left open: a goal's claim, the line that asks for it, the compiler's remarks, and
  every fact that the goal may use, kept up as the output adds and takes back entries. Double click
  goes to the code. What the compiler offers to paste ("answer each goal in proofs/, like this:") is a
  row too, and Paste Into Proofs writes it into `proofs/Lib.antt` or `proofs/Invariants.antt`: the
  imports among the file's own, the declarations at its end, and the two header lines if the file is
  new.
- The errors and the open goals of the last check are marked in the code, each goal at its line, until
  the file is edited.
- In a proof, `known.` is completed with the steps that the last check printed for the function's
  goals, such as `if-x-y`, `push` or `loop-i`, and a step with its fields, as `known.push.ensures`.
  The compiler names a step after the code's shape, so its output is where these names are to be had.
- AnTT's own check of a file of a library that has an `antt-project.json`: `antt report --allow-holes`
  runs when the file is saved, and the editor shows its errors, and at each hole the goal with its
  context, and whether the term of a probe `{! e !}` fits. A crate's `specs/` and `proofs/` are no such
  library, so those are the build's to check.
- "Type or Goal by AnTT" (Ctrl+Alt+Shift+T, and in the editor's menu) asks `antt info` what stands at
  the caret or in the selection: a name's type as declared and as it is used there, a term's type, a
  hole's goal.
- Reformat Code can use the tools' own formatters for a whole file, if Settings say so:
  `rattle_format` for Rattle and `antt fmt` for AnTT. A text that the tool refuses stays as it is, and
  a notification has the tool's words.

## [0.4.0] - 2026-12-22

### Added

- The plugin now works out the types of Rattle's expressions and variables: literals, `let`, calls with
  their generic arguments, fields, methods of impls and traits, derived traits, closures by the bound
  that takes them, patterns with their binding modes, operators, ranges, `?`, indexing and what a type
  dereferences to. It is no full trait solver, so a type that only later code decides stays unknown,
  and then nothing is said of it. On Rattle's own libraries it types 96% of the variables, and finds
  the method of 89% of the method calls and the field of 99% of the field reads.
- Completion after a dot lists the fields and the methods of the value's type, through what it
  dereferences to, each with its type as the value's type arguments make it.
- Go to Type Declaration and Quick Documentation of a variable use its type where none is written.
- Inlay hints, each with its switch in Settings | Editor | Inlay Hints: the type of a variable that is
  declared with none; the names of the parameters at a call's arguments, where the argument doesn't say
  the name itself; the type after each line of a chain of calls over three lines or more.
- Refactorings in Rattle. Each one refuses, and says why, where the code would change its meaning:
  - Introduce Variable, with every occurrence of the expression in the block if you choose so. It
    doesn't take an expression out of a loop's condition, a closure or a match arm without braces.
  - Introduce Constant, with the type of the expression, above the item and its comment.
  - Introduce Parameter: every call of the function then passes the expression.
  - Extract Function, from an expression or from whole statements. The variables that the code reads
    become parameters, and those that it declares for the code after it are returned. Rattle's values
    are linear, so a variable that is still needed afterwards is lent as `&x` or `&mut x`, and one
    that isn't is moved. In an impl the function becomes a method or `Self::name`.
  - Inline Variable, with brackets around the value where it needs them.
- Intentions: "Specify the type explicitly" and "Remove the explicit type" on a `let`, and "Import"
  on a name that the file doesn't know and another module declares, by the shortest path that passes
  the name on.
- Inspections, each checked to report nothing in Rattle's own libraries:
  - a call with more or fewer arguments than the function, the method, the tuple struct or the variant
    takes;
  - `value.name` where the value's struct or tuple has no such field;
  - a variable of a linear type, one with no `Drop` and no `Copy`, that nothing uses up;
  - a character that no file of Rattle may hold: a control, a mark with no width, another kind of line
    break, a mark that turns the text's direction. The quick-fix removes them all.
- In a crate's proofs, what is read off the records that the build hands a proof leads to the code:
  `now.count` in an invariant is the function's variable `count` at that loop, `known.args.limit` is
  the parameter, `it.loop-i.count` and `let now = it.loop-i in now.count` are the loop's state,
  `now.invariant` is the invariant, and `now.self.old.received` is the field of the type. Such names
  are completed, found by Find Usages, and renamed with the variable. Of the names after `now` in the
  proofs of Rattle's `alloc`, 97% lead to their variable.
- How a clause sees a value: the documentation of a variable and its entry in a clause's completion
  show `count : ℕ` for a `u8`, `ℤ` for a signed integer, `Bool`, `List ℕ` for a `Vec<u8>` or a slice,
  and `items.old, items.new : List ℕ` for what a `&mut` points to. After `x.` in a clause, `now`, or
  `old` and `new`, are offered, and then the fields.

### Changed

- Renaming a loop's variable also renames it where an invariant reads it, as in `now.i`.

## [0.3.0] - 2026-12-22

### Added

- AnTT's signs are typed by short names after a backslash, in `.antt` files and in the text of a clause:
  `\to` and a space writes `→`, `\lam` `λ`, `\==` `≡`, `\N` `ℕ`, `\<<` `«`. A backslash opens the list
  of them all. The names follow LaTeX, Agda and Lean; the table covers the signs that Rattle's libraries
  use most.
- Reformat Code and Enter indent Rattle as Rattle's own formatter does: bodies, lists, clauses, `where`,
  match arms, chains and operators that begin a line. Only the indent of a line changes; the spaces
  within it and the line breaks stay. The text of a clause, a quoted text of several lines and a
  macro's tokens stay as they are written. Checked against 1.4 million lines of Rattle's own code:
  fewer than 40 lines differ.
- Enter in AnTT puts the caret where the line above asks: four columns further after `=`, `:`, `↦` and
  `use`, two after `where`, `do`, an open bracket, a binder's dot and a `let`'s `=`; under the first line
  of a header that took several lines.
- Move Statement Up and Down moves a whole member of a list in Rattle: a statement, an item with its doc
  comment, a match arm, a field, a variant, an argument on its own line, a clause of a function. It stops
  at the list's ends, keeps a body's value the last, and gives the list's last member its comma.
- Join Lines in Rattle joins a link of a chain to what it follows and a bracket to what it holds, takes
  away the comma that ended a list's last line, and makes one doc comment line of two.
- Extend Selection in Rattle stops at what a pair of brackets holds, at a text without its quotes, at a
  member's whole lines, at all the lines of a comment, and in a clause's text at what the brackets around
  the caret hold.
- Surround With in Rattle: statements go into `if`, `while`, `loop`, `unsafe` or a block, and an
  expression into brackets, `!( )`, `Some( )`, `Ok( )` or `Err( )`.
- Live templates. In Rattle, among items: `f`, `pf`, `tf` (a total function with `ensures`), `rf` (with
  `requires` and `ensures`), `tfn`, `st`, `sd`, `en`, `im`, `imt`, `tr`, `gu` (`ghost { from .. use .. };`),
  `dd`, `tg`; among statements: `ifl`, `whl`, `lel`, `fori`, `fore`, `whi`, `mat`, `pr` (`prove!`), `pl`.
  In AnTT: `imports` (the block that a file of specs or proofs starts with), `spec`, `lemma`,
  `invariants`, `given`, `measure`, `proofs`, `goal`, `cases`, `step`, `branch`.
- Postfix templates in Rattle: `.if`, `.while`, `.match`, `.let`, `.ret` take the whole expression before
  the dot; `.not`, `.ref`, `.refm`, `.par`, `.some`, `.ok`, `.err` take the one that is chosen.
- Inspections, each checked to report nothing in Rattle's own libraries and compiler:
  - an ASCII spelling of an AnTT sign (`->`, `<=`, `|->`, `::` …) in an AnTT file or a clause, which AnTT
    reads as a name, with a fix that writes the sign;
  - a clause of several lines that starts beside its `{`, with a fix that moves it below;
  - what Rattle refuses: `static mut`, a static in an `extern` block, `asm!`, `include_bytes!`,
    `extern "system"`, `#[link]`, `repr(packed)`, `repr(C)` or a 128-bit `repr` on an enum;
  - a `requires` or an `ensures` on a method of a trait's impl;
  - a second parameter, field, variant, type parameter, clause or item of one name.
  - a module or a name of an import that is not there: in a `use` line of AnTT, in a
    `ghost { from .. use .. };` and after `specs.` in a clause. Nothing is said of a library whose text
    the project does not have, nor of a module that passes such a library's names on;
  - `mod name;` with neither `name.rt` nor `name/mod.rt`, and in AnTT `mod Name` with neither
    `Name.antt` nor `Name/Lib.antt`, each with a fix that makes the file;
  - a variable or a parameter that nothing reads (no code, macro, `{name}` in a text or clause), with a
    fix that starts its name with `_`; an import whose name the file never writes, with a fix that
    removes it. In `core`, `alloc` and `heap` they find three imports, which are unused indeed;
  - a name that is not in its usual shape: `CamelCase`, `snake_case` or `UPPER_CASE`.
- Intentions in Rattle, each tried on Rattle's own library to leave text that still parses:
  - on an operator: flip `a + b` or `a < b`, and De Morgan's law for `&&` and `||`;
  - on `if`: invert it, or turn an `if let` into a `match`; on `match`: turn it into an `if let`, or add
    the arms for the variants that are left;
  - on `=>`: add or remove the braces of an arm;
  - on an item or a field: make it public or private; on a struct or an enum: add `#[derive(Drop)]`;
  - in a list of arguments, parameters, fields, names of a `use` or elements: one line each, or all on
    one line;
  - on a function: add a `requires` or an `ensures`; on a clause: give it a name.
  - on a function: start its proof in `proofs/Lib.antt` (`pub NAME {𝓁} : needs.NAME-needs {𝓁}` with a
    hole), or the invariants of its loops in `proofs/Invariants.antt`, with the file's head and the
    import if they are missing.
- A fix for a name that the crate's specs lack: it starts the definition in `specs/Lib.antt`.
- Typing. In a clause's text a bracket gets its pair, a closing one is typed over and Backspace takes an
  empty pair, as elsewhere; so do `⦃ ⦄` in AnTT, and `{!` writes a probe `{!  !}`. In Rattle `<` after a
  type, `impl`, `::` or a function's name gets its `>`. Enter in a `///` or `//!` comment goes on with it.
- Complete Statement in Rattle closes the brackets of the line, and gives `if c`, `match x` or `fn f()`
  its braces, a statement its `;`, and an arm or a field its `,`.
- Settings | Editor | Code Style | Rattle, with the indents that Reformat Code and Enter follow.

### Fixed

- Two AnTT modules that pass on all of each other's names (`pub from A use *` and `pub from B use *`) no
  longer send the resolver in a circle when a name is in neither.
- Of two crates with one name, `Rattle.NAME.crate.proofs` and `Rattle.NAME.specs` in a file mean the
  crate that the file is in.

## [0.2.0] - 2026-12-22

### Added

- Rattle: names resolve. Go to Declaration, Find Usages, Highlight Usages and Rename work for variables,
  parameters, labels, lifetimes, generic parameters, items, variants, fields, methods, macros, modules and
  imports, in one file and across the files and crates of a project.
- Rattle: a crate is found by its `BUILD.bazel`, a `mod name;` by its file, and the names of `core`'s and
  `std`'s preludes with no import.
- Rattle: the names of the code in a clause's AnTT text refer to it: parameters, `self`, ghost parameters,
  the variables around a closure or a `prove!`, and a type's fields in its invariant. Renaming one of them
  rewrites the clauses too, with `«»` around a word that AnTT reserves.
- Rattle: Go to Class and Go to Symbol; Go to Implementation and Go to Super between a trait and its
  impls, with arrows in the gutter.
- Rattle: completion of the names in scope, of what follows a path or a dot, of a struct's fields in a
  literal or a pattern, of imports, attributes and derives, and of the keywords and clauses that fit the place.
- Rattle: Quick Documentation with the declaration, its module, its doc comment, its contract and what
  its `#[total]`-like attributes promise.
- Rattle: Parameter Info in the calls of functions, methods, tuple structs and tuple variants, and
  Go to Type Declaration from a variable, a parameter, a field, a constant or a function.
- AnTT: names resolve. A module's path leads to its file by `antt-project.json` (the library's name,
  `src`, mounts, also at a path with dots), `mod` lines and `Lib.antt`; a `from .. use` line leads to the
  declaration, through `as`, through what a module passes on and through a glob; a name of a term leads to
  its declaration, its `where` block, its named block, or the binder of its variable (`λ`, a telescope,
  `let`, a pattern). An operator is found by its words: `a + b` for `◌+◌`.
- AnTT: Find Usages and Rename, with `«»` around a reserved word, and Go to Declaration from a `mod` line
  to its file.
- Rattle and AnTT meet. In a clause `specs.x` leads into the crate's `specs/Lib.antt`, `types.X` to
  the crate's type, variant or constant, and a name that a `ghost { from .. use .. };` item brings to its
  declaration; the names on the `ghost` line lead there too. In a crate's AnTT `Rattle.c.specs` and
  `Rattle.c.crate.proofs` are the crate's folders, and `f-given` and `f-needs` lead to the function `f`.
  Find Usages and Rename go across both: renaming a spec rewrites the clauses.
- The names that the build writes lead to the Rattle they are written from: in `Rattle.c.crate.needs`,
  `.given`, `.goals` and `.contracts`, and in `Rattle.c.types` and `Rattle.c.contracts`, a name such as
  `vec-editing-impl-Vec-T-resize-returns-goal` leads to the method `resize` of `Vec` in the module
  `vec::editing`, and `types.fmt-integer-Radix-head` to the enum. Renaming the function or the type
  rewrites its part of those names.
- AnTT: Go to Class and Go to Symbol, a structure view (types with their constructors and fields,
  definitions with their `where` functions, named blocks), and Quick Documentation with the declaration,
  its module, the comment above it and a type's constructors or fields.
- AnTT: completion of the modules of a path, of the names of a `from .. use` list, of what follows the
  dot of a module or a type, and in a term of the variables, the names in scope and the keywords.
- Rattle: completion in a clause's AnTT text: parameters, `self`, `result`, ghost parameters, a type's
  fields in its invariant, what follows `specs.` and `types.`, and the names that `ghost` lines bring.
- An arrow in the gutter leads from a function to the definitions of its crate's `proofs` that answer
  for it (`find : find-given`, `find-miss : needs.find-returns-clause-miss-goal`), and from such a
  definition back to the function.
- A loop and its invariant are tied: the field `loop-i` (also `loop-i-measure`) of a proof's record leads
  to the loop that the build names `i` — by its label, its `for` variable or the first variable of its
  `while` condition — with arrows in the gutter both ways. Renaming the variable or the label rewrites
  the field.
- Renaming a module renames its file, and the reverse: `mod x;` with `x.rt` or the folder of `x/mod.rt`,
  and `mod B` with `B.antt` or the folder of `B/Lib.antt`.
- Rattle: the arguments of a macro that are expressions, as in `assert!(a < b)`, are parsed, so that the
  names in them are found and renamed.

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
