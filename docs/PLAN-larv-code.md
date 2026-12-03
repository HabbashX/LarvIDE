# Larv Code — Implementation Plan

Status: implemented — device smoke test pending
Owner: Abd Allah Al Habbash (Habbash)

## Non-negotiables

- Android package id stays `com.larv.ide` so existing installs update in place.
- No bundled runtimes. Everything is installed on demand into the Termux prefix.
- One background install at a time (`PackageInstallManager`); installs survive dialog dismissal.
- LSP is opt-in, disabled by default, and never enabled by installing a package.
- Performance first: bounded work, no always-on indexers, one heavy LSP at a time.
- Build + unit tests after every phase; one git commit per phase.

## Phase 1 — Remove the Languages & Runtime section

Goal: there is no separate "Languages & Runtimes" / "Language toolchains" surface.
Languages and toolchains live only inside **Packages** and **New Project**.

- [x] Remove `menu_languages` from `res/menu/menu_settings.xml`.
- [x] Remove the `menu_languages` branch from `MainMenuController`.
- [x] Delete `ui/dialog/LanguagesDialog.java`.
- [x] Delete `ui/dialog/LanguagePackagesDialog.java`.
- [x] Remove the "Language toolchains" button from `PackageBrowserDialog`.
- [x] Repoint stale text that says "Languages & Runtimes/Toolchains" to
      "Settings → Linux Environment" or "Packages".
- [x] Simplify `SetupWizardActivity`: remove the language-picking and
      toolchain-install steps, keep the mandatory Linux runtime step.
- [x] Keep the **Language Servers** page in Settings (that is LSP, not the
      removed language-toolchain section).

Acceptance: no reachable screen titled "Languages & Runtimes" or
"Language toolchains"; stale references gone; build passes.

## Phase 2 — Real package catalog inside Packages

Goal: the Packages sheet is the single place to install languages, databases,
and build tools.

- [x] Add `infrastructure/packages/PackageCatalog.java` (pure Java, unit-testable):
      - `Category`: LANGUAGES, DATABASES, BUILD_TOOLS, TOOLS.
      - `Entry`: id, display name, Termux packages, optional post-install
        command, verify binary, description, category.
      - Entries validated against the live Termux index at load time; missing
        ones are shown disabled with "not in repository".
- [x] Catalog coverage (verified against the live index):
      - Languages: Java 17/21, Kotlin, C/C++, Python, Node/JS/TS, Go, Rust,
        PHP, Ruby, Perl, Lua 5.4, Swift, Dart, Scala, Groovy, Elixir, Haskell,
        Zig, Nim.
      - Databases: PostgreSQL 18, MariaDB, SQLite, Redis.
      - Build tools: Gradle, Maven, Ant, Bazel, CMake, Make, Ninja, npm, yarn,
        pnpm, Composer, uv, git.
      - Tools: curl, wget, openssh, jq, ripgrep, unzip, zip.
- [x] Rewrite `PackageBrowserDialog`: search box + category chips + installed
      badge + install button. Installs enqueue through `PackageInstallManager`.
- [x] Show "Installing…" state while a package is in the Downloads queue.

Acceptance: more languages + SQL/Postgres + build tools are installable from
Packages; unavailable package names are never offered as installable.

## Phase 3 — SQL and PostgreSQL support

- [x] Add `SQL` language to `SetupConfig` with `main.sql` scaffold.
- [x] SQL project template and editor syntax support.
- [x] Add a `DatabaseConnection` model (engine, host, port, user, database,
      password) stored locally; password stored per-project, never logged.
- [x] Add a "Database" action in the menu:
      - SQLite → open `sqlite3` on a selected `.db` file.
      - PostgreSQL → open `psql` with the saved connection in the terminal.
- [x] Running a `.sql` file opens the correct console (psql/sqlite3) and shows a
      clear message if the client package is missing.
- [x] No in-app JDBC engine in this phase (keeps the APK small); the real
      `psql`/`sqlite3` binaries do the work.

Acceptance: `.sql` files can be created, edited, and executed through
`psql`/`sqlite3`; missing clients report the exact package to install.

## Phase 4 — New Project: language + build tool + installed state

- [x] Add `BuildTool` model: id, title, install packages, verify binary,
      generated files, per-language applicability.
- [x] Defaults:
      - Java → Gradle / Maven / plain javac
      - Kotlin → Gradle
      - C/C++ → CMake / Make / plain clang
      - Python → plain python / uv
      - Node/TS → npm / yarn / pnpm
      - Go → Go modules
      - Rust → Cargo
      - PHP → Composer
      - Ruby → Bundler
      - C# → dotnet
      - Dart → pub
      - SQL → psql / sqlite3
