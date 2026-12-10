---
# Updates the tools of mise.toml, the Gradle wrapper, the Gradle plugins and libraries, and the IntelliJ IDEA of
# platformVersion each Monday with Claude (Sonnet, low effort): one version at a time, then the known vulnerabilities.
# One pull request (branch deps/github-agentic-workflow). The agent can only read: a separate job writes the pull
# request, after a check for threats.
# Compile with `gh aw compile dependencies-github-agentic-workflow` (doc/development.md).
checkout:
  # The branch of the open pull request, to add commits to it.
  fetch: ["*"]
  fetch-depth: 0
engine:
  # Claude Code's own flag: the schema has no effort key.
  args: ["--effort", "low"]
  id: claude
  model: claude-sonnet-5-5
max-turns: 120
network:
  allowed:
    # osv-scanner: the package data.
    - api.deps.dev
    # The releases of the mise tools (mise latest).
    - api.github.com
    # osv-scanner: the advisories.
    - api.osv.dev
    # The IntelliJ IDEA of platformVersion, its test framework and bundled modules (the defaultRepositories of
    # intellijPlatform), and the list of its releases; the rest of JetBrains' hosts is in `kotlin`.
    - cache-redirector.jetbrains.com
    - data.services.jetbrains.com
    - defaults
    - download-cdn.jetbrains.com
    # The downloads of the mise tools.
    - github
    # Gradle, its plugins and Maven Central.
    - java
    - kotlin
    - plugins.jetbrains.com
    # The Gradle distribution: services.gradle.org redirects to a GitHub release.
    - release-assets.githubusercontent.com
    - www.jetbrains.com
on:
  # Each Monday: gh aw spreads the time between repositories.
  schedule: weekly on monday
  workflow_dispatch:
permissions:
  contents: read
  pull-requests: read
safe-outputs:
  create-pull-request:
    # The docs and the design are not the subject of a dependency update: git leaves them out of the patch.
    excluded-files: ["design/**", "doc/**"]
    if-no-changes: ignore
    preserve-branch-name: true
    # The build files (the versions of the Gradle plugins and libraries, platformVersion) are the subject of the pull
    # request. The other protected files (.github/, CLAUDE.md, README.md) stay blocked.
    protected-files:
      exclude: [build.gradle.kts, gradle.properties]
      policy: blocked
    # The branch of a closed pull request is made again from main.
    recreate-ref: true
    title-prefix: "build(deps): "
  push-to-pull-request-branch:
    excluded-files: ["design/**", "doc/**"]
    if-no-changes: ignore
    protected-files:
      exclude: [build.gradle.kts, gradle.properties]
      policy: blocked
    required-title-prefix: "build(deps): "
    # The merge of main into the branch is a merge commit.
    signed-commits: false
    target: "*"
  update-pull-request:
    # A new run adds its updates to the end of the body.
    operation: append
    required-title-prefix: "build(deps): "
    target: "*"
    title: false
sandbox:
  agent:
    # Gradle writes its distributions and caches there: the sandbox gives a read-only home.
    # The home of a GitHub-hosted runner.
    mounts:
      - /home/runner/.gradle:/home/runner/.gradle:rw
steps:
  # A bind mount needs its folder: Docker creates a missing one for root only.
  - name: Gradle home
    run: mkdir --parents /home/runner/.gradle
  # mise lock reads the tasks of Hardening (tools/hardening): without them, mise.lock loses ktlint and yq.
  - name: Hardening
    run: git submodule update --depth=1 --init
  - uses: jdx/mise-action@7e2b3c3d1450331892809a84e22e30e3f52c1e92 # v5.5.0
    env:
      # Install only the files of mise.lock, with their checksums (rule mise-lock of Hardening).
      MISE_LOCKED: "1"
timeout-minutes: 180
tools:
  # Claude Code's syntax; gh-aw adds the git commands that a pull request needs.
  bash:
    - "./gradlew:*"
    - "curl --fail --location --show-error --silent https://data.services.jetbrains.com/:*"
    - "curl --fail --location --show-error --silent https://plugins.gradle.org/m2/:*"
    - "curl --fail --location --show-error --silent https://repo.maven.apache.org/maven2/:*"
    - "curl --fail --location --show-error --silent https://services.gradle.org/:*"
    - "git submodule update --depth=1 --init"
    - "mise install"
    - "mise latest:*"
    - "mise lock --platform linux-x64"
    - "osv-scanner:*"
    - "xvfb-run --auto-servernum ./gradlew:*"
  edit:
