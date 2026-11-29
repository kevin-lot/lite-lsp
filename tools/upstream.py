"""What the tools/import_*.py scripts share: the pinned upstream sources and their checkout, the module they write into
(Target: headed files, no upstream names left), checked patches, and the removal of an upstream PSI from a Grammar-Kit grammar. Not a script: imported by them.

Updating an import: change its commit in SOURCES, run its script, read the diff, run the module's tests."""
import os
import re
import shutil
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CACHE = Path(os.environ.get("XDG_CACHE_HOME") or Path.home() / ".cache") / "lite-upstream"


@dataclass(frozen=True)
class Source:
    repo: str
    commit: str
    paths: tuple  # what the sparse checkout fetches
    license: str  # its name, then the copy in the module
    license_file: str

    @property
    def short(self) -> str:
        return self.commit[:12]


# One entry per module, named after it, as its script is (`tools/import_<module>.py`).
SOURCES = {
    "dart": Source("https://github.com/flutter/dart-intellij-third-party", "47a358afd6a270bc0ceec68884c76815ba9b907d",
                   ("/third_party/LICENSE.TXT", "/third_party/src/main/java/com/jetbrains/lang/dart/"),
                   "Apache 2.0", "THIRD_PARTY_LICENSE-dart-intellij.txt"),
    "groovy": Source("https://github.com/JetBrains/intellij-community", "07e76a69869dba525d4788394e0717cce89c3824",
                     ("/plugins/groovy/groovy-psi/src/org/jetbrains/plugins/groovy/lang/lexer/", "/plugins/groovy/groovy-psi/src/org/jetbrains/plugins/groovy/lang/parser/",
                      "/plugins/groovy/groovy-psi/src/org/jetbrains/plugins/groovy/lang/psi/GroovyTokenSets.java",
                      "/plugins/groovy/groovy-psi/src/org/jetbrains/plugins/groovy/util/userDataHolder.kt", "/plugins/groovy/groovy-psi/resources/messages/GroovyBundle.properties",
                      "/LICENSE.txt"), "Apache 2.0", "THIRD_PARTY_LICENSE-intellij-community.txt"),
    "kotlin": Source("https://github.com/JetBrains/kotlin", "a0a36214272d1ec4119271ccc8993f5d98e8b156",
                     ("/compiler/psi/parser/", "/compiler/psi/psi-api/", "/core/language.syntax/", "/license/"),
                     "Apache 2.0", "THIRD_PARTY_LICENSE-kotlin.txt"),
    # an exception the user approved: JetBrains' Lua plugin is closed source
    "lua": Source("https://github.com/EmmyLua/IntelliJ-EmmyLua", "7f72caa2bec7287165bd704a3700ffb331561749",
                  ("/src/main/java/com/tang/intellij/lua/lua.bnf", "/src/main/java/com/tang/intellij/lua/lua.flex", "/src/main/java/com/tang/intellij/lua/lang/LuaLanguageLevel.kt", "/src/main/java/com/tang/intellij/lua/psi/LuaParserUtil.java",
                   "/src/main/java/com/tang/intellij/lua/psi/parser/", "/gen/com/tang/intellij/lua/lexer/LuaLexer.java", "/LICENSE.txt"),
                  "Apache 2.0", "THIRD_PARTY_LICENSE-emmylua.txt"),
    "protobuf": Source("https://github.com/JetBrains/intellij-plugins", "8049ea8c654a5d994ee81301997376b41d34ea21",
                       ("/protobuf/",), "Apache 2.0", "THIRD_PARTY_LICENSE-protoeditor.txt"),
    "python": Source("https://github.com/JetBrains/intellij-community", "07e76a69869dba525d4788394e0717cce89c3824",
                     ("/python/python-parser/", "/LICENSE.txt"), "Apache 2.0", "THIRD_PARTY_LICENSE-intellij-community.txt"),
    "shell": Source("https://github.com/JetBrains/intellij-community", "07e76a69869dba525d4788394e0717cce89c3824",
                    ("/plugins/sh/core/grammar/", "/plugins/sh/core/src/com/intellij/sh/lexer/",
                     "/plugins/sh/core/src/com/intellij/sh/parser/ShParserUtil.java", "/plugins/sh/core/src/com/intellij/sh/psi/",
                     "/LICENSE.txt"), "Apache 2.0", "THIRD_PARTY_LICENSE-intellij-community.txt"),
    # archived in January 2024: this is its last commit
    "rust": Source("https://github.com/intellij-rust/intellij-rust", "c6657c02bb62075bf7b7ceb84d000f93dda34dc1",
                   ("/src/main/grammars/", "/src/main/kotlin/org/rust/lang/core/parser/RustParserUtil.kt"),
                   "MIT", "THIRD_PARTY_LICENSE-intellij-rust.txt"),
}


