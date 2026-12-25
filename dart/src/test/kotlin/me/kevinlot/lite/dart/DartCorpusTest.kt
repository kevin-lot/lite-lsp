package me.kevinlot.lite.dart

import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import java.io.File
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.firstIn
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Real files (read-only, optional: the LITE_* variables). */
@RunWith(JUnit4::class)
class DartCorpusTest : DartTestCase() {
    /** LITE_DART_CORPUS=<dir:dir>: every `.dart` file parses (at most 2% of the files with errors), and the share of names resolved. */
    @Test
    fun `corpus`() {
        val roots = LiteCorpus.dirs("LITE_DART_CORPUS", testRootDisposable) ?: return
        val corpus = mutableListOf<File>()
        for (root in roots) {
            val files = LiteCorpus
                .files(
                    listOf(root),
                    maxBytes = Long.MAX_VALUE,
                    skipped = setOf(".dart_tool", "build"),
                ) {
                        it.name.endsWith(".dart")
                            && !it.name.endsWith(".g.dart")
                            && !it.name.endsWith(".freezed.dart")
                            && it.relativeTo(root).invariantSeparatorsPath.split('/').none { part -> part.startsWith(".") }
                    }
                .take(4000)
            corpus += files
            val started = System.nanoTime()
            var broken = 0
            var names = 0
            var resolved = 0
            val errors = ArrayList<String>()
            val misses = HashMap<String, Int>()
            for ((index, f) in files.withIndex()) {
                val psi = LiteCorpus.psi(project, f) ?: continue
                LiteCorpus
                    .firstError(psi, f.path.removePrefix(root.path))
                    ?.let {
                        broken++
                        errors += it
                    }
                if (index % 20 != 0) continue
                for (ref in PsiTreeUtil.findChildrenOfType(psi, DartRef::class.java).filter { it.isName }) {
                    names++
                    if (DartResolver.resolve(ref).isNotEmpty()) {
                        resolved++
                        continue
                    }
                    misses.merge(ref.text, 1, Int::plus)
                }
            }
            println(
                "DART CORPUS ${root.name}: ${files.size} files, $broken with errors, names $resolved/$names (one file in 20), "
                + "${(System.nanoTime() - started) / 1_000_000} ms",
            )
            if (LiteCorpus.show) {
                errors
                    .take(25)
                    .forEach { println("  error $it") }
                println("  misses " + misses.entries.sortedByDescending { it.value }.take(40).joinToString { "${it.key}:${it.value}" })
            }
            assertTrue("$broken of ${files.size} files with errors", broken * 50 <= files.size)
        }
        LiteCorpus.writeTargets("LITE_DART_TARGETS", project, corpus)
    }

    /** LITE_DART_SDK=<flutter root>: names of the real SDK and of Flutter, through the exports of `material.dart`. */
    @Test
    fun `real sdk`() {
        val flutter = System
            .getenv("LITE_DART_SDK")
            ?.let(::File)
            ?.canonicalFile
            ?: return
        VfsRootAccess.allowRootAccess(testRootDisposable, flutter.path)
        myFixture.addFileToProject(
            ".dart_tool/package_config.json",
            """{"configVersion": 2, "flutterRoot": "${flutter.toURI()}", "packages": [
            {"name": "flutter", "rootUri": "${File(flutter, "packages/flutter").toURI()}", "packageUri": "lib/"}]}""",
        )
        val source = """
            import 'package:flutter/material.dart';
            class Badge extends StatelessWidget {
              final String label;
              const Badge({super.key, required this.label});
              Widget build(BuildContext context) => Padding(padding: EdgeInsets.all(8), child: Text(label.trim(), style: const TextStyle(fontSize: 12)));
            }
            void main() { final xs = <int>[1]; print(xs.first.abs()); runApp(const Badge(label: 'x')); }
            Widget list(List<String> names) => ListView.builder(itemCount: names.length, itemBuilder: (context, index) => Text(context.mounted ? names[index] : index.isOdd.toString()));
            void more(List<String> names) { names.map((s) => s.trimLeft()).toList(); Future<int>.value(1).then((v) => v.isEven); names.where((n) => n.isNotEmpty).forEach((w) => w.codeUnits); }
            """
            .trimIndent()
        val file = myFixture.addFileToProject("lib/main.dart", source)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        val started = System.nanoTime()
        val names = listOf(
            "StatelessWidget",
            "key",
            "Widget",
            "BuildContext",
            "Padding",
            "padding",
            "EdgeInsets",
            "all",
            "child",
            "Text",
            "trim",
            "style",
            "TextStyle",
            "fontSize",
            "first",
            "abs",
            "print",
            "runApp",
            "itemBuilder",
            "mounted",
            "isOdd",
            "trimLeft",
            "toList",
            "isEven",
            "isNotEmpty",
            "codeUnits",
        )
        val found = names.associateWith { name ->
            val at = Regex("""\b$name\b""")
                .firstIn(source)
                .range
                .first
            (file.findReferenceAt(at) as? PsiPolyVariantReference)
                ?.multiResolve(false)
                ?.mapNotNull { it.element?.containingFile?.name }
                .orEmpty()
        }
        println("DART SDK ${(System.nanoTime() - started) / 1_000_000} ms: $found")
        assertEmpty(found.filterValues { it.isEmpty() }.keys)
    }
}