---

# Update the dependencies

Read CLAUDE.md and doc/development.md first and follow them. Your branch is `deps/github-agentic-workflow`.

Run each command alone, exactly as written: no `;`, `&&`, `|`, loop or redirection. Bash
refuses each command that is not in the list of this workflow. If Bash refuses a command, run
its parts one at a time.

"The check" is `xvfb-run --auto-servernum ./gradlew --continue --quiet buildPlugin test`: every test of every module,
and the plugin zip. After each change of a version below, run `./gradlew lockDependencies --write-locks` (the
`gradle.lockfile` of each project), then the check until it passes. Commit the change with its lock files.

1. Look for an open pull request of this repository whose head branch is `deps/github-agentic-workflow`.
   - If there is one, run `git checkout deps/github-agentic-workflow`, then `git merge origin/main`. You add your
     commits to this pull request.
   - If there is none, run `git checkout -B deps/github-agentic-workflow origin/main`.
   - Then run `git submodule update --depth=1 --init`: the branch can pin another commit of Hardening
     (`tools/hardening`), whose tasks `mise lock` reads. Never change `tools/hardening` yourself: only the merge of
     main moves it.
2. The tools of mise.toml. For each tool, run `mise latest <tool>` (for java: `mise latest java@temurin-25`, Java
   stays 25). If this version is newer than the version in mise.toml, change it there. Run
   `mise lock --platform linux-x64` (the checksums of mise.lock), then `mise install`, then the check. Commit each tool,
   with mise.toml and mise.lock, with the message "build(deps): <tool> <version>".
3. Gradle. Read the current version from https://services.gradle.org/versions/current. If it is newer than the
   version in gradle/wrapper/gradle-wrapper.properties, read its checksum from the `checksumUrl` of the same answer,
   then run two times
   `./gradlew wrapper --gradle-distribution-sha256-sum=<checksum> --gradle-version=<version>` (the second run updates
   the wrapper jar). Commit with the message "build(deps): gradle <version>".
4. The Gradle plugins and libraries: in buildSrc/build.gradle.kts and buildSrc/src/main/kotlin/lite.module.gradle.kts. Read the latest release of each one from
   `https://plugins.gradle.org/m2/<group as a path>/<artifact>/maven-metadata.xml` (Gradle plugins) or
   `https://repo.maven.apache.org/maven2/<group as a path>/<artifact>/maven-metadata.xml` (the `<release>`). Do them
   one at a time, the minor and patch versions first, then the major ones:
   - Change the version, then run the check until it passes. When the API changed, read the changes of the
     dependency and fix the code; add a test when the behaviour can change.
   - Commit with the message "build(deps): <artifact> <version>", and a body that tells what changed in the code.
   - If you cannot make the check pass, undo this dependency (git checkout) and go on with the next one.
5. The IntelliJ IDEA of `platformVersion` (gradle.properties). Read the latest release from
   https://data.services.jetbrains.com/products/releases?code=IIU&latest=true&type=release (its `version`). If it is
   newer, change `platformVersion`, then run the check until it passes, as in step 4. A new major version (2027.1 after
   2026.3) changes the platform's API: fix the code, but do not change `sinceBuild` in build.gradle.kts. Commit with
   the message "build(deps): intellij idea <version>".
6. Run `osv-scanner scan source --config=osv-scanner.toml --recursive --x-exclude=playground .` (the command of the
   CI). For each vulnerability that a newer version of the dependency of step 4 or 5 fixes, update it as there, with the
   message "fix(deps): <artifact> <version> (<advisory ID>)". Remove from osv-scanner.toml each entry whose
   vulnerability osv-scanner no longer finds without it. Never add an entry: list the others in the text of step 8.
7. If you made no commit, stop: propose nothing.
8. Write a text that lists each update, each dependency that you had to leave out, with the reason, and each
   vulnerability that has no fix.
   - If the pull request of step 1 is open, push your commits to it, and add the text to the end of its body.
   - Else, create a pull request from the branch `deps/github-agentic-workflow`, with the text as its body.

Never change the files under .github/, src/upstream/ or tools/, and never run tools/*.py.
