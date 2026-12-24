# Rattle IntelliJ plugin — мегаплан

Плагин поддержки языка [Rattle](https://github.com/anthropics/rattle) (`.rt`) и языка его контрактов и
доказательств AnTT (`.antt`) для IDE на платформе IntelliJ. Ориентир по набору фич — плагин Rust /
RustRover.

## 1. Что изучено (всё лежит локально в `reference/`, в git не попадает)

| Каталог | Что это |
|---|---|
| `reference/rattle-lang/` | Клон `anthropics/rattle`: компилятор, библиотека, 7 643 файла `.rt`, 20 566 файлов `.antt`, документация |
| `reference/rustrover-plugin/resources/` | Все дескрипторы и ресурсы Rust-плагина из локального RustRover 2026.3 (RR-263.9005.96): 55 XML, описания инспекций и интеншенов, live/postfix/file templates |
| `reference/rust-plugin-marketplace/` | Тот же плагин с Marketplace (id 22407, сборка 263.9005.96, mac-arm64) |
| `reference/docs/jetbrains/` | `rust-plugin.html`, лендинг `jetbrains.com/rust`, 401 страница справки RustRover + оглавление |
| `reference/plugins-examples/intellij-rust/` | Открытый предшественник Rust-плагина (MIT) — основной образец архитектуры |
| `reference/plugins-examples/intellij-community/` | Официальные плагины TOML, Shell, YAML, Properties, EditorConfig, JSON |
| `reference/plugins-examples/intellij-plugins/` | Официальные Terraform/HCL и Protobuf |
| `reference/plugins-examples/{Grammar-Kit,intellij-sdk-code-samples,intellij-platform-plugin-template}` | Инструменты и образцы SDK |

### Ключевые факты о языке

- **Rattle** — синтаксис Rust плюс: клаузы контрактов после сигнатуры (`requires`, `ensures`, `ghost x: {..}`,
  `total_if`, `panics_only_if`, `canceled`, `always`, `spec`, `for ".." {..}`, формы `requires*`, `requires io`,
  именованные клаузы), ghost-поля и ghost-члены трейтов/impl, `ghost { from .. use .. };`, `prove! { .. }`,
  `&pin mut` / `&pin const`, `pin`-поля, `asm fn`, `safe fn`, `final`, именованные impl (`impl Ord for P as ByX`),
  `do { } finally { }`, параметры `level`/`logic`. Нет `union`, `static mut` и т.д.
- Текст в фигурных скобках клаузы — **AnTT**, и заканчивается он по правилам AnTT (комментарии `--`, `{- -}`,
  строки, `«имена»` не считаются скобками).
- Формальная грамматика есть в самом компиляторе: `rattle/compiler/syntax/specs/` (`Tokens`, `Lookahead`,
  `Grammar/*`, `AnttText`, `Hints`, `Literals`). Парсер плагина пишется 1:1 по ней.
- **AnTT** — Agda-подобный язык: layout, mixfix-операторы (`◌+◌`), Unicode-ключевые знаки (`→ × ↦ λ`),
  дырки `?` и `{! e !}`. Есть готовые `antt.tmLanguage.json`, tree-sitter грамматика, список слов с тестовыми
  примерами (`antt/tools/words/words.json`) и LSP-сервер `antt lsp` (hover, definition, formatting, diagnostics,
  semantic tokens).
- **Крейт** = каталог с `BUILD.bazel` (`rattle_library` / `rattle_binary` / `rattle_test`, имя правила = имя
  крейта, `deps`), `src/` (`.rt`, `.rs`), `specs/`, `proofs/`, `lemmas/` (`.antt`). Cargo нет, сборка — Bazel
  либо `rattle build --unproved`.
- Компилятор `rattle` собирается только под x86-64 Linux (часы бутстрапа). Поэтому вся базовая поддержка
  языка в плагине — собственная (лексер, парсер, PSI, резолв), а внешние инструменты подключаются опционально.

### Что умеет Rust-плагин (инвентаризация по дескрипторам)

≈235 инспекций, ≈78 интеншенов, 23 completion contributor'а, 13 line marker'ов, 12 аннотаторов, 7 stub-индексов,
4 inlay-провайдера, code vision, parameter info, структура, форматтер, рефакторинги (rename, move, change
signature, inline, extract, introduce), live/postfix-шаблоны, макро-экспандер, Cargo-модель и tool window,
run-конфигурации, тесты, отладчик, профайлер, покрытие, Valgrind, REPL, crates.io, TOML.

## 2. Архитектурные решения

1. **Самостоятельный плагин, без зависимости от Rust-плагина.** В шаблоне проекта backend зависел от
   `com.jetbrains.rust` — убираю: Rust-плагин платный в IDEA/CLion, а Rattle должен ставиться в любую IDE
   (IDEA Community, RustRover, CLion, PyCharm). `.rs`-файлы крейта остаются за Rust-плагином, если он есть.
2. **Два языка**: `Rattle` и `AnTT`. AnTT внутри клауз — лениво разбираемый фрагмент языка AnTT внутри
   PSI-дерева Rattle (не injection), чтобы подсветка, резолв и переименование работали сквозь оба языка.
3. **Рукописные лексеры и парсеры на Kotlin** (без Grammar-Kit/JFlex): грамматика Rattle задана через точные
   lookahead-тесты (`at_clause`, `at_pin`, `at_item` …), которые проще и надёжнее повторить рекурсивным
   спуском на `PsiBuilder`; заодно полный контроль над восстановлением после ошибок.
4. **Лексер Rattle с малым состоянием**: распознаёт позицию клаузы и выдаёт `{`, `ANTT_CODE`, `}`; содержимое
   режется по правилам `AnttText.antt`. Контекстные слова (`pin`, `raw`, `asm`, `safe`, `level`, `logic`,
   `finally`, `macro_rules`, `prove`) остаются идентификаторами и распознаются парсером.
5. **Модули** (структура шаблона сохраняется, плагин работает и в Remote Dev):
   `shared` — языки, лексеры, парсеры, PSI, подсветка, базовый редактор;
   `backend` — индексы, резолв, инспекции, модель крейтов, инструменты, run-конфигурации;
   `frontend` — только UI.
6. **Платформа**: сборка против IntelliJ IDEA 2026.2, `since-build 262`; проверка Plugin Verifier'ом на
   IDEA 2026.2/2026.3 и RustRover 2026.3.
7. **Тесты** — основной способ проверки. Помимо обычных fixture-тестов есть **корпусные**: каждый `.rt` и
   `.antt` файл из `reference/rattle-lang` должен лексироваться без потерь и разбираться без
   `PsiErrorElement`. Небольшая выборка файлов (Apache-2.0) копируется в `testData`, чтобы CI работал без
   `reference/`.

## 3. Этапы

Каждый этап заканчивается зелёными тестами, `verifyPlugin` и релизом.

### M0 — каркас и первый релиз (0.1.0)

- Языки, типы файлов `.rt` / `.antt`, иконки.
- Лексер Rattle (все токены `Tokens.antt`: raw-строки, вложенные `/* */`, лайфтаймы, raw-имена, суффиксы
  чисел, блоки AnTT) и лексер AnTT (проверяется примерами из `words.json`).
- Подсветка синтаксиса обоих языков, страницы Color Settings, AnTT внутри клауз подсвечивается как AnTT.
- Парсер Rattle целиком по грамматике + PSI; парсер AnTT на уровне объявлений (как tree-sitter грамматика:
  объявления, сигнатуры, блоки layout, термы — плоской последовательностью).
- Комментирование, парные скобки, кавычки, сворачивание, Structure View, breadcrumbs, sticky lines.
- Семантическая подсветка по PSI (объявления, макросы, атрибуты, контекстные ключевые слова, клаузы).
- Проверка шаблона «New Rattle File».

### M1 — навигация и понимание кода (0.2.0)

- Stub-деревья и индексы (имена элементов, impl'ы, модули); Go to Class / Symbol / File Structure.
- Модель проекта: поиск крейтов по `BUILD.bazel` (`rattle_library`/`rattle_binary`/`rattle_test`, `name`,
  `deps`, `test_deps`), корень `src/lib.rt` | `src/main.rt`, дерево модулей (`mod x;` ↔ `x.rt` / `x/mod.rt`,
  `#[path]`), стандартные крейты `core`/`alloc`/`std` из указанного каталога Rattle.
- Резолв Rattle: локальные переменные и паттерны, параметры, generics, лайфтаймы и метки, пути и `use`
  (включая glob и группы), `self`/`super`/`crate`, поля, варианты, ассоциированные элементы, методы
  (по имени с учётом типа получателя, насколько позволяет вывод), `macro_rules!`.
- Резолв AnTT: `from M use a, b as c`, `use M as m`, `mod`, локальные связки (`λ`, `let`, параметры клауз),
  путь модуля ↔ файл (`Rattle.CRATE.specs.File` ↔ `specs/File.antt`, `std`/`native`/`Prim` из каталога AnTT).
- Сквозной резолв: в клаузе — параметры функции, `result`, `self.old/new/now`, `specs.NAME` → `specs/Lib.antt`,
  `types.NAME` → объявление в `.rt`, имена из `ghost { from .. use .. }`; из `proofs/` — `f-needs`,
  `f-given`, `known.*` → функция/клауза в `.rt`.
- Find Usages, Rename (с проверкой зарезервированных слов AnTT и `«»`), Highlight usages, Go to
  super/implementations, line markers (impl ↔ trait, контракт ↔ доказательство, цикл ↔ инвариант).
- Completion: ключевые слова по контексту, имена из области видимости, пути, поля/методы, клаузы, атрибуты
  (`#[total]`, `#[never_panics]`, `#[unconfined]`, `#[partial]`, `#[derive(..)]`), имена прелюдии AnTT.
- Quick Documentation (doc-комментарии, сигнатура с контрактом), Parameter Info, Go to Type Declaration.

Выпущено в 0.2.0 (804 теста; на `alloc` и `heap` из библиотеки Rattle: 0 потерь на путях и импортах, 99.9%
сгенерированных имён, все поля `loop-*`). Индексы — файловые (`RtNamesIndex`, `AnttNamesIndex`), не stub-деревья.
Перенесено дальше: `known.STEP.FIELD` и `now.x` (нужны типы — M3), имена прелюдии AnTT (`Prim`) в резолве и
completion, использования самого имени после `as`, переименование локальных переменных AnTT.

### M2 — редактирование (0.3.0)

- Форматтер Rattle (стиль `rattlefmt` — сверяется по корпусу: отформатированный файл не меняется), блоки
  клауз; отступы AnTT (layout-aware Enter). Code Style settings.
- Enter/typed/backspace handlers, Join Lines, Move Statement, Extend Selection, Surround With, Smart Enter.
- **Ввод Unicode для AnTT**: `\to` → `→`, `\equiv` → `≡`, `\x` → `×`, `\lam` → `λ`, `\N` → `ℕ` … через
  completion и live-шаблоны; замена ASCII-двойников квик-фиксом.
- Live- и postfix-шаблоны (аналоги Rust + клаузы, `prove!`, заготовки `proofs/Invariants.antt`).
- Интеншены: подмножество Rust-набора, применимое к Rattle (add/remove braces, flip binary, invert if,
  match ↔ if let, add remaining arms, import, make pub, specify type, De Morgan, chop/join lists …) плюс
  свои: «добавить `requires`/`ensures`», «дать клаузе имя», «создать `specs`-определение», «создать
  заготовку доказательства/инварианта цикла», «добавить `#[derive(Drop)]`».
- Инспекции синтаксического уровня (то, что компилятор отвергает после разбора): зарезервированные слова,
  запрещённые символы (`Characters.antt`), многострочная клауза не с новой строки, параметр с
  зарезервированным в AnTT именем без `«»`, отсутствующие в языке конструкции (`union`, `static mut`,
  `asm!` …), клаузы в `.rs`, impl добавляет клаузы, дубли имён, именование, неиспользуемые импорты/переменные,
  unresolved reference, отсутствующий `specs/NAME.antt` для `pub mod NAME` и т.п.

Выпущено в 0.3.0 (1418 тестов). Проверено по корпусу: форматтер — 7747 файлов, меняются 38 строк из
1.4 млн; Enter в AnTT — 90% строк после открывающей конструкции; интеншены — ~5000 применений на `library/`
без единой синтаксической поломки; инспекции — 0 срабатываний на коде Rattle, кроме трёх действительно
неиспользуемых импортов в `alloc`. Попутно исправлены резолвер AnTT (взаимные `use *`) и выбор крейта при
одинаковых именах. Отброшено: инспекция «зарезервированное имя параметра без `«»`» — корпус пишет такие имена
без кавычек (`open.piece`), вопреки REFERENCE.md. Перенесено дальше: import/specify type (нужны типы — M3),
запрещённые символы `Characters.antt`, клаузы в `.rs`, внешний `rattlefmt` (M4), spacing/перенос строк в
форматтере (сейчас только отступы).

### M3 — типы (0.4.0)

- Упрощённый вывод типов (литералы, let, вызовы, поля, методы, generics без полноценного trait solving) —
  для completion после точки, inlay hints (типы, имена параметров, цепочки), Go to Type, инспекций
  (линейность: значение без `Drop` выходит из области видимости; несовпадение числа аргументов и т.д.).
- Отображение типа Rattle → вид в клаузе (`u8` → `ℕ`, `i32` → `ℤ`, `Vec<T>` → `List T`, `&T` → `.now`,
  `&mut T` → `.old`/`.new`) — в документации, completion и подсказках внутри клауз.
- Рефакторинги: Introduce Variable/Constant/Parameter, Extract Function, Inline, Change Signature, Move.

Выпущено в 0.4.0 (1577 тестов). Вывод типов — свой движок `RtTyping` (без trait solver): на библиотеке
Rattle типизировано 96% переменных, найден метод у 89% вызовов и поле у 99% обращений; оставшиеся методы —
в основном порождённые макросами (`usize.saturating_add`, `Atomic<usize>.load`) и impl'ы массивов — ждут
раскрытия макросов (M5). На типах построены: completion после точки, Go to Type, документация, inlay hints
(типы, имена параметров, цепочки), инспекции (число аргументов, неизвестное поле, неиспользованное линейное
значение — 0 срабатываний на `core`/`alloc`/`heap`), интеншены «указать/убрать тип» и «импорт». Рефакторинги:
Introduce Variable/Constant/Parameter, Extract Function (с учётом линейности: `&x`/`&mut x`/перемещение),
Inline Variable — на 55 файлах библиотеки ~500 применений без синтаксических поломок, остальные случаи
отклоняются с объяснением. Из перенесённого сделано: `now.x`, `known.args.x`, `it.loop-i.x`,
`let now = it.loop-i` в `proofs/` (97% имён после `now` в `alloc`/`heap`), вид типа в клаузе
(`RtClauseView`: только то, что прямо сказано в REFERENCE.md — `ℕ`, `ℤ`, `Bool`, `List`, `Option`,
`.now`/`.old`/`.new`), запрещённые символы `Characters.antt` (на 7993 файлах корпуса — только собственный
тест компилятора).

Перенесено дальше: Change Signature, Move, Inline Function (M5); шаги `known.STEP` с именами, которые даёт
сборка (`if-x-y`, `borrow-next`, `in-Some` …) — нужны правила именования компилятора или его вывод (M4);
вид в клаузе для остальных типов (кортежи, `char`, строки, свои структуры с моделью); линейность по потоку
управления (сейчас — только «значение нигде не использовано»); клаузы в `.rs`; spacing/перенос строк в
форматтере. Выпущено в 0.7.1 (1721 тест): ожидаемые типы для чисел без суффикса (`RtTyping.expectedOf` — по
`compiler/typeck/src/checker/literals.rt`: суффикс, иначе ожидаемый тип того же класса; переменная с таким числом
получает тип по первому использованию; где ничего не решает — остаётся `{integer}` без подсказки, умолчание
`i32` из `types/src/inference.rt` не показывается, потому что без решателя нельзя знать, что его не изменит
более поздний код).

### M4 — инструменты (0.5.0)

- Настройки тулчейна: `rattle`, `antt`, `bazel`, каталог исходников Rattle; автопоиск.
- Run-конфигурации: `bazel build/run/test //pkg:name`, `bazel run //pkg:name.dev [-- --only PREFIX]`,
  `rattle build --unproved [--watch|--incremental]`; gutter-иконки у `main`, `#[test]`, правил в `BUILD.bazel`.
- Разбор вывода проверки: открытые цели, известные факты, «текст для вставки» → аннотации в редакторе,
  Problems, отдельное окно **Rattle Goals** с переходом к функции и вставкой заготовки ответа.
- AnTT: внешний аннотатор через `antt check --allow-holes` / `antt info --json`, hover с типом терма,
  цели в дырках, действия refine/split; `antt lsp` там, где платформа даёт LSP API.
- Внешнее форматирование: `rattlefmt` (tools/format), `antt fmt`.
- `rattle expand` — просмотр раскрытия макросов.

Выпущено в 0.5.0 (1611 тестов). Настройки тулчейна с автопоиском (`PATH`, затем сборки из клона Rattle).
Run-конфигурации «Rattle»: `bazel build/run/test`, `bazel run TARGET.dev [-- --only PREFIX]`,
`rattle build --unproved` (список крейтов — по рецепту README); gutter у `main` и `#[test]`, «Check NAME» у
любой функции, запуск правила из `BUILD.bazel`. Разбор вывода компилятора (`RattleOutput`) написан по его
исходникам — `cli/src/render.rt`, `cli/rattle/src/sources.rt`, `prover/src/generated/answers.rt`,
`proof-terms/src/terms/text*.rt`: ошибки с местами, цели с накопленными фактами (`-- no longer known`),
«текст для вставки». На нём — окно **Rattle Goals**, разметка целей в редакторе до правки файла, ссылки в
консоли, вставка заготовок в `proofs/`, и перенесённое из M3: `known.STEP` и поля шага в completion берутся из
вывода последней проверки. AnTT: `antt` собран локально Cargo'м (на macOS работает, только без кеша), поэтому
эта часть проверена на настоящем бинарнике: внешний аннотатор через `antt report --allow-holes` (JSON: ошибки,
цели дырок с контекстом, пробы `{! e !}`), действие «Type or Goal by AnTT» через `antt info --json`,
форматирование через `antt fmt --stdout`; `rattle_format` — тем же сервисом.

Не сделано и почему: `antt lsp` — сервер даёт только диагностику, hover, definition и formatting, то есть то же,
что уже взято из `report`/`info`/`fmt`, а LSP API платформы есть не во всех IDE; refine/split — их нет ни в CLI,
ни в LSP (только Rust-API `Surface::split/refine`); `rattle expand` и иконки у правил `BUILD.bazel` — перенесены
в M5; проверка `specs/` и `proofs/` крейта через `antt` невозможна — у крейта нет `antt-project.json`, это
делает `NAME.dev`. Разбор вывода `rattle` и команда `rattle build --unproved`
проверены на настоящем компиляторе 2026-12-23: вторая стадия бутстрапа (`build/stage2/rattle`, весь компилятор с
прувером) под Rosetta падает с SIGILL, но в полной эмуляции (`qemu-system-x86_64`, TCG, ядро Linux 6.12, образ
`rattle-qemu-system`, скрипты в `reference/docker/vm/`) работает. Там собрана библиотека в раскладке Bazel
(`bazel-bin/library/NAME/NAME.rti` и соседние файлы), команда плагина собрала `tests/first_programs/bank` с выводом,
равным `expected.txt`; сняты отчёты об ошибках (`rattle build --unproved`) и об открытых целях (`rattle logic`,
`contracts` для `core`, `theorem` для крейта над `core`). Они лежат в `src/test/resources/rattle-output/` и
читаются тестом `RattleRealOutputTest`. Найдено и исправлено два расхождения: строка про `default_tactic`
(«put this line in proofs/Lib.antt:») не считалась текстом для вставки, и ошибка без целей («needs a size») свой
текст для вставки теряла. Стадии 3–5 бутстрапа (оптимизированный компилятор) под эмуляцией не собирались.

Bazel (2026-12-24): цели, которые называет плагин, сверены с настоящим Bazel 9.3.1 — `bazel query //...
--output=label_kind` в arm64-контейнере на клоне Rattle (20 тыс. целей; список целей правил для крейтов лежит в
`src/test/resources/bazel-query/targets.tsv.gz`, читает `RattleBazelTargetsTest`: 1044 крейта, 1936 `.dev`,
75 тестов). Найдено и исправлено: `NAME.dev` есть не у каждого крейта — `_add_dev` в `bazel/rules.bzl` делает его
только при `proved` не `False` и имени без точки (84 правила из 1044 без него), а плагин предлагал «Check» везде
(`RtBuildFile.Rule.hasDev`); правило с составным именем (`name = mode + "_library"`) читалось как правило с именем
`_library` — теперь оно не правило. Сами действия Bazel здесь не выполнить: им нужен `build/rattle` для x86-64, а
он работает только в госте с полной эмуляцией, где сборка `antt` через `rules_rust` и проверка логики с
библиотекой заняли бы дни. То, что печатает `NAME.dev`, — вывод `rattle theorem` (`bazel/dev.bzl`), который на
настоящем компиляторе уже снят и разобран.

### M5 — доводка

- Structural Search, Copyright, дубликаты.
- Remote Dev: обработчики набора (`RattleTypedHandler`, `RattleBackspaceHandler`, `RattleDocEnterHandler`,
  `AnttSymbolTypedHandler`) живут во `frontend` — по списку «Frontend APIs» документации SDK, PSI им даёт `shared`.
  `runIde` в раздельном режиме (2026-12-24): и хост, и клиент (JBC-262) пишут `Loaded custom plugins: Rattle`,
  ошибок в логах нет. Сам набор в клиенте руками не проверялся. Окно Rattle Goals, настройки и диалог Change
  Signature остаются в `backend` и рисуются с хоста: перенос во `frontend` требует RPC (`@Rpc`, DTO в `shared`)
  ради данных, которые есть только на хосте (пути инструментов, вывод `rattle`), — не делается, пока не мешает.
- Производительность на корпусе AnTT измерена (`AnttPerformanceCorpusTest`), правок не потребовалось: в корпусе
  41 тыс. файлов, 515 МБ (из них 335 МБ — перевод Mathlib). Чтение (лексер + дерево + имена для индекса) идёт
  8–10 МБ/с на одном ядре без провалов на больших файлах (три крупнейших — 19 МБ/с), то есть индексация всего
  корпуса — около минуты работы одного ядра, один раз. Файл 210 кБ с 28 тыс. имён среди 431 файла библиотеки
  подсвечивается за 1,8 с, после правки — за 0,9 с; разрешение имени ~30–40 мкс. Файлы больше 2,5 МБ (в корпусе
  такой один, `std/proofs/System/Linux/Wrappers.antt`) платформа сама оставляет без анализа.

Сделано из M5 — раскрытие `macro_rules!`, выпущено в 0.6.0 (1648 тестов). Движок (`shared/.../macros/RtMacroEngine.kt`) написан по
исходникам компилятора (`compiler/syntax/expand/src/{rules,matcher,fragment,transcribe}.rt`): правила читаются из
токенов, конец фрагмента (`expr`, `ty`, `pat`, `path`, `item`, `stmt` …) спрашивается у парсера плагина, как
компилятор спрашивает свой; отличие — компилятор ведёт все пути по правилу сразу и отказывает при двусмысленности,
плагин берёт `$( .. )*` жадно и возвращается назад. Раскрытие — невидимый файл, чей контекст — вызов
(`RtMacroExpansions`): лексическая область продолжается от вызова, крейт и папка — файла с вызовом. На нём:
имена, объявленные макросами (элементы модуля, `impl`, `trait`), impl'ы из макросов (в том числе для примитивов —
индекс раскрывает вызовы макросов того же файла), тип вызова-выражения и вызова-типа, действие Show Macro
Expansion, интеншен «Expand NAME!». На библиотеке Rattle: все 739 вызовов собственных макросов раскрываются в код
без ошибок разбора; вызовов методов разрешается 96% (было 89%).

В макросах после 0.7.1 сделаны гигиена, `let` из макроса-оператора, макрос в позиции образца и ссылки из
аргументов и правил, макросы из макросов, `derive()`-правила и встроенные `builtin # ..`, после 0.8.0 — impl'ы из
макроса другого файла (см. ниже).

Выпущено в 0.7.0 (1702 теста): Inline Function (один вызов у курсора или все с удалением функции; простой аргумент
подставляется, прочие — в `let` перед телом; отказ с объяснением при контракте, `return`/`?`, generics, методе
трейта, вызове из другого модуля; на 55 файлах библиотеки 14 применений без поломок, 422 отказа — 256 из них из-за
контрактов), проверка орфографии (комментарии, имена, строки) и TODO для обоих языков. Change Signature (имя, порядок/имена/типы
параметров, новые и удалённые, тип результата; вызовы следуют, метод трейта меняется вместе с impl-ами; на
библиотеке 89 применений без поломок). Move (F6) — элементы верхнего уровня файла
в другой файл того же крейта, impl-ы идут за типом; пути и импорты переписываются, нужное импортируется,
элемент при необходимости становится `pub(crate)`; на крейтах `os`/`arena`/`heap` 70 переносов без потери
разрешения имён, 44 отказа — почти все из-за приватных имён модуля. Перенос между крейтами не делается (модули
и `macro_rules!` — см. ниже); имена, которые сборка даёт доказательствам (`модуль-имя-…`), не переписываются —
перенос такого элемента отклоняется. Иконки у правил
`BUILD.bazel` не делаются: без плагина Bazel это простой текст, у которого нет элементов для маркера. Вместо
`rattle expand` — раскрытие внутри IDE.

После 0.7.1 (владелец 2026-12-23: доделывать отложенное, от простого к сложному):

- Клаузы в `.rs` — инспекция `RattleRustFileContractInspection` по `compiler/driver/src/modules/rs_files.rt`: текст
  читается сначала с `requires`/`ensures`/`ghost` как именами, при ошибках разбора — как Rattle; места совпадают с
  тестом компилятора `tests/errors/dialect/rs_contracts`, на 368 `.rs`-файлах корпуса срабатываний нет.

- Copyright — модуль плагина `rattle.copyright` (грузится, если есть плагин Copyright): штатный
  `UpdateAnyFileCopyright` для обоих типов файлов, как у Rust-плагина.

- Дубликаты — модуль `rattle.duplicates` (грузится при `intellij.platform.duplicatesDetector`, то есть в платных
  IDE): `RattleDuplicateScope` по образцу `RsDuplicateScope`. Одинаковость `a + b` и `b + a` не делается: `CommonDuplicateScope` сравнивает лёгкое дерево без типов и не даёт переставлять операнды, а `+` в Rattle — `Add` любого типа, где перестановка меняет и смысл, и порядок вычисления.

- Structural Search — модуль `rattle.structuralsearch` (грузится при `intellij.platform.structuralSearch`):
  `RattleStructuralSearchProfile` на общем `StructuralSearchProfileBase` платформы — поиск и замена, в отличие от
  Rust-плагина, где только поиск по структурам/типам/константам. Шаблон читается как элементы файла, иначе как тело
  функции. Переменная на месте члена `impl`/`trait`/`mod` и поля структуры (`impl $T$ for $U$ { '_members* }`):
  парсер читает одинокую переменную как член (`TEMPLATE_MEMBER`) только пока разбирается шаблон
  (`RtParsing.asTemplate`), в коде это по-прежнему ошибка. Фильтр «Type» у переменной-выражения
  (`RattleExpressionTypePredicate`): тип называется как в коде (`Option<u8>`), одним именем (`Option`) или
  регулярным выражением; выражение с неизвестным типом не подходит ни под один. API сверено по
  `StructuralSearchProfileBase.java` платформы и по классам `intellij.platform.structuralSearch.jar`.

- Макросы: гигиена по `compiler/syntax/src/tokens.rt` (`Origin`): метка имени — вызов, чьи правила его написали
  (`RtMacroExpansions.markOf`), переменную и метку видят только имена той же метки; макрос, определённый в теле,
  видит переменные выше себя. `let` из макроса-оператора виден ниже вызова (`RtLexicalScope.macroLets`). Макрос в
  позиции образца раскрывается (`RtExpansionKind.PATTERN`). Имена в аргументах вызова (`TOKEN_TREE`) и в телах
  правил — ссылки (`RtMacroReferences`): первые разрешаются через раскрытие, вторые — как если бы стояли на месте
  определения макроса; на них работают Go to Declaration, Find Usages и Rename.

- Макрос, написанный макросом (`RtMacroExpansions.writtenMacros`), находится вызовами в своём и в чужих файлах.
  `#[derive(Имя)]` выполняет `derive()`-правило макроса (`RtMacroExpansions.ofDerive`, вход — элемент без своих
  derive и ghost-полей, как в `compiler/syntax/expand/src/derive.rt`); «вызов» такого раскрытия — имя в атрибуте.
- Встроенные правила `builtin # ИМЯ МОДУЛЬ` выполняются (`RtMacroDefinition.BuiltIn`, по
  `compiler/syntax/expand/src/built_in.rt` и `built_in/format.rt`): `format_args` и родственные пишут
  `(match (&(a),) { (__argument_0,) => МОДУЛЬ::Arguments::new("..").display(__argument_0, "..") })`; там, где значение
  знает только сборка (`line!`, `env!`, `cfg!`), стоит значение того же типа. Имя в строке формата (`"{count}"`) —
  ссылка (`RtMacroReferences.inText`), токен в раскрытии происходит из места внутри строки. После 0.8.1 выполняются
  и остальные: `derive_debug` пишет `impl МОДУЛЬ::Debug` по `built_in/debug.rt` (рукав на структуру или вариант,
  `T: Debug` на каждый параметр-тип и на каждый `T::Item` в полях; без `#[derived]` и без времён жизни в `for<>`),
  `with_tests`/`with_io_tests` пишут `callback! { }` — список тестов знает только сборка. `compile_error` ничего
  не пишет, как и в компиляторе (`Error::Requested`): вызов, который им является или в него раскрывается,
  отмечает инспекция `RattleCompileErrorInspection` (`RtMacroExpansions.requestedError`), кроме кода под `#[cfg]`.
- Пробелы в форматтере: `RattleSpacingTable` — таблица «пара токенов (+ что их держит) → 0 или 1 пробел», снятая
  с корпуса (`backend/src/main/resources/rattle/spacing.tsv`, 1593 строки; корпус однозначен: из 7 млн пар расходятся
  только рукописные тесты). `RattleSpacingCorpusTest` сверяет таблицу с корпусом, а с
  `-Prattle.spacing.write=ФАЙЛ` пишет её заново. Не трогаются: токены макросов, клаузы, комментарии, элементы с
  derive и `#[rattlefmt::skip]`. Переносы строк по-прежнему остаются как написаны (их делает внешний `rattlefmt`).
- Линейность по потоку (`RattleLinearFlow` в `TypeInspections.kt`): структурный обход области жизни переменной
  (параметр — тело функции, простой `let` — остаток блока). Значение использовано там, где стоит его имя, если это
  не `&x` и не метод с `&self`; `if` — если обе ветки, `match` — если все рукава; `return`/`break`/`panic!` путь
  закрывают. В цикле, замыкании, токенах макроса, при затенении имени — молчит. Тип из модуля с
  `#![dialect(Rust)]` (и модулей ниже) не линеен. Корпус: `library/` (549 файлов) и `compiler/`+`tools/`
  (3517 файлов) — 0 срабатываний.
- Локализация: сообщения вынесены в `messages/RattleBundle.properties` (backend) и
  `messages/RattleSharedBundle.properties` (shared: парсеры, цвета, макросы); XML называет инспекции и действия
  ключами. Значения читает `RattleMessages.format` как шаблоны `MessageFormat` (апостроф удваивается), а не
  `DynamicBundle.getMessage`: платформа принимает `&` перед буквой за мнемонику (`&mut`) и форматирует числа по
  локали. Ключи, которые читает сама платформа (`hints.*`, `inspection.*.name`, `action.*`), пишутся как есть.
  `RattleBundleTest` сверяет код, XML и файлы. Переводов нет: перевод кладётся рядом как
  `RattleBundle_<язык>.properties` (русской локали в IDE нет). Описания live-шаблонов берутся из
  бандла (`resource-bundle`/`key` в XML шаблонов), слова видов («function», «struct») — из `kind.*` общего бандла
  через `RattleKinds.shown`; само `kind` остаётся словом, о котором спрашивает код (`kind == "parameter"`).
  HTML-описания инспекций и намерений в бандл не выносятся: платформа читает их из файлов
  `inspectionDescriptions/`/`intentionDescriptions/`, и перевод кладётся такими же файлами.
- Move: `macro_rules!` (встаёт перед первым не-импортом целевого файла; без `#[macro_export]` — отказ, если вызов
  остаётся в другом файле) и модуль в своём файле (`RattleItemMover.fromModule`: строка `mod name;` переносится как
  элемент, файл `name.rt`/папка `name/` переезжают под модуль целевого файла, `super`-пути, ведущие наружу,
  пишутся полностью, приватное выше модуля и `pub(super)`/`pub(in ..)` — отказ). Корпус `os`/`arena`/`heap`:
  73 переноса без потери разрешения имён, 43 отказа. Перенос между крейтами не делается: он меняет `deps` в
  `BUILD.bazel`, требует `pub` у всего, что остаётся видно, и ломает имена доказательств — это решение автора, а
  не механическая правка.
- Impl'ы из макроса другого файла (после 0.8.0). Индекс видит один файл и не знает, что напишет вызов чужого
  макроса, поэтому для вызова среди элементов он записывает имена из аргументов как `impl:`/`traitimpl:`
  (`sized!(u16)` → `impl:u16`), сам вызов — как `itemcall:sized`, а для макроса с `impl` в правилах — имена из
  правил как `implinmacro:Card`. `RtCrates.implFiles` складывает: файлы по имени плюс файлы с вызовами макросов,
  в чьих правилах есть это имя; дальше, как и раньше, файл раскрывается и берутся настоящие impl'ы. После 0.8.1 —
  и через макрос, вызванный из правила другого макроса: `callinmacro:inner` у макроса, чьи правила зовут `inner!`,
  а `implinmacro:` — и у макроса без `impl`, но с вызовом (имя уходит во внутренний: `ranked!(Card)`).
  `RtCrates.implWriters` берёт макросы с именем, которые пишут impl сами или через вызванных, и поднимается по
  `callinmacro:` до тех, что вызваны среди элементов.
- Вид в клаузах (`RtClauseView`) по `compiler/proving/statements/src/sources.rt`: `char` → `ℕ`, float → `Float`,
  `()` и `!` → `⊤`, `str` → `List ℕ`, кортеж до 12 полей → `A × B`, тип с `impl Model` → его `Value` с
  подставленными аргументами, прочие свои структуры → `types.модуль-Имя`; `&pin const` → `x.reference.now`.

### Чего не будет (нет в языке/тулчейне)

Cargo и crates.io, отладчик и профайлер (у исполняемых файлов нет debug info), покрытие, Valgrind, REPL,
процедурные макросы, build-скрипты.

## 4. Релизы

- Версии `0.x.y`, changelog в `CHANGELOG.md`, артефакт — `build/distributions/rattle-*.zip`.
- Каналы: GitHub Releases репозитория плагина и JetBrains Marketplace (нужны токен `PUBLISH_TOKEN`,
  имя вендора и лицензия — см. открытые вопросы).

## 5. Открытые вопросы к владельцу

1. ~~Marketplace~~ — решено 2026-12-22: публикация `PUBLISH_TOKEN=… ./gradlew publishPlugin` токеном вендора
   «Code» (лежит вне репозитория, в `~/.config/languagePacks/marketplace.key`); листинг — плагин 37583.
2. ~~Linux-машина~~ — решено 2026-12-22: компилятор собирается в локальном Docker (образ `rattle-bootstrap`,
   `docs/docker/rattle-bootstrap.Dockerfile`, amd64 под Rosetta, 40 ГБ памяти); после сборки — прогнать run-конфигурации и
   окно Rattle Goals из 0.5.0 на настоящем выводе. Сделано 2026-12-23 в полной эмуляции (см. M4), кроме запусков
   через Bazel.
