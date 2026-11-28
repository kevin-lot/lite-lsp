#!/usr/bin/env python3
"""Import into python/ the Python lexer and parser (hand-written) of JetBrains/intellij-community,
its python-parser module.

    python3 tools/import_python.py    # fetches the commit pinned in tools/upstream.py

Changes vs upstream: package me.kevinlot.lite.python.upstream, language ids LitePython/LitePythonStub
(coexist with the official plugin), extension point/bundle renamed, incremental leaf reparse off.
Element types come from our PyElementTypesFacade implementation (plain types, no stubs).
"""
import shutil

from upstream import ROOT, SOURCES, checkout, copy, header, patch, write

MODULE = ROOT / "python"
UP = "me.kevinlot.lite.python.upstream"
NOTICE = header("python")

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
    return NOTICE + patch(t, PATCHES.get(name, []), name)


def main():
    root = checkout("python")
    src = root / "python/python-parser"
    out = MODULE / "src/upstream/java" / UP.replace(".", "/")
    if out.exists():
        shutil.rmtree(out)
    for base in (src / "src/com/jetbrains/python", src / "gen/com/jetbrains/python"):
        for f in sorted(base.rglob("*")):
            if f.suffix in (".java", ".kt"):
                write(out / f.relative_to(base), convert(f.read_text(), f.name))
    res = MODULE / "src/main/resources"
    copy(src / "resources/messages/PyParserBundle.properties", res / "messages/LitePyParserBundle.properties")
    for icon in sorted((src / "resources/icons").rglob("*")):
        if icon.is_file():
            copy(icon, res / "icons" / icon.relative_to(src / "resources/icons"))
    copy(root / "LICENSE.txt", MODULE / SOURCES["python"].license_file)


if __name__ == "__main__":
    main()
