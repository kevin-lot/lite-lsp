#!/usr/bin/env python3
"""Import into python/ the Python lexer and parser (hand-written) of JetBrains/intellij-community,
its python-parser module.

    python3 tools/import_python.py    # fetches the commit pinned in tools/upstream.py

Changes vs upstream: package me.kevinlot.lite.python.upstream, language ids LitePython/LitePythonStub
(coexist with the official plugin), extension point/bundle renamed, incremental leaf reparse off.
Element types come from our PyElementTypesFacade implementation (plain types, no stubs).
"""
import shutil

from upstream import Target, checkout, copy, patch

PYTHON = Target("python", "com.jetbrains.python")
UP = "me.kevinlot.lite.python.upstream"

PATCHES = {
    "PythonLanguage.java": [('super("Python");', 'super("LitePython");')],
    "PythonFileType.java": [('String getName() {\n    return "Python";', 'String getName() {\n    return "Python (Lite)";')],
    "PyiLanguageDialect.java": [('"PythonStub"', '"LitePythonStub"')],
    "PythonDialectsTokenSetContributor.java": [('"Pythonid.dialectsTokenSetContributor"', '"me.kevinlot.lite.pythonDialectsTokenSetContributor"')],
    "PyParsingBundle.java": [('"messages.PyParserBundle"', '"messages.LitePyParserBundle"')],
}


def convert(text: str, name: str) -> str:
    t = text.replace("com.jetbrains.python", UP)
    t = t.replace('Registry.is("python.ast.leaves.incremental.reparse")', "false")
    return patch(t, PATCHES.get(name, []), name)


def main():
    root = checkout("python")
    src = root / "python/python-parser"
    out = f"src/upstream/java/{UP.replace('.', '/')}"
    shutil.rmtree(PYTHON.dir / out, ignore_errors=True)
    for base in (src / "src/com/jetbrains/python", src / "gen/com/jetbrains/python"):
        for f in sorted(base.rglob("*")):
            if f.suffix in (".java", ".kt"):
                PYTHON.emit(f"{out}/{f.relative_to(base)}", convert(f.read_text(), f.name))
    res = PYTHON.dir / "src/main/resources"
    copy(src / "resources/messages/PyParserBundle.properties", res / "messages/LitePyParserBundle.properties")
    for icon in sorted((src / "resources/icons").rglob("*")):
        if icon.is_file():
            copy(icon, res / "icons" / icon.relative_to(src / "resources/icons"))
    PYTHON.license(root / "LICENSE.txt")


if __name__ == "__main__":
    main()
