# Languages and formats

Every entry is highlighted. The other words of this page:

- **Click**: Ctrl/Cmd+Click goes to the definition.
- **Rename / Usages**: rename and Find Usages. Find Usages honours the scope picked in the dialog, and searches a local
  in its container only.
- **Inheritance**: Go to Implementation, with Ctrl/Cmd+Alt+B or Ctrl/Cmd+Alt+Click.

Lite has no completion, import management, inspections, formatting, run/debug or build tool windows, by design.

| | Language or format | Click | Rename / Usages | Replaces |
|---|---|---|---|---|
| **Programming** | [Rust](#rust) | with types | yes | Rust (RustRover plugin) |
| | [Kotlin](#kotlin) | with types | yes | Kotlin |
| | [Python](#python) | with types | yes | Python, Python Community |
| | [TypeScript, JavaScript, JSX/TSX](#typescript-and-javascript) | with types | yes | JavaScript and TypeScript |
| | [Angular templates](#angular-templates) (`*.component.html`, inline `template:`) | component members, with types | yes | Angular and AngularJS |
| | [QML](#qml) | with types | yes | QML (Marketplace) |
| | [Groovy](#groovy) (Gradle scripts, Jenkinsfile) | lexical, declared types | yes | Groovy |
| | [Scala](#scala) (Gatling simulations, sbt) | lexical, written types | yes | Scala |
| | [Dart](#dart) (Flutter), `pubspec.yaml` | with types | yes | Dart |
| | [Lua](#lua) | with tables | yes | EmmyLua, Luanalysis (third-party) |
| | [Shell: sh, bash, zsh](#shell) | yes | yes | Shell Script |
| | [fish](#fish) | yes | yes | — |
| | [Rego (Open Policy Agent)](#rego) | rules, variables, packages | yes | Open Policy Agent |
| **Markup** | [Markdown](#markdown), with a preview | links, anchors | yes | Markdown |
| | [HTML `<script>` / `<style>`](#html) | as JavaScript / CSS | yes | JavaScript and CSS inside HTML |
| | [Handlebars](#handlebars-and-mustache) | partials, block parameters | yes | Handlebars/Mustache |
| | [Jinja2](#jinja2) | variables, macros, includes | yes | — |
| | [Mustache](#handlebars-and-mustache) | partials | yes | Handlebars/Mustache |
| **Diagrams** | [D2](#d2) | shapes, classes, variables, imports | yes | — |
| | [Mermaid](#mermaid) | participants, states, nodes, classes | yes | Mermaid |
| **Interfaces** | [Protocol Buffers](#protocol-buffers) | with packages | yes | Protocol Buffers |
| | [Bruno](#bruno) | `{{variables}}` | yes | — |
| | [OpenAPI v1, v2, v3 (YAML, JSON)](#openapi-asyncapi-json-schema) | `$ref` | yes | OpenAPI Specifications |
| **Specifications** | [Gherkin](#gherkin) | steps → definitions, `<placeholders>` | columns | Gherkin, Cucumber plugins |
| | [JFlex](#jflex) | macros, states | yes | Grammar-Kit (its JFlex part) |
| | [Grammar-Kit BNF](#grammar-kit-bnf) | rules, tokens, token texts | yes | Grammar-Kit (its BNF part) |
| **Build and tasks** | [Makefile](#makefile) | yes | yes | Makefile Language |
| | [just](#just) | yes | yes | Just (third-party) |
| | [Dockerfile](#configuration-and-data-formats) | yes | yes | Docker (language part) |
| | [Terraform, Terragrunt (HCL)](#terraform-and-terragrunt) | yes | yes | Terraform and HCL |
| **Configuration** | [YAML](#configuration-and-data-formats) | anchors, `$ref`, [GitHub Actions](#github-actions), [Serverless and CloudFormation](#serverless-and-cloudformation) | yes | YAML, GitHub Actions Manager (third-party), Serverless Framework, AWS CloudFormation |
| | [HOCON](#configuration-and-data-formats) | yes | yes | HOCON |
| | [Dotenv](#configuration-and-data-formats) | yes | yes | .env files support |
| | [INI](#configuration-and-data-formats) | — | — | Ini |
| | [JSON5](#configuration-and-data-formats) | — | — | — |
| | [ARB](#dart) (Flutter messages) | `@key`, Dart getters | yes | Flutter Intl (third-party) |
| | [KDL](#configuration-and-data-formats) | — | — | KDL Document Language |
| | [Properties](#configuration-and-data-formats) | yes | yes | Properties |
| | [TOML](#cargotoml-and-version-catalogs) | `Cargo.toml`, Gradle version catalogs | yes | Toml |
| | [CODEOWNERS](#configuration-and-data-formats) | paths | rename of a file | — |
| | [IntelliJ plugin descriptors](#intellij-plugin-descriptors) | classes, `xi:include`, `config-file` | usages of a class; rename follows | Plugin DevKit (its XML part) |
| | [Ignore files](#configuration-and-data-formats) | paths | rename of a file | .ignore |
| **Styles** | [CSS](#configuration-and-data-formats) | yes | yes | CSS |
| | [Sass (indented syntax)](#configuration-and-data-formats) | yes | yes | Sass |
| | [SCSS](#configuration-and-data-formats) | yes | yes | Sass |
| **Data** | [CSV, TSV](#csv-and-tsv), with a table preview | — | — | — |
| | [Log files](#log-files) | stack frames, `path:line` | — | Ideolog (reading and click; not its filters) |
| | [SQL](#configuration-and-data-formats) | — | — | Database Tools and SQL (language part) |

Plugin size: ~3.5 MB zipped, every language included (official Rust plugin ~150 MB, official Kotlin plugin ~500 MB,
official Python plugins ~325 MB, official JavaScript/TypeScript plugin ~220 MB).

Try every entry in [`playground/`](../playground/README.md).

## Programming languages

### Rust

- **Click**: locals, parameters, items, modules, `use` (groups, aliases, globs); members with type inference
  (generics, traits and their associated types, `Deref`, `#[derive]` through the trait), also through closures, patterns,
  operators, iterators and `.await`. `a.b()` with an unknown type offers all the methods `b`.
- **Dependencies**: std (`rustup component add rust-src`) and Cargo crates, as sources. The opened file's own
  `Cargo.toml` (nearest one, never above the attached project) → `cargo metadata --locked` (without `--locked` when that
  fails, for example on a stale `Cargo.lock`, then with `--no-deps`: the crates of the project only) → only the crates
  that crate declares. Files outside the module tree borrow the crate of their directory. Cargo and rustc run only when
  the user trusts the project, because the project's `.cargo/config.toml` chooses the `rustc` that cargo runs; until
  then, crates are inferred from the file layout.
- **Inheritance**: Go to Implementation lists the `impl Trait for X` blocks and the sub-traits of a trait, the
  items implementing a trait `fn`, constant or associated type, and the `impl` blocks of a struct, enum or union.
  Ctrl/Cmd+Click on the name of an item of a trait `impl` goes to the trait's item. Usages of a trait item include its
  implementations, and renaming either side renames the trait item, every implementation and their calls.
- **Macros**: Ctrl/Cmd+Click works in the arguments of a macro that are a list of expressions, such as
  `info!("{}", a.b)`, and in the pattern of `matches!` and `assert_matches!`. A macro out of std with a syntax of its
  own (`json!({"a": b})`) or in braces has only tokens as arguments.
- **Limits**: no macro expansion, `#[cfg]` not evaluated (a chooser shows every candidate). A method that a macro
  implements goes to its trait, or nowhere when the macro writes it without a trait, such as `saturating_add` of a
  number. A variable whose type only a later line tells (`let mut v = Vec::new(); v.push(a)`) has an unknown type.
  The prefix of a glob import (`use x::*`) is found among the names of its module, not through its other globs.
  Implementations are found by the trait's name: not the ones written through a `use Trait as Other` alias, made by a
  macro or by `#[derive]`, nor a sub-trait written `trait B where Self: A`.

### Kotlin

- **Click**: locals, parameters, declarations, packages, imports (aliases, star); members with type inference
  (generics, supertypes, extensions, scope functions `it`/`this`); Kotlin `p.name` finds Java `getName()`, and `p.url`
  finds `getURL()`. `p.name = x` is a usage of `setName()`. The members that Kotlin renames find their Java method:
  `map.keys` → `keySet()`, `map.entries` → `entrySet()`, `n.toInt()` → `intValue()`, `list.removeAt(0)` → `remove(int)`.
  `A::f`, `a::f` and `super.f()` → the member `f`.
- **Inheritance**: Go to Implementation lists the Kotlin subclasses of a class or
  interface (Kotlin or Java), also through a Java one, and the overrides of a member; Ctrl/Cmd+Click on an `override`
  name goes to the member it overrides. Usages of a member include its overrides, and renaming a member renames all that
  it overrides and all that overrides it.
- **Version catalog**: in a `*.kts` script, `libs.foo.bar` → the entry `foo-bar` (or `foo_bar`, `foo.bar`) of
  `gradle/libs.versions.toml`, beside the script or above it; `libs.versions.x`, `libs.plugins.x`, `libs.bundles.x` the
  same. Find Usages of an entry lists the scripts; renaming it updates an accessor only when its last segment alone
  changes.
- **Dependencies**: the JDK, Java sources, and the jars **already in** `~/.gradle/caches` (nothing is downloaded): the
  file's `build.gradle(.kts)` (+ `gradle/libs.versions.toml`, beside it or above it) → declared coordinates,
  `kotlin("x")` and their POM dependencies. Without a build script (or a declared Kotlin version) the newest cached
  `kotlin-stdlib` is used, read from its compiled facade classes (`CollectionsKt`, `StandardKt__StandardKt`…).
  A rich version of the catalog gives its `prefer`, else its `strictly`, else its `require`. A range alone has no jar.
  An IntelliJ plugin project also has the classes of its IntelliJ and of the bundled plugins that it uses: Lite finds
  them in `.intellijPlatform/`, where the IntelliJ Platform Gradle Plugin lists them. The Gradle plugin of the IDE is not
  necessary. After a clone, a clean of the Gradle cache or a change of the IntelliJ version, run a build
  (`./gradlew buildPlugin`).
- **Overloads**: chosen by argument count, then by argument types (positional and named, `vararg`, Java primitives as
  their boxes, the elements of an array, an integer literal also fits `Long`): the most specific parameter wins, and
  unknown types keep every candidate.
- **Smart casts**: an `is` check narrows a parameter, a `val`, a local `var`, `it` or a destructured entry where it
  holds: `if (x is T)`, the guard `if (x !is T) return` (or `throw`, `break`, `continue`), `x is T && …`,
  `x !is T || …`, `when (x) { is T -> … }`, `when (val s = …)`, `when { x is T -> … }`, `require(x is T)` /
  `check(x is T)`.
- **Limits**: no implicit conversions, no lambda types in overload choice; smart casts do not see assignments after the
  check, several `is` conditions of one `when` entry or null checks; generic inference only for
  declared types, compiled extensions (`toList`; `map`, `let`…, from the result of the lambda or of the `A::f` that they
  get) and common collection/scope functions; no type for the result of an operator (`a + b`, `a to b`, `a ?: b`), for
  a lambda given to a Java method (`stream.map { }`), or for `it` when the collection is an implicit `this`; no target
  for the members of an array (`size`), which no class file declares. Libraries open as decompiled classes (no sources
  jars are downloaded). Kotlin built-ins (`Int`, `String`, `List`…) navigate to their Java counterparts.

### Python

- **Click**: LEGB scopes, `import` / `from` / relative / `*`, type aliases (`type A = …`); members from annotations,
  `self.x`, bases, `Optional` / `list[...]`.
- **Dependencies**: the project (`.`, `src/`), the venv's `site-packages` and the stdlib, as sources. The stdlib of a
  venv comes from its `pyvenv.cfg` (`home`, `version`): the venv's interpreter, a file of the project, never runs.
  Without a venv, or when its `pyvenv.cfg` leads to no stdlib, the system's `python3` runs isolated (`-I`) in the
  temporary folder.
- **Inheritance**: Go to Implementation lists the subclasses of a class (`class B(A)`, `pkg.A`, `A[int]`,
  an import alias), and the methods and class attributes of the same name in them. Ctrl/Cmd+Click on the name of an
  overriding method or attribute goes to the one of the nearest base class. Usages of a method include its overrides,
  and renaming either side renames the whole chain, a property with its setter.
- **Limits**: built-ins written in C (`str`, `float`, `math`…) have no source to navigate to; types come from
  annotations, constructors and `self` only (no inference through untyped calls). Inheritance follows written bases:
  not a `Protocol` implemented by shape, `self.x = …` attributes or dunder methods (`__init__`, `__repr__`…). A write
  through an object (`a.size = 2`) is not a usage of `size`: a rename leaves it.

### TypeScript and JavaScript

One language, JSX/TSX included.

- **Highlighting**: written types by kind, without resolve: a type parameter of an enclosing declaration, an
  interface of the file, else a class (an interface imported from another file included).
- **Click**: ES imports and re-exports, `export *`, `require`, `module.exports`; members with types (annotations,
  generics, inferred returns, callbacks `xs.map(x => x.id)`, `await`, unions, tuples, index signatures, mapped types,
  `this.x =` in JavaScript). The type arguments of a call come from its arguments, else from the type that its place
  expects.
- **Dependencies**: the file's `package.json` (and its workspaces) → the declared packages found in **its own**
  `node_modules` (never a parent folder's), their dependencies, every `@types` package, and `typescript/lib` (else the
  global Node installation's). Nothing is installed: run `npm install` once. `node_modules` itself is excluded from
  indexing; only those packages are indexed. A dependency name that is not a package name (`..`, `a/b/c`) is ignored,
  and so is a workspace out of the project (`../*`), so a `package.json` cannot make another folder a library. Imports
  follow Node/TypeScript resolution: `exports`/`types`/`main`, `@types/x`, `tsconfig.json` `paths`/`baseUrl`, `./a.js` →
  `a.ts`, `index.*`, `declare module "x"`.
- **Inheritance**: Go to Implementation lists the classes implementing an interface, the interfaces extending it, the
  subclasses of a class and an object literal annotated with the type (`const x: Api = { … }`); for a member, the
  members of the same name in them (`override` is optional; static and instance apart). Ctrl/Cmd+Click on the name of
  such a member goes to the one of the nearest supertype. A constructor parameter that declares a property
  (`constructor(readonly size: number)`) is a member too. Usages of a member include its overrides, and renaming either
  side renames the whole chain, a getter with its setter and an overload with the other ones.
- **Limits**: no full type checker (no overload resolution beyond argument count, no narrowing, no conditional-type
  evaluation: both branches are tried, and `infer` has no type); untyped JavaScript is typed from initializers, `new`,
  returns and `this.x = …` only. ES5 constructor functions are followed: `X.prototype.m = …`, `this.m = …` inside `X`
  and static `X.m = …`.
  Inheritance is the written one (`extends`, `implements`): not a type matched by shape, a supertype named through an
  alias, mixins (`extends mix(Base)`), merged declarations or constructor parameter properties.

### QML

- **Click**: `id`s, properties, signals, `function`s, enums, inline components, `Foo.qml` types, `import "dir"`,
  Qt modules, `import "x.js" as X`, `qs.*` of Quickshell; with types: `root.x`, `anchors.fill`, `Layout.fillWidth`,
  `onXChanged` → `x`, `Component.onCompleted`, `Math.max`, `Text.AlignLeft`. JavaScript parts use the TypeScript module.
- **Rename**: handlers follow (`onCountChanged` → `onTotalChanged`); Find Usages includes them.
- **Dependencies**: Qt type descriptions (`.qmltypes`, `qmldir`) and QML files of the Qt import paths.
- **Limits**: `var` properties and JavaScript values set from C++ are untyped. `qs.*` needs the Quickshell config (the
  folder of `shell.qml`) in the project. JetBrains' own QML plugin (Marketplace, closed source, uses the qmlls language
  server) is not needed.

### Groovy

Groovy 2 to 5: `.groovy`, `.gvy`, `.gradle` (not `.gradle.kts`), `Jenkinsfile`, scripts with a `groovy` shebang.

- **Click**: locals declared before the use (`def`, typed, `def (a, b) = …`), parameters, closure parameters and the
  implicit `it`, `for` / `catch` / try-with-resources variables; names inside strings (`"$name"`, `"${expr}"`, slashy
  strings); script methods, top-level variables and bindings (`x = …` without a declaration → its first assignment).
- **Classes**: fields and methods through implicit `this`, `this.x`, `super.m()`, outer classes and inherited members
  (`extends`, `implements`, traits); `x.name` → `getName()` / `isName()` / `setName()` when there is no field. Class
  names in types, `new`, casts, annotations: same file, nested, `import a.b.C` (also `as Alias`, `.*`, `import static`),
  same package, fully qualified.
- **Members** `a.b` only where the type is written: a declared type, `new C()`, `this`, `super`, static `C.m()`, enum
  constants, the declared return type of a call.
- **Jenkins and Gradle**: a call to an otherwise unknown name (`deployApp(…)`) → `call` in `vars/deployApp.groovy` of
  the project; `load 'x.groovy'` and `apply from: 'x.gradle'` → the file (the file's folder, then the project root).
- **Rename**: a renamed class updates imports and types; a renamed `vars/` step file updates its calls; a renamed
  `load` / `apply from:` target updates the path.
- **Limits**: no JDK/GDK, Gradle DSL or Jenkins DSL model (`println`, `sh`, `stage`, `dependencies { … }` stay
  unresolved); no type inference (`def x = make(); x.m()` is not followed, but `P x = make()`, `def x = new P()` and
  `make().m()` with a declared return type are); closure delegates are not followed; classes of another package need an
  import; paths in interpolated strings are not followed; `Jenkinsfile.<suffix>` names are not taken (`Jenkinsfile.yaml`
  is YAML); `<% %>` templates are not Groovy. As for Groovy itself, `run [1, 2]` is an index. A keyword ends the path of
  `"$a.b"` (`"$this.class"` reads `this`).

### Scala

Scala 2 and the common Scala 3 syntax: `.scala`, `.sc`, `.sbt`.

- **Click**: locals declared before the use, local `def`s and classes anywhere in their block, parameters of every
  clause, type parameters, lambda parameters (`x => …`, `(a, b) => …`), pattern variables (`case`, `val (a, b) = …`,
  `x @ …`, `catch` cases), `for` generators and definitions, names inside interpolated strings (`s"$name ${expr}"`).
- **Members**: of the enclosing class / trait / object / enum and of outer ones, constructor parameters, inherited
  members through `extends` / `with` (project sources), `this.x`, `super.x`. `a.b` only where the type of `a` is
  written: a declared type, `new C(…)`, a case-class or `apply` call `C(…)`, an object, the declared result type of a
  call, or a `val` / `def` whose value is one of these. `a op b` → the method of `a`. Named arguments → the parameter.
  Overloads by name, then by argument count (default values and `T*` count).
- **Classes and objects**: same file, same package across files, chained `package` clauses, package objects; imports
  `a.b.C`, `a.b._` / `a.b.*`, `a.b.{C, D => E, _}`, `C as D`, relative and local imports, `import obj._`; fully
  qualified names. A type is the class, a value is the object; `C(…)` → the `apply` of the companion, else the class.
- **Rename**: a class and its companion are renamed together; imports, types, `new`, calls and named arguments follow.
- **Inheritance**: Go to Implementation lists the classes, objects, traits, enums, enum cases and
  `new T { … }` naming a type after `extends` / `with`, and for a member the ones overriding or implementing it there
  (`override` is optional; a `def` by its number of parameters, a `val` also for a parameterless `def`).
  Ctrl/Cmd+Click on the name of such a member goes to the one of the nearest supertype. Usages of a member include its
  overrides, and renaming either side renames the whole chain, a getter with its setter (`size` and `size_=`).
- **Scala 3**: `enum`, named `given`s, `extension`, `using`, `if … then`, braceless templates and bodies with `end`
  markers; its keywords are contextual, so Scala 2 code using `end` or `given` as names is unaffected.
- **Limits**: no jars, so the JDK, the Scala library (`String`, `List`, `Option`…) and the Gatling DSL (`exec`, `http`,
  `scenario`, `check`…) stay unresolved; no type inference (untyped lambda parameters, generics, `xs.map(_.x)`), no
  implicits or givens; no inheritance through a type alias, a self type or `given … with`; a class of another package
  needs an import; in a Maven multi-module build lookups stop at the nearest `pom.xml`; symbolic names (`+`, `::`) are
  not renamed or listed; XML literals and a few rare Scala 3 layouts are reported as errors.

### Dart

`.dart` (Dart 3: records, patterns, class modifiers, extension types).

- **Highlighting**, without resolve: a name written like a type (`Text`, `_BadgeState`, `T`) is one, so constructor
  calls and static accesses (`Colors.blue`) are colored as types and a named constructor (`EdgeInsets.all`) as a call;
  a member after a dot (`b.title`) as a field; import prefixes and constants written `MAX_SIZE` stay plain.
- **Click**: locals declared before the use, local functions, parameters, closure parameters, `for` / `for in` and
  `catch` variables, the variables a pattern binds (`final (a, b) = …`, `case int n when …`, `if (x case final T v)`),
  type parameters, names inside strings (`'$name ${expr}'`); `this.x` and `super.x` parameters → the field or the
  parameter of the superclass.
- **Members**: fields, methods, getters and setters, named and factory constructors, enum values, static members,
  inherited ones through `extends` / `with` / `implements` / `on`, extension methods. `a.b` follows the type of `a`:
  declared, or read from its value (`var a = A();`, `A.named()`, `const A()`, a call and its return type, a field or a
  getter, `await`, `as`, `!`, a cascade `a..b()`), with type arguments (`Box<A>().value`, the element of a `List<A>`,
  the variable of a `for in`, also for a class that extends or implements a collection). A `T extends A` has the
  members of `A`. As in Dart, the last mixin comes before the other mixins, then the superclass, then the interfaces;
  `super.b` starts after the class itself.
- **Operators and literals**: `a + b`, `-a`, `a[i]` give what the operator of the type of `a` returns (`int + int` is
  an `int`, with a `double` a `double`); comparisons, `is`, `!`, `&&` and `||` a `bool`; `{k: v}` is a `Map`, `{a}` a
  `Set`; an assignment and a `switch` expression have the type of their value. The elements of a collection are read
  through `if`, `for` and spreads (`[if (c) a]`, `[...xs]`, `{for (final x in xs) k: x}`).
- **Records and patterns**: `r.$1` and `r.name` of a record → the field of its type or of its literal, with its type;
  the variables of a pattern take the type of what they match: `final (a, n: b) = r`, `for (final (k, v) in pairs)`,
  `case Circle(:final radius)`, `case [var first, ...]`, `case {'k': final v}`, `if (x case final y)`. The label of a
  pattern field (`Circle(radius: var r)`) → the member or the record field. The label of a record literal (`(n: a)`)
  → the field of the record type the literal is given to: a typed variable, the result of its function, a parameter.
- **Extensions**: a member no class declares comes from the extensions the file sees, the ones whose `on` type the
  receiver is (a supertype, `on List<T>` with `T` read from the receiver, `on T` with its bound, a record with the same
  fields), the most specific first (`on Sub` before `on Base`, a class before `on T`); all of them when the type is
  unknown or none fits. `Ext(x).m()` and `Ext.staticMember` name the extension.
- **Closures and generic calls**: the parameters of a closure take the types of the function type it is given to
  (`xs.map((e) => e.name)`, `then((value) => …)`, `itemBuilder: (context, index) => …`), written on the parameter,
  behind a `typedef` or on the field of `this.x`. The type parameters of a method or a constructor are read from its
  arguments and from what its closures return (`xs.map((e) => e.shape).first`, `Box(a).value`), or written (`f<A>()`).
  A function or a method given by its name does the same (`xs.map(parse).first`).
  An `async` closure returns a `Future` of its value. A closure is also typed by the variable or field it is assigned
  to, the result of the function returning it, and the type arguments of the collection it is in.
- **Constructors**: `A()`, `new A()`, `const A()` → the unnamed constructor when the class writes one, else the class;
  Find Usages and Rename of the class still reach those calls.
- **Inheritance**: Go to Implementation lists the classes, mixins, enums and extension types naming a
  type in `extends` / `with` / `implements` / `on`, and for a member the ones overriding it there (`@override` is
  optional; a getter or a field for what is read, a setter or a non-final field for what is written). Ctrl/Cmd+Click
  on the name of an overriding member goes to the one of the nearest supertype, in the SDK and packages too
  (`build`, `toString`). Usages of a member include its overrides, and renaming either side renames the whole chain,
  a getter with its setter.
- **Named arguments**: `Text(style: …)`, `f(size: 1)`, `super(x: 1)`, `@Tag(label: 'x')` → the parameter, or the field
  of a `this.x` parameter.
- **Libraries**: `import` (relative, `package:`, `dart:`), `show` / `hide`, `as prefix`, `export` chains, `part` and
  `part of`; the string of a directive → the file. Names starting with `_` stay inside their library.
- **Dependencies**: read from `.dart_tool/package_config.json`, which `dart pub get` / `flutter pub get` writes (the
  nearest one above the file): the pub cache, path and workspace packages, and the SDK (`flutterRoot` there, else
  `DART_SDK`, else the `dart` of the `PATH`). Nothing is indexed: a library is opened when a name leads to it, and a
  file whose text lacks the name is not parsed. Without that file, the packages of the project are still found by the
  `name:` of their `pubspec.yaml`.
- **Rename / Usages**: a renamed class renames its constructors; a renamed field renames its `this.x` parameters and
  named arguments; a renamed file updates the directives naming it; a named record field is renamed in its type, its
  accesses (`r.n`), the literals given to that type and the labels of patterns; an extension by its name.
- **Localization**: a member of a localizations class (`AppLocalizations.of(context)!.helloWorld`, a class named
  `…Localizations` or `S`) → the message in the `.arb` files, one target per locale, instead of the generated getter.
  The key matches whatever its case and underscores (`Button_Cancel` for `buttonCancel`). The bundles are those of
  the package of the class, else of the project, narrowed to the ones named like the class (`app_en.arb` or a folder
  `app` for `AppLocalizations`). Without the generated code, a receiver named `l10n`, `…Localizations` or `S.of(…)` is
  enough. In an `.arb` file, `@key` → its message; renaming a message renames it in every locale, its `@key` and its
  getter in Dart (the generated code is to be generated again); Find Usages of a message lists the Dart code reading
  it.
- **`pubspec.yaml`** (and `pubspec_overrides.yaml`): `path:` of a dependency, the members of a `workspace:`, and under
  `flutter:` the `assets:` and the `asset:` of a font → the folder or file.
- **Limits**: no types for the parameters of a closure nothing gives a function type to (`final f = (x) => …`, a closure
  returned by a closure); record types are structural, so a field is followed from one written type (a `typedef` reaches
  every use), not across two types written alike, and `:n` in a pattern does not follow a rename; the placeholders of a
  message are not linked; Go to Implementation starts from a type's name, not from a constructor call; conditional
  imports take the default URI; the first resolve through a large library (Flutter's `material.dart`) takes a few
  seconds.

### Lua

Lua 5.1 to 5.4 and LuaJIT: `.lua`, `.rockspec`, `.luacheckrc`, `.luarc.lua`, and scripts with a `lua` or `luajit`
shebang.

- **Click**: lexical scopes (locals declared before the use, `local x = x`, `repeat … until`), parameters, loop
  variables, `local function` in its own body, `goto` labels, globals across files; `require("a.b")` → `a/b.lua` or
  `a/b/init.lua` under the project root, its `lua/`, `src/` and `lib/`, or a folder between the file and the root, with
  its `lua/`; `dofile` / `loadfile` → the file.
- **Table fields**: followed through locals, `require` + `return M`, `M.f = …` / `function M.f()` /
  `function M:f()`, `self` in methods, `setmetatable(t, M)` with `__index`, and function returns (`Dog.new()` →
  `d:bark()`). The first definition is the target. A local or a parameter of unknown value owns the fields assigned
  through it; `t["name"]` and `{ ["name"] = … }` are the field `name`; `_G.x` / `_ENV.x` are the global `x`;
  `local new = M.new` keeps the return type of `M.new`.
- **Annotations** (EmmyLua / LuaLS): `---@class Name[: Parent]`, `---@field`, `---@param`, `---@type`, `---@return`
  give types; a type name in an annotation leads to its class. Only the first class name of a union, array or generic.
- **Rename**: renamed module files update their `require` strings.
- **Limits**: the runtime library (`string`, `table`, `vim.*`…) has no source in the project and is left unresolved;
  fields added by other files and dynamic `__index` functions are not followed; rename and Find Usages start from a
  use, not from a `---@class` / `---@field` line. Lua 5.5 (`global`, `...t`) is not read.

### Shell

sh, bash and zsh: `.sh`, `.bash`, `.zsh`, `.ksh`, `.command`, and dotfiles such as `.bashrc`, `.zshrc` and `.envrc`. A
script without extension is recognised by its `#!` line: `ash`, `bash`, `dash`, `ksh`, `sh` or `zsh`, as a whole word.

**Scripts inside other files** are read as Shell too (colored, variables and functions navigable, syntax errors
reported): the `run: |` of a workflow, the shell form of `RUN` / `CMD` / `ENTRYPOINT` in a Dockerfile, the recipes of
a Makefile and of a justfile, the `run` of a mise task (`[tasks.x]` in `mise.toml`, any table of a `tasks.toml`),
the `scripts` of a `package.json` (needs the JSON plugin). There, the script a package manager runs points to its
entry, with rename and Find Usages: `yarn build`, `yarn run build`, `npm run build`, `npm test`, `pnpm build`,
`bun run build`, the names of `run-s` / `run-p` / `npm-run-all`. A name that is no script of the file is a binary.
What the host file writes into the script stays its own and the shell sees a plain word there: `${{ … }}` of GitHub
Actions, the `$(VAR)` a Makefile defines, a Dockerfile `ARG` / `ENV`, `{{name}}` of just and of mise. Each line is read
without what is not shell: the indentation of a YAML block, the tab and the `@` / `-` of a recipe. Left as plain
text: a step with another `shell:`, a just recipe with another `#!` interpreter, the exec form `["a", "b"]`, a
one-line `run:` of YAML.

- **Click**: functions, `$VAR` / `${VAR}` / `$(( VAR ))` / `$[ VAR ]` → assignment, `local`, `read`, `for`,
  `(( x = … ))`, `for ((i=0; …))`, `let x=…`, `mapfile` / `readarray NAME`, `printf -v NAME`, `${NAME:=default}`,
  later assignments → the first; `source` / `.` files and what they define (relative, `$(dirname "$0")/…`, `~/…`).
- **Highlighting**: heredocs (the `$NAME` / `${NAME}` of an unquoted one colored as variables), `$( )`, `${ }`,
  `$(( ))`.
- **Limits**: variables are resolved statically (first assignment of the script, `local` of the enclosing function,
  sourced scripts); environment variables and external commands are left unresolved. Most syntax errors inside `[[ … ]]`
  and `(( … ))` are not reported.

### fish

`.fish`, and scripts whose `#!` line names `fish`.

- **Click**: a command word → `function name`; `$x` → its first `set x` / `for x in` / `read x` / `function -a x`
  (later writes refer to the first); `source file` → the file (`~/…` included).
- **Scopes**: a variable written with `set -l`, a function argument or a `for` variable inside a function belongs to
  that function. Functions and global variables are looked up in the file, the files it sources, a file `name.fish`
  anywhere in the project (autoloading), then every fish file of the project.
- **Limits**: the blocks inside a function (`if`, `for`…) have no scope of their own; `source` paths built from
  variables are not followed; universal variables and the functions of `~/.config/fish` outside the project are
  unresolved.

### Rego

`.rego`, the policy language of Open Policy Agent.

- **Colors**: keywords, rule and function definitions, calls, `data` / `input`, strings, numbers, comments.
- **Click**: a name → the variable of its rule (`x := …`, `some x`, `every x`, arguments, `contains x`), else the
  import of that name, else the rule or function of that name in the package, in any file of it; `data.a.b.rule` and
  `alias.rule` → the rule in package `a.b`; a package segment → the `package` lines of that package.
- **Rename**: variables inside their rule; rules with their uses across the project (`alias.rule`, `data.a.b.rule`).
- **Limits**: statements are told apart by their first column, as `opa fmt` writes them; built-in functions, `input`
  and the JSON data documents have no target; fields of a rule's value (`rule.field`) and package prefixes without a
  `package` line of their own are not followed; no type checking.

## Markup

### Markdown

- **Highlighting**: code blocks are colored by the Lite language of their fence (` ```rust `, ` ```bash `, ` ```lua `…;
  any file extension or name works too: ` ```toml `, ` ```Dockerfile `).
- **Click**: links to files and folders (relative, `~/`, `/`, `.md` optional), images, `#anchors` (same or other
  document, `-1` duplicates, URL-encoded), `file#L10` / `#L10-L20` → that line, `[ref]` / `[text][ref]` → `[ref]: …`;
  a code span naming a file (`` `docs/setup.md` ``, `` `MdLexer.kt` `` when only one project file bears that name);
  `<img src>` and `<a href>` of inline HTML. A link text may wrap over the lines of a paragraph. Headers are `#` ones
  and setext ones (`Title` over `===` or `---`); a fence inside a block quote is a code block.
- **Rename**: headers (their anchors follow), linked files (links follow), link labels. Find Usages of a header finds
  the links to its anchor.
- **Preview**: Markdown files open as editor + preview (the editor toolbar switches to editor only or preview only),
  updated as you type. GitHub-flavoured Markdown (tables, task lists, strikethrough, autolinks) through JetBrains'
  intellij-markdown, which ships with the IDE; YAML front matter shown as a block; code blocks colored like the editor;
  light and dark themes follow the color scheme. Links: `#anchors` scroll the preview, project files open in the
  editor, `http:`, `https:` and `mailto:` links in the browser; a link of another scheme does nothing. Shown by Swing,
  without an embedded browser (JCEF can stay disabled).
- **Raw HTML** in the Markdown: kept to the tags and attributes that GitHub shows (`p align`, `img width`, `details`,
  tables, `br`…). Styles, scripts, forms, `<object>`, frames and `<base>` are dropped, and the preview loads images
  only from this machine: a file never makes the IDE fetch an address or create a Java component.
- **Zoom**: the buttons above the preview (zoom out, reset to 100%, zoom in), Ctrl/Cmd + mouse wheel over it, or
  Ctrl/Cmd `+` / `-` / `0` (reset); from 50% to 400%, text and diagrams together, kept for every preview and the next
  sessions.
- **Mermaid in the preview**: a ` ```mermaid ` block is drawn as a picture by the plugin itself (Java2D, no JavaScript
  engine): flowcharts (`graph` / `flowchart`), sequence, state, class and entity-relationship diagrams, pies. The layout
  is plain: nodes in ranks, straight links, labels next to the node they reach; subgraphs, styles and activations are
  ignored; diagrams are shown at 140% of the text scale, and a wide one scrolls sideways. Any other type (gantt, C4,
  mindmap…) stays a code block, as does a diagram too large to draw (more than 300 nodes or actors, 500 sequence steps
  or 100 slices, or an image over 16 million pixels). Diagrams stay in memory; no file is written.
- **Limits**: in the editor, indented code blocks are plain text, and a `---` line right under a paragraph line is a
  level-2 header, as on GitHub. In the
  preview: remote images are not downloaded and SVG images are not drawn (both become links), a local image shows as
  its text when it is not a regular file, is over 32 MB, or would bring the page over 64 million pixels with the
  diagrams, a line or a paragraph over 10 000 characters is cut with `…`, lists and quotes deeper than about 100 levels
  show at the last level, CSS is basic (Swing's HTML 3.2), no math, no scroll synchronization with the editor.

### HTML

HTML itself stays with IntelliJ's XML/HTML plugin. `<script>`, `<style>`, `style="…"` and `on…="…"` are colored and
navigable by Lite's JavaScript and CSS, when the official JavaScript/CSS plugins are disabled.

### Angular templates

`*.component.html` is HTML with the template syntax read as TypeScript (needs the XML/HTML plugin; the official
Angular plugin disabled): `{{ … }}`, `[input]="…"`, `(output)="…"`, `[(model)]="…"`, the headers of `@if` / `@else if` /
`@for` / `@switch` / `@case`, `@let`, the `when` of `@defer`. Pipes are understood, with their arguments.
An inline `template: \`…\`` of a `@Component` is read the same way, the rest of the string as HTML.

- Names → the members of the component class (the class of the same folder whose `templateUrl` names the file), with
  types: `item.name` → the property of the item's type. Rename and Find Usages of a member reach its templates.
- Template variables → where they are declared: the item and the `let` of a `@for`, `@let`, `; as alias`, `#ref`,
  `let-row`, `*matCellDef="let row"`.
- A pipe → its class (`@Pipe({ name: 'money' })`), for the pipes of the project; Find Usages of the class lists the
  templates using the pipe, and renaming the class leaves its name alone.
- A custom element (`<app-card>`) → the component whose `selector` names it, for the components of the project;
  `section[appCard]` asks for the attribute too. An attribute a directive's selector names (`appTip`, `*appIf`) → the
  directive.
- `[size]`, `size="…"`, `(closed)`, `[(value)]`, `bind-` / `on-` / `bindon-` → the input or output of the element's
  component or of its directives: `@Input()`, `@Output()`, `input()`, `input.required()`, `model()` (also the event
  `valueChange`), `output()`, an alias (`@Input('kind')`, `{ alias: 'kind' }`), a setter, an inherited member; the
  `inputs: ['size', 'shade: tint']` / `outputs: […]` of the decorator, and those a `hostDirectives` entry exposes
  (`{ directive: Tip, inputs: ['tipDelay: delay'] }`). Those strings follow a rename of the member.
- Rename / Usages: a renamed input or output renames its attributes (an alias stays as written); Find Usages of a
  component or a directive lists its elements and attributes. Renaming the class leaves the selector alone.
- Not covered: templates not named `*.component.html`, an inline template holding `${…}`, the microsyntax of
  `*directive` values, pipes, components and directives of libraries, selectors by class (`.x`); renaming the name
  of a pipe; an element name without a dash is only matched through its attributes.

### Handlebars and Mustache

`.hbs`, `.handlebars` (Handlebars); `.mustache` (Mustache).

- **Colors**: tags, comments (`{{! }}`, `{{!-- --}}`), block helpers, strings, numbers, `key=` arguments, `@index`; the
  text around the tags is colored as light HTML (tags, attributes, attribute values, comments).
- **Click**: `{{> name}}` and `{{#> name}}` → the `{{#*inline "name"}}` of the file, else the nearest project file named
  `name` or `_name` with a template extension (`shared/card` → `…/shared/card.hbs`); a name inside
  `{{#each xs as |x i|}} … {{/each}}` → its block parameter, the innermost block first.
- **Rename**: block parameters, inline partials, and a partial file (`name` or `_name`) with the tags naming it.
- `\{{x}}` and the content of `{{{{raw}}}} … {{{{/raw}}}}` are text; `[bar baz]` is one path segment.
- **Limits**: partials registered under another name than their file, dynamic partials (`{{> (lookup …)}}`), helpers
  (they are JavaScript) and data paths (`user.name`) are not followed; Mustache's `{{=<% %>=}}` delimiter change is not
  read; no HTML navigation or embedded CSS/JavaScript.

### Jinja2

`.j2`, `.jinja`, `.jinja2`.

- **Delimiters**: the default ones (`{% %}`, `{{ }}`, `{# #}`), or `<% %>`, `<< >>`, `<# #>` when the file uses them
  (the set chosen where `{{ }}` belongs to the generated text, as in GitHub Actions workflows). `${{ … }}` is never read
  as Jinja.
- **Colors**: tags, statements, strings, numbers, filters; the text around the tags is colored as the format the
  template generates, from the name under the template extension (`release.yml.j2` is YAML).
- **Click**: a name → its first `set`, its loop variable (`for x in`), its macro parameter or its `macro`; a name
  brought by `from "x" import name` → the macro in that file; `include`, `import`, `from`, `extends` → the template,
  beside the file or the nearest one whose path ends like the name. Loop variables and parameters belong to their block,
  a `set` inside a macro to that macro.
- **Click, in other places**: a block name (`block x`, `endblock x`) → the same block of the nearest template it
  `extends`; `m.name` after `import "m.j2" as m` → the macro or `set` of that file; `with a = 1` variables and
  `call(item)` parameters, up to `endwith` / `endcall`. The content of `raw … endraw` is text. A tag ends outside its
  strings and balanced brackets.
- **Rename**: variables, parameters, macros (with their imports).
- **Limits**: names given by the rendering code (the context, globals, custom filters) have no target; the attributes of
  a variable (`img.input`) and `namespace` fields are not followed; a string of more than 4 096 characters that holds a
  tag delimiter ends the tag early.

## Diagrams

Colors, click and rename. `.d2`, `.mermaid` and `.mmd` files have no rendered preview of their own; Mermaid blocks of
a Markdown file are drawn in the [Markdown preview](#markdown).

### D2

`.d2`. C4 models written in D2 are plain D2 files.

- **Colors**: reserved keywords (the list of `d2ast/keywords.go`), shapes, connections, strings and block strings,
  imports, `${substitutions}`, comments.
- **Click**: a shape → where it is first named, each level of `a.b.c` on its own, `_` going up a container;
  `class: x` and `class: [x; y]` → the class of that name in a `classes` block; `${x}` → the variable of a `vars`
  block; `...@common/c4` and `@file` → the file (`.d2` optional). Classes, variables and shapes are shared with the
  imported files, followed through their own imports.
- **Rename**: shapes, classes and variables, with their uses in the importing files; an imported file, with its imports.
- **Limits**: globs (`*`, `**`) and filters (`&`) name nothing; a shape first named in two files has two targets;
  `layers`, `scenarios` and `steps` are read as containers.

### Mermaid

`.mermaid`, `.mmd`, and the ` ```mermaid ` blocks of Markdown files.

- **Colors**: diagram types, keywords, arrows, strings and edge labels, directives, comments, for every diagram type.
- **Click**: in flowcharts (`flowchart`, `graph`), sequence, state, class and entity-relationship diagrams, an
  identifier → where it first appears (its `participant`, `state` or `class` line when there is one, else its first
  use); `:::name` and `class A,B name` → the `classDef`.
- **Rename**: identifiers and `classDef` names, inside the file.
- **Limits**: the other diagram types (gantt, pie, journey, mindmap, git graph, C4…) are colored only, since their
  lines are text; the text of a flowchart link written `A -- text --> B` is read as names.

## Interfaces

### Protocol Buffers

`.proto` (proto2, proto3, editions), with structural highlighting: messages, enums, fields, services, options.

- **Click**: protoc's rules: names are package-qualified (`acme.common.Id`, `common.Id` from a sibling package, absolute
  `.acme.common.Id`), searched from the innermost scope outwards (nested `Outer.Inner`), across the files reached
  through `import` / `import public`. Covers fields, `map<K, V>`, `rpc` request/response, `extend` and custom option
  `(acme.secret)` names, package segments; `import "x.proto"` → file (folders up to the open one).
- **Dependencies**: Google's well-known types (`google/protobuf/*.proto`) are bundled.

### Bruno

`.bru`.

- **Colors**: blocks (`meta`, `get`, `headers`, `vars:pre-request`…), keys, `{{variables}}`, strings, numbers.
- **Click**: `{{name}}` → the variable of that name in a `vars` block, a `vars:secret` list or a
  `bru.setVar("name", …)`: the request itself, the `folder.bru` and `collection.bru` above it, then every file of the
  collection's `environments` folder (several environments: several targets). The collection must be in the folder that
  is open in the IDE.
- **Rename**: a variable with its uses across the collection; the same variable declared in another environment is not
  renamed with it.
- Also: `bru.setVar`, `bru.setEnvVar`, `bru.setGlobalEnvVar` and `bru.setCollectionVar` declare; `@name` in a `vars`
  block is the local variable `name`; quoted keys (`"api.key": v`); `{{process.env.NAME}}` → `NAME=` in the `.env` of
  the collection.
- **Limits**: variables kept by the application (global, secrets typed in the UI) have no target;
  the scripts and the JSON bodies are colored lightly, not resolved.

### OpenAPI, AsyncAPI, JSON Schema

OpenAPI v1 (Swagger 1.2), v2 (Swagger 2.0) and v3.x, in YAML and JSON files: everything that uses `$ref`.

- **Click**: `$ref: '#/components/schemas/Pet'` → the key (JSON pointers, `~1` escapes: `#/paths/~1pets/get`);
  `common.yaml#/Error`, `point.json#/Point` → the key in that file; `./pet.yaml` → the file; discriminator `mapping`
  values, `operationRef`; `$ref: Pet` (Swagger 2.0 shorthand); Swagger 1.2 `"$ref": "Pet"` / `"type": "Pet"` →
  `models.Pet`.
- **Rename / Usages**: renaming a key updates the `$ref`s of every file, YAML and JSON.
- JSON files stay with IntelliJ's JSON plugin; Lite adds the `$ref` navigation to them.

## Specifications

### Gherkin

`.feature`, with English and French keywords.

- **Colors**: keywords, tags, comments, strings, doc strings, `<placeholders>`, table cells.
- **Click**: any word of a step → the pattern of its definition in the code, read as a Cucumber expression (`{int}`,
  `{string}`, `{word}`, `cucumber(s)`), a `parse` format (`{count:d}`) or a regular expression. Definitions are looked
  for in the project files naming their library: Cucumber for Rust (`#[given(expr = "…")]`, `regex = r"…"`), JVM
  (`@Given("…")`, `Given("…") { }`), JavaScript and TypeScript (`Given('…', fn)`, `Given(/…/, fn)`), Go (godog),
  .NET (Reqnroll, SpecFlow), and Python (behave, pytest-bdd); also the French annotations of Cucumber-JVM (`@Soit`,
  `@Alors`, `@Etantdonnéque`) and `defineStep(…)`. Alternatives (`cat/dog`, `\/` for a slash) are read. `<name>` in a
  scenario outline (step, doc string or step table) → its `Examples` column; a step with placeholders is matched with
  the values of the first example row. Keywords are the complete `en` and `fr` lists of Cucumber's
  `gherkin-languages.json`.
- **Rename**: an `Examples` column with its `<placeholders>`, inside its scenario.
- **Limits**: nothing from the code back to the steps (no Find Usages of a definition); custom parameter types of
  Cucumber expressions are not read; other languages than English and French are not colored.

### JFlex

`.flex`, `.jflex`: the lexer specifications of Grammar-Kit and JFlex.

- **Colors**: directives (`%state`, `%%`), macro definitions and uses, state lists, strings, character classes, the
  Java keywords of the actions, comments.
- **Click**: `{MACRO}` → `MACRO = …`; a state in `<A, B>`, in `yybegin(A)` or anywhere in the Java code → its `%state`
  or `%xstate` line. A macro and a state may share a name.
- **Rename**: macros and states, inside the file.
- Java char literals (`'"'`) are strings; `{MACRO}` inside a character class and `{ MACRO }` with spaces are macro
  uses; a character class may nest one level.
- **Limits**: the Java code is colored, not resolved (token types, methods); `YYINITIAL` is built in, so it has no
  target.

### Grammar-Kit BNF

`.bnf`: the parser grammars of Grammar-Kit.

- **Colors**: rule names where they are defined, modifiers (`private`, `external`, `meta`, `left`, `inner`, `upper`,
  `fake`), `::=`, attribute keys and token names (`pin`, `recoverWhile`, `LBRACE`), `<<` `>>`, strings, numbers,
  comments.
- **Click**: a rule → its `Name ::=` line, also inside `<<meta_rule Arg>>` and in a quoted attribute value
  (`recoverWhile="Item_recover"`, `extends(".*Expr")="Expr"`); a token name → its line in `tokens=[…]`; a quoted token
  text (`'{'`, `'class'`) → the token that spells it.
- **Rename**: rules and tokens, inside the file (quoted uses included).
- **Limits**: the generated Java (`parserClass`, `psiImplUtilClass`, methods) and external rules (`<<parseX>>`) have no
  target; tokens that only appear as quoted texts in the rules, without a line in `tokens=[…]`, name nothing; `regexp:`
  values are colored as strings.

## Build and tasks

### Makefile

`Makefile`, `GNUmakefile`, `.mk`, `.mak`.

- **Click**: `$(VAR)`, `${VAR}`, `$(VAR:.c=.o)`, `$(call fn,…)`, `$(value VAR)`, `ifdef VAR`, `export A B` →
  assignment (also target-specific: `test: DEBUG := 1`) or `define`; prerequisites and `.PHONY` names (continued
  with `\` too) → their rule, else the source file (`main.o: src/main.c`); `include` → file. Space-indented
  assignments, includes and rules (inside `ifeq`) count; tab-indented lines are recipes. A target holding a variable
  (`$(BUILD_DIR)/app`) is linked by its full text.
- **Limits**: a target that is only a variable (`$(BIN):`) is not linked as a target.
- Names are shared with the included makefiles and with the makefiles that include this one. `$$VAR` (shell) is left
  alone.

### just

`justfile`, `.justfile`, `*.just`.

- **Click**: dependencies (`build`, `(build "x")`, after `&&`) and `alias` → recipe; `{{name}}`, `$name`, parameter
  defaults and dependency arguments → the recipe's parameter, else the variable; `import 'x.just'` → file (its names are
  shared); `mod name` → `name.just` / `name/mod.just`; `foo` of `foo::recipe` → the `mod foo` line (the recipe part is
  not followed into the module). Expressions may run over several lines while a bracket is open.
- **Rename**: a renamed file updates the `import` and the `mod name` that name it, not the `foo` of `foo::recipe`.

## Configuration and data formats

Click, rename and Find Usages only where names point to each other.

| Format | Files | Click |
|---|---|---|
| YAML | `.yaml`, `.yml` | `*alias` → `&anchor`; `pubspec.yaml` paths (see [Dart](#dart)); [`$ref`](#openapi-asyncapi-json-schema); [GitHub Actions](#github-actions) names; [Serverless and CloudFormation](#serverless-and-cloudformation) references. The body of a block scalar is plain text, except the one of `run: \|`, which is [Shell](#shell); anchors, aliases, quotes, numbers and constants only count at the start of a value |
| HOCON | `.hocon`, `.conf` | each segment of `${a.b.c}` → the key of that level (nested blocks, dotted keys): the file, its includes, then every HOCON file of the project; `include "x"`, `include classpath("x")` → file (`.conf` optional); `a."b.c"` is a two-level path |
| Dotenv | `.env`, `.env.*` | `${VAR}` / `$VAR` → `VAR=` (keys may hold `-`; ` # comment` after a value) |
| Properties | `.properties` | `${key}`, `${key:default}` → `key=` in the file or a `.properties` file beside it; `=`, `:` or blank separators, `#`/`!` comments, values continued by a trailing `\` |
| Dockerfile | `Dockerfile`, `Dockerfile.*`, `*.dockerfile`, `Containerfile`, `*.containerfile` | `$VAR` → `ARG`/`ENV`, `COPY --from=build` / `FROM build` → `FROM … AS build` |
| HCL: Terraform, Terragrunt | `.tf`, `.tfvars`, `.hcl` | see [Terraform and Terragrunt](#terraform-and-terragrunt) |
| CSS, SCSS, Sass | `.css`, `.scss`, `.sass` (indented syntax) | `var(--x)` → `--x:` (any stylesheet of the project), `$x`, `@include`/`+mixin` → `@mixin`/`=mixin`, a call → its `@function`, `@import`/`@use`/`url()` → file (partials `_x.scss`/`_x.sass`; a renamed file keeps the form of its paths: `@use "x"` has no `_` and no extension) |
| CODEOWNERS | `CODEOWNERS` | literal patterns (`/deploy/`, `src/main.rs`) → the file or folder, from the repository root (the file may sit in `.github/`, `.gitlab/` or `docs/`) |
| Ignore files | `.gitignore`, `.dockerignore`, `.npmignore`, `.helmignore`, `.prettierignore`, `.gitattributes`… | literal patterns (`/build/`, `config.local.json`) → the file or folder |
| TOML | `.toml`, `Cargo.lock`, `uv.lock`, `poetry.lock`, `Pipfile` | see [Cargo.toml and version catalogs](#cargotoml-and-version-catalogs); the `run` of a mise task is [Shell](#shell); any other TOML file: — |
| INI and relatives | `.ini`, `.cfg`, `.editorconfig`, `.gitconfig`, systemd units, `.desktop` | — |
| KDL | `.kdl` | — |
| JSON5 | `.json5` | — |
| ARB (Flutter messages) | `.arb` | `@key` → its message; rename in every locale; see [Dart](#dart) |
| SQL | `.sql` | — (would need the database schema) |
| CSV, TSV | `.csv`, `.tsv` | see [CSV and TSV](#csv-and-tsv) |
| Log | `.log`, `*.log.*` | see [Log files](#log-files) |

### Cargo.toml and version catalogs

- **`Cargo.toml`**: a dependency written `x = { workspace = true }`, `x.workspace = true` or `[dependencies.x]` with
  `workspace = true` → `x` under `[workspace.dependencies]` of the workspace root (the nearest `Cargo.toml` above with a
  `[workspace]` table); `version.workspace = true` under `[package]` → the key of `[workspace.package]`. In
  `[features]`, `"a"` → the feature, else the optional dependency; `"dep:a"`, `"a/f"` and `"a?/f"` → the dependency `a`.
  `path = "…"` (dependencies, `[lib]`, `[[bin]]`), `build`, `readme`, `license-file` and the literal `members` of a
  workspace → the file or folder.
- **Version catalog** (`*.versions.toml`): `version.ref = "x"` and `version = { ref = "x" }` → `x` under `[versions]`;
  the items of a `[bundles]` list → the library. From a build script, see [Kotlin](#kotlin).
- **Rename / Usages**: a renamed workspace dependency, feature or version renames its uses, in the crates of the
  workspace too.
- **Limits**: features of another crate (`features = ["derive"]`, the `f` of `"a/f"`), glob members (`crates/*`),
  `[patch]` and `[lints]` tables, a catalog declared in `settings.gradle(.kts)` under another name or path.

### CSV and TSV

`.csv`, `.tsv`. The delimiter is guessed.

- **Colors**: one color for each column.
- **Table preview**: the file opens as editor + table, updated as you type. The first line names the columns, and a
  click on a header sorts. Quoted cells are unquoted.
- **Limits**: the table is read-only. It shows the first 20 000 lines and 1 000 columns, and fewer lines past 2 million
  cells.

### GitHub Actions

Workflows and composite actions: any YAML file with a top-level `jobs:` or `runs:`.

- **Click**, inside `${{ … }}` and in `if:` conditions (with or without the braces):
  `needs.job` and `jobs.job` → the job, `….outputs.name` → the output of that job; `steps.id` → the step with that
  `id:`, `….outputs.name` → the `name=… >> $GITHUB_OUTPUT` of its script; `inputs.name` and
  `github.event.inputs.name` → the `workflow_call` / `workflow_dispatch` input (or the input of an action);
  `env.NAME` → the `env:` of the step, then of the job, then of the workflow; `matrix.key` → the matrix of the job;
  `secrets.name` → the `workflow_call` secret.
- `needs: a`, `needs: [a, b]` and its list form → the jobs.
- **Local workflows and actions**: `uses: ./.github/workflows/_x.yml` → the file, `uses: ./.github/actions/x` → its
  `action.yml`. The keys under `with:` and `secrets:` of such a job or step lead to the inputs and secrets that file
  declares, and `needs.job.outputs.name` to the outputs of the workflow the job calls.
- **Scripts**: the body of a `run: |` is [Shell](#shell), unless its step has another `shell:`; a `${{ … }}` in it
  counts as a plain word, as GitHub replaces it before the shell runs.
- **Rename / Usages**: a renamed job, step id, input, output or `env` key renames its uses; a renamed workflow file
  renames its `uses:`.
- **Limits**: what the repository does not hold stays unresolved: repository secrets and variables (`secrets.X`,
  `vars.X`), outputs and inputs of remote actions and workflows (`owner/repo/…@v1`), `github.*` and `runner.*`.
  `needs['job']` and `fromJSON(…)` paths are not read. Expressions are not colored, except the names in a `run:` script.

### IntelliJ plugin descriptors

An XML file whose root is `<idea-plugin>` (`plugin.xml` and the files it includes), with the XML and HTML plugin.

- **Click**: a class written in full (`implementationClass="me.x.Foo"`, `serviceImplementation`, `class`, `topic`…)
  → its declaration among the project's sources, in any language: the files holding the name (word index) whose
  `package` matches and which declare it (`class`, `object`, `interface`…), several classes per file included;
  `me.x.Outer$Inner` → the nested class. `xi:include href="/META-INF/lite-rust.xml"` and `depends config-file="…"`
  → the descriptor, by path from the file or among the project's `META-INF` folders.
- **Rename / Usages**: Find Usages of a class lists the descriptors naming it; renaming it rewrites the last name only.
- **Limits**: platform and library classes have no target (only the project's sources are read); no link outside a
  descriptor. The Java plugin links a full name to a Java class in any XML file itself; Lite adds Kotlin and the rest.

### Log files

`.log`, `*.log.*`. Disable Ideolog, so that Lite reads `.log`.

- **Colors**: each line takes the color of the first level it names (`ERROR`, `level=warn`, `"level":"info"`, `[debug]`,
  `error:`), from the console colors of the IDE. The lines of a stack trace keep the level of their event.
- **Click**: JVM frames (`at com.foo.Bar.run(Bar.kt:42)`, the package choosing among files of that name), Python frames
  (`File "app.py", line 3`), and any `path:line`, `path:line:col` or `path(line,col)` (Rust, Node, compilers) → that
  line. A path is tried as written, from the folders above the log up to the open one, then against the files of the
  project of that name: a log written on another machine still leads home.
- **Limits**: no filters, no folding of events, no custom formats.

### Serverless and CloudFormation

In any YAML file that uses their forms.

- **Serverless variables**: each segment of `${self:a.b.c}` → the key of that level in the service file. The path is
  followed through a value written `${file(…)}`, through a list of included files (`functions.0.hello`), and through a
  path holding a variable (`env.${self:custom.stage}.yml` stands for every `env.*.yml`, one target per file).
  `${file(./x.yml)}` → the file, `${file(./x.yml):a.b}` → its keys; `${param:x}` → the parameter of each stage.
- **The service file** of an included file is the `serverless.yml` above it, or in a folder beside one of its parents
  (`middleware/serverless.yml` including `deploy/serverless/…`): `self:` is read there. The search stops at the folder
  that is open in the IDE.
- **CloudFormation**: `!Ref X` and `Ref: X` → the resource or the parameter; `!GetAtt X.Arn`, `Fn::GetAtt`,
  `DependsOn` → the resource; `${X}` and `${X.Attr}` in a `!Sub` → the resource or the parameter; `Condition: X` and
  `!If [X, …]` → the condition; `!FindInMap [X, …]` → the mapping. Looked up in the file, in the service and in the
  files the service includes, under `Resources:` at the top or under `resources:`.
- **Resources Serverless makes itself**: `HelloLambdaFunction` and `HelloLogGroup` → the function `hello`,
  `XLambdaLayer` → the layer `x`.
- **Rename / Usages**: a renamed key, resource or condition renames its references.
- **Limits**: what the files do not hold stays unresolved: `${opt:…}`, `${env:…}`, `${ssm:…}`, `${cf:…}`, a `${param:…}`
  given on the command line, resources made by plugins, `AWS::` pseudo parameters. JSON templates are not read.

### Terraform and Terragrunt

A Terraform module is a folder: its `.tf`/`.tfvars` files share their names. A Terragrunt `.hcl` file stands alone.

- **Click, inside a module**: `var.`, `local.`, `module.`, `data.t.n`, `t.n` (resources), `dependency.`, `include.` →
  their block or `locals` key; `.tfvars` keys → `variable`; `local.x.a.b` → the key of the object the local holds,
  `var.x.a` → the key in the variable's `type = object({…})`, else in its `default`; the variables of `[for s in …]` /
  `{for k, v in …}` and the iterator of a `dynamic` block; `provider = aws.west` and `providers = { aws = aws.west }` →
  `alias = "west"` of `provider "aws"`; `ephemeral.t.n`.
- **Click, across modules**: `module.x.out` → the `output` of the module's folder; the arguments of a `module` block →
  the `variable` they set; the keys of Terragrunt `inputs = { … }` → the variables of the stack named by
  `terraform { source }` (of the file, or of a file it includes); `dependency.x.outputs.out` → the output of the stack
  that unit deploys; `include.x.locals.y` → the local of the included file.
- **Paths**: `source`, `config_path`, `path`, `file("…")` → the folder or file. `${get_terragrunt_dir()}`,
  `${get_parent_terragrunt_dir()}`, `${get_repo_root()}`, `${path_relative_from_include()}` and `${path.module}` are
  replaced by what they return, the `//` of a source is ignored, `find_in_parent_folders("x")` walks up from the parent.
- **Dependencies**: a `module` with a git or registry `source` is found through `.terraform/modules/modules.json`, which
  `terraform init` writes (in the module folder or a parent). Not initialised means not reachable.
- **Rename / Usages**: a variable or an output is renamed with what names it from outside (`module` blocks, `inputs`,
  `.tfvars`, `module.x.out`, `dependency.x.outputs.out`). The Terraform state is not: a renamed resource still needs a
  `moved` block.
- **Limits**: providers ship no source, so a resource type and its attributes lead nowhere; attributes of a computed
  value (`yamldecode(…)`, `merge(…)`), index steps (`var.list[0].name`) and `%{ for }` directives are not followed;
  `inputs` built with
  `merge(…)`, `.terragrunt-cache` and `read_terragrunt_config` results are not followed.