- [x] `ProjectCreatorActivity`: language list, build-tool list filtered by
      language, and a status line that says **Installed / Not installed** for
      the selected build tool with an inline Install button.
- [x] `ProjectManager.createProject(name, language, buildTool)` scaffolds the
      entry file **and** the build file (`build.gradle`, `pom.xml`,
      `CMakeLists.txt`, `package.json`, `Cargo.toml`, `pubspec.yaml`, ...).
- [x] Never block project creation on a missing build tool; warn and let the
      user create the sources now, install later.

Acceptance: creating a project for any language shows the build tool and its
installed state before creation, and writes the matching build file.

## Phase 5 — Author, purpose, and support

- [x] Rewrite the About pane:
      - Name: Abd Allah Al Habbash (Habbash)
      - Software engineer from Gaza, University of Palestine
      - Real purpose: a real, offline-first IDE for students who cannot afford
        a laptop, so they can complete university assignments on a phone.
      - Why it exists and who it is for.
      - Contact: +972 56 716 2449, habbashx1@gmail.com
      - PayPal wallet: 0567162449
      - "Support Larv Code" copy explaining donations fund development.
- [x] Fix "PalPay" → "PayPal" and make the wallet, email, and phone tappable.
- [x] Keep attribution and licence text accurate.

Acceptance: About shows the real bio, purpose, contacts, and donation info.

## Phase 6 — LSP navigation for every supported language

Goal: go-to-definition, find references, rename, hover, and document symbols
work where a server is available; unavailable servers fail gracefully.

- [x] Replace the fixed 4-language LSP arrays with an `LspProvider` matrix:
      - id, language id(s), server command, install strategy
        (dpkg / npm / pip / go install / manual), verify binary, RAM class.
- [x] Providers:
      - Java: jdtls (manual, documented)
      - Python: pylsp (pip), Pyright (npm) alternative
      - C/C++: clangd (bundled with clang)
      - JS/TS: typescript-language-server (npm)
      - Go: gopls (go install)
      - Rust: rust-analyzer (manual/rustup)
      - PHP: intelephense (npm)
      - Ruby: solargraph (gem)
      - Lua: lua-language-server (dpkg)
      - Swift: sourcekit-lsp (dpkg)
      - Bash: bash-language-server (npm)
      - JSON/HTML/CSS/YAML: vscode-langservers-extracted (npm)
      - SQL: sql-language-server (npm) when available
      - CMake: neocmakelsp (dpkg), ASM: asm-lsp (dpkg), JQ: jq-lsp (dpkg)
- [x] Implement client methods: `definition`, `references`, `rename`,
      `hover`, `documentSymbol`, `prepareRename`.
- [x] Extend `EditorBridge` + `editor.html` to request and apply:
      - jump to definition / reference (open file + reveal line)
      - rename symbol with a dialog
      - hover popup
      - outline / go-to-symbol
- [x] Settings → Language Servers becomes a generated matrix with per-language
      enable + install state; still disabled by default.
- [x] Heavy servers (Java/Kotlin/C#) warn before enable; only one at a time on
      low-RAM devices.

Acceptance: navigation works end-to-end for Python, C/C++, and TypeScript
without downloads beyond the documented packages; Java shows a clear manual
install path; every language has a defined, honest state.

## Phase 7 — Verify, document, commit, push

- [x] Unit tests for `PackageCatalog`, `BuildTool`, `SetupConfig`,
      `DatabaseConnection` and `SqlCommands`.
- [x] `gradlew.bat --no-daemon :app:testDebugUnitTest :app:assembleDebug`.
- [ ] Smoke-check on device when adb is available (blocked: device offline).
- [x] Commit per phase and push.
- [x] Update README/docs for the new name, packaging model, and support info.

## Risks / decisions

- **Package names change.** The catalog is validated against the live index;
  never assume a compile-time package name is installable.
- **jdtls is not packaged by Termux.** Do not pretend it is; offer a manual
  path and keep Java runtime separate from the LSP.
- **PostgreSQL is a server.** Installing it is allowed, but the default flow is
  client + connection profile; do not auto-start a server on boot.
- **2 GB devices.** One LSP at a time, no background indexing, bounded logs.
- **Storage path.** Keep `/sdcard/LarvIDE/projects` for now so existing
  projects keep working; a rename can be a separate migration phase.
