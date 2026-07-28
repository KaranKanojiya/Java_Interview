# Java Interview Canvases

Visual, single-page study sheets ("canvases") for this repo — one HTML file per topic, grouped by the 7 levels.
Each canvas distills the interview Q&A embedded in the source files into a scannable, colour-coded reference,
and every low-level section points back to the exact runnable class it covers.

## Open the hub

Start here: **[`index.html`](index.html)** — a grid of all 19 canvases grouped by level.

## How to view

- **Browser** — double-click any `.html` (or `open index.html`). Works fully offline.
- **Cursor / VS Code** — install the **Live Preview** extension, right-click a `.html` → **Show Preview**
  (renders in an embedded tab, hot-reloads on save). Or right-click → **Open in Default Browser**.
- **Export to PDF** — open a canvas in the browser and print (`Cmd/Ctrl+P`); a print stylesheet switches it to a light theme.

## Layout

```
canvas/
  index.html            hub — links every canvas, grouped by level
  assets/canvas.css     shared design system (edit once, restyles all canvases)
  NN-<slug>.html        one canvas per topic (numbered by level order)
```

## Canvas index

| # | Canvas | Level | Source package |
|---|--------|-------|----------------|
| 01 | OOP & Inheritance Model | 1 · Core | `level1_core/oop`, `hashcode_equals` |
| 02 | Collections Internals | 1 · Core | `level1_core/collections` |
| 03 | Strings & the String Pool | 1 · Core | `level1_core/strings` |
| 04 | Generics & Type Erasure | 1 · Core | `level1_core/generics` |
| 05 | Exceptions & Control Flow | 1 · Core | `level1_core/exceptions` |
| 06 | Immutability, Equality, Enums & Serialization | 1 · Core | `level1_core/{immutability,enums,serialization,sorting}` |
| 07 | Streams Pipeline | 2 · Java 8 | `level2_java8/streams` |
| 08 | Lambdas, Functional Interfaces & Optional | 2 · Java 8 | `level2_java8/{lambda,functional_interfaces,optional,method_references,datetime}` |
| 09 | Java Memory Model & Thread Fundamentals | 3 · Concurrency | `level3_multithreading/basics` |
| 10 | Executors & Thread Pools | 3 · Concurrency | `level3_multithreading/executors` |
| 11 | Locks & Synchronizers | 3 · Concurrency | `level3_multithreading/{locks,synchronizers}` |
| 12 | CompletableFuture & Fork/Join | 3 · Concurrency | `level3_multithreading/{completable_future,fork_join}` |
| 13 | Concurrency Patterns & Pitfalls | 3 · Concurrency | `level3_multithreading/patterns` |
| 14 | Modern Java Language Features (9–17) | 4 · Senior/Staff | `level4_java9to17/*` |
| 15 | Virtual Threads & Structured Concurrency | 5 · Staff | `level5_java17to21/{virtual_threads,structured_concurrency,scoped_values}` |
| 16 | Pattern Matching, Records & Sequenced Collections | 5 · Staff | `level5_java17to21/{pattern_matching_switch,record_patterns,sequenced_collections,string_templates}` |
| 17 | JVM Memory & Garbage Collection | 6 · JVM | `level6_jvm_internals/{memory_model,gc}` |
| 18 | JVM Execution — Class Loading, JIT & Diagnostics | 6 · JVM | `level6_jvm_internals/{classloading,jit,memory_leaks,profiling}` |
| 19 | Project Valhalla & Future Java (25/26) | 7 · Principal | `level7_java25_26/*` |

## Run the code a canvas references

Each canvas has a **"Run it — repo file map"** section. From the repo root:

```bash
mvn compile
java --enable-preview -cp target/classes interview.<level>.<pkg>.<ClassName>
```

## Editing / restyling

All canvases share `assets/canvas.css`. Change a colour or spacing there once and every canvas updates.
Canvas markup uses only the classes documented at the top of that stylesheet.
