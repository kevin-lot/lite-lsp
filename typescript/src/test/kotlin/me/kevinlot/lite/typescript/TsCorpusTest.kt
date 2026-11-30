package me.kevinlot.lite.typescript

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.roots.AdditionalLibraryRootsListener
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.IndexingTestUtil
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.typescript.psi.TsReferenceExpr
import me.kevinlot.lite.typescript.resolve.TsEnvironments
import me.kevinlot.lite.typescript.resolve.TsProjectEnv
import java.io.File

/** Real files (read-only, optional: the LITE_* variables). */
class TsCorpusTest : TsTestCase() {
    /** LITE_TS_LIB=<typescript/lib>: navigation into the real standard library. */
    fun `test real standard library`() {
        val dir = System.getenv("LITE_TS_LIB") ?: return
        VfsRootAccess.allowRootAccess(testRootDisposable, dir)
        LocalFileSystem.getInstance().refreshAndFindFileByPath(dir)
        TsEnvironments.getInstance(project).setForTests(TsProjectEnv("/src", emptyList(), dir))
        WriteAction.runAndWait<RuntimeException> {
            AdditionalLibraryRootsListener.fireAdditionalLibraryChanged(
                project,
                "test",
                emptyList(),
                listOf(LocalFileSystem.getInstance().findFileByPath(dir)!!),
                "test",
            )
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        val file = myFixture.addFileToProject(
            "main.ts",
            """
            class Item { id = 1 }
            const xs = [new Item()];
            xs.map(x => x.id).forEach(n => n.toFixed());
            "a".toUpperCase().trim();
            new Map<string, Item>().get("k")?.id;
            Promise.resolve(new Item()).then(i => i.id);
            async function f() { const i = await Promise.resolve(new Item()); return i.id; }
            Object.entries({ a: 1 }).length;
            JSON.parse("{}");
            new Date().getTime();
            """.trimIndent(),
        )
        val refs = PsiTreeUtil.findChildrenOfType(file, TsReferenceExpr::class.java).filter {
            it.qualifier != null ||
                it.referencedName in setOf("Promise", "Object", "JSON", "Map", "Date")
        }
        val unresolved = refs.filter { it.reference?.resolve() == null }.map { it.text }
        assertEmpty(unresolved)
    }

    /** LITE_TS_PROJECT=<dir> (+ LITE_TS_LIB): resolution rate of a whole project (sources only). */
    fun `test whole project`() {
        val dir = System.getenv("LITE_TS_PROJECT")?.let(::File) ?: return
        val lib = System.getenv("LITE_TS_LIB")
        VfsRootAccess.allowRootAccess(testRootDisposable, dir.path, *listOfNotNull(lib).toTypedArray())
        val sources = setOf("ts", "tsx", "mts", "cts", "js", "jsx", "mjs", "cjs", "json")
        val files = dir
            .walkTopDown()
            .onEnter { it.name !in setOf("node_modules", "dist", ".git") }
            .filter {
                it.isFile &&
                    it.extension in sources
            }
            .toList()
        val added = files.map { myFixture.addFileToProject("proj/" + it.relativeTo(dir).path, it.readText()) }
        val root = TsEnvironments.getInstance(project).projectRoot(added.first().virtualFile)!!
        val packages = TsEnvironments.packagesOf(dir)
        VfsRootAccess.allowRootAccess(testRootDisposable, *packages.toTypedArray())
        TsEnvironments.getInstance(project).setForTests(TsProjectEnv(root, packages, lib))
        val roots = (packages + listOfNotNull(lib)).mapNotNull { LocalFileSystem.getInstance().refreshAndFindFileByPath(it) }
        if (roots.isNotEmpty()) {
            WriteAction.runAndWait<RuntimeException> {
                AdditionalLibraryRootsListener.fireAdditionalLibraryChanged(project, "test", emptyList(), roots, "test")
            }
            IndexingTestUtil.waitUntilIndexesAreReady(project)
        }
        var total = 0
        val unresolved = mutableMapOf<String, Int>()
        val where = mutableListOf<String>()
        val started = System.nanoTime()
        added.filterIsInstance<TsFile>().forEach { f ->
            PsiTreeUtil.findChildrenOfType(f, TsReferenceExpr::class.java).forEach { r ->
                val ref = r.reference ?: return@forEach
                total++
                if ((ref as PsiPolyVariantReference).multiResolve(false).isEmpty()) {
                    unresolved.merge(r.referencedName.orEmpty(), 1, Int::plus)
                    where += "${f.name}:${f.text.substring(0, r.textOffset).count { it == '\n' } + 1} ${r.text.take(50)}"
                }
            }
        }
        val ms = (System.nanoTime() - started) / 1_000_000
        println(
            "TSPROJECT ${total - unresolved.values.sum()}/$total resolved in $ms ms; unresolved: " +
                unresolved.entries.sortedByDescending { it.value }.joinToString { "${it.key}×${it.value}" },
        )
        if (LiteCorpus.show) println(where.joinToString("\n"))
    }

    /** LITE_TS_CORPUS=<dir>: every .ts/.tsx/.js/.d.ts must parse. */
    fun `test corpus parses`() {
        val dirs = LiteCorpus.dirs("LITE_TS_CORPUS", testRootDisposable) ?: return
        val files = LiteCorpus.files(dirs, skipped = emptySet(), maxBytes = 3_000_000) {
            it.extension in
                setOf("ts", "tsx", "js", "jsx", "mjs", "cjs", "mts", "cts")
        }
        val started = System.nanoTime()
        val broken = files.mapNotNull { f -> LiteCorpus.psi(project, f)?.let { LiteCorpus.firstError(it) } }
        val ms = (System.nanoTime() - started) / 1_000_000
        println(
            "ts corpus: ${files.size - broken.size}/${files.size} files without errors in $ms ms\n" + broken.take(25).joinToString("\n"),
        )
        LiteCorpus.writeTargets("LITE_TS_TARGETS") {
            files.flatMap { f ->
                LiteCorpus.psi(project, f)?.let { LiteCorpus.targets(f.path, it) }.orEmpty()
            }
        }
        assertTrue(broken.size * 100 <= files.size)
    }
}