def header(module: str) -> str:
    """The first line of every file the import of [module] writes."""
    src = SOURCES[module]
    return (f"// Imported from {src.repo.removeprefix('https://')} at {src.short} by tools/import_{module}.py "
            f"({src.license}, see {module}/{src.license_file}). Do not edit.\n")


def checkout(name: str) -> Path:
    """The pinned commit of SOURCES[name], fetched once (shallow, sparse, blobs on demand) into a cache outside the
    repository, so that the IDE never indexes it."""
    src = SOURCES[name]
    dst = CACHE / f"{name}-{src.short}"
    if git_head(dst) == src.commit:
        return dst
    shutil.rmtree(dst, ignore_errors=True)
    dst.mkdir(parents=True)
    print(f"fetching {src.repo} at {src.short}", file=sys.stderr)
    for args in (["init", "-q"], ["remote", "add", "origin", src.repo], ["sparse-checkout", "set", "--no-cone", *src.paths],
                 ["fetch", "-q", "--depth", "1", "--filter=blob:none", "origin", src.commit], ["checkout", "-q", "FETCH_HEAD"]):
        subprocess.run(["git", "-C", str(dst), *args], check=True)
    return dst


def git_head(path: Path):
    if not (path / ".git").is_dir():
        return None
    run = subprocess.run(["git", "-C", str(path), "rev-parse", "HEAD"], capture_output=True, text=True)
    return run.stdout.strip() if run.returncode == 0 else None


def write(path: Path, text: str):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text)
    print("wrote", path.relative_to(ROOT))


def copy(src: Path, dst: Path):
    dst.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(src, dst)
    print("wrote", dst.relative_to(ROOT))


class Target:
    """What the import of [module] writes into it: every file starts with the import's header, and none keeps a name of
    the upstream package [theirs] (None: names left in comments are accepted)."""

    def __init__(self, module: str, theirs: str | None):
        self.module, self.theirs = module, theirs
        self.dir = ROOT / module
        self.header = header(module)

    def emit(self, path: str, text: str):
        """[text], headed, into [path] (relative to the module)."""
        assert self.theirs is None or self.theirs not in text, f"{path}: upstream names left ({self.theirs})"
        write(self.dir / path, self.header + text)

    def grammar(self, name: str, text: str):
        """A lexer (`.flex`) or grammar (`.bnf`) of src/main/grammars."""
        self.emit(f"src/main/grammars/{name}", text)

    def code(self, package: str, name: str, text: str):
        """A Java or Kotlin source of src/upstream, in [package]."""
        language = "kotlin" if name.endswith(".kt") else "java"
        self.emit(f"src/upstream/{language}/{package.replace('.', '/')}/{name}", text)

    def license(self, src: Path):
        copy(src, self.dir / SOURCES[self.module].license_file)


def patch(text: str, patches, where: str = "") -> str:
    """Applies each `(old, new)` replacement in turn; `old` must occur exactly once, so an upstream change is noticed."""
    for old, new in patches:
        count = text.count(old)
        if count != 1:
            sys.exit(f"{where}: patch anchor found {count} times: {old!r}")
        text = text.replace(old, new)
    return text


def rename(text: str, renames) -> str:
    """Applies each `(old, new)` replacement in turn, everywhere (packages, class names)."""
    for old, new in renames:
        text = text.replace(old, new)
    return text


# Attributes of a grammar's header and rules that only shape the upstream PSI classes. `extends=<rule>` is kept: it
# shapes the tree.
PSI_HEADER = r"\n\s*(?:implements|extends|psiClassPrefix|psiImplClassSuffix|psiPackage|psiImplPackage|psiImplUtilClass)=[^\n]*"
PSI_LISTS = r"\s*\b(?:implements|methods)\s*=\s*\[[^\]]*\]"


def strip_psi(head: str, body: str, attributes) -> tuple[str, str]:
    """[head] (before `tokens`) without its PSI settings, [body] (the rules) without `implements`/`methods` lists and the
    quoted [attributes] (`mixin`, `stubClass`…)."""
    head = re.sub(PSI_HEADER, "", head)
    body = re.sub(PSI_LISTS, "", body)
    body = re.sub(r"\s*\b(?:" + "|".join(attributes) + r")\s*=\s*(?:'[^']*'|\"[^\"]*\")", "", body)
    return head, body
