package me.kevinlot.lite.rust

import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import me.kevinlot.lite.core.CorpusReport
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.Percent
import me.kevinlot.lite.core.VfsUrl
import me.kevinlot.lite.core.psiOf
import me.kevinlot.lite.core.tempFile
import me.kevinlot.lite.rust.cargo.CargoProjects
import me.kevinlot.lite.rust.cargo.CargoWorkspace
import me.kevinlot.lite.rust.cargo.CrateInfo
import me.kevinlot.lite.rust.cargo.CrateName
import me.kevinlot.lite.rust.cargo.RustEdition
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * Resolution against the real standard library sources. Needs RUST_SRC_LIBRARY=<sysroot>/lib/rustlib/src/rust/library
 * (skipped otherwise).
 */
@RunWith(JUnit4::class)
class RsStdlibTest : BasePlatformTestCase() {
    private val library = System
        .getenv("RUST_SRC_LIBRARY")
        ?.let(::File)
        ?.takeIf { File(it, "std/src/lib.rs").exists() }

    /**
     * Share of the references of `alloc` that resolve, and how long it takes. `LITE_SHOW=1` lists the misses;
     * `LITE_RUST_TARGETS=<file>` writes every reference with its targets, to compare two versions with `diff`.
     */
    @Test
    fun `alloc resolution rate`() {
        if (library == null) return
        val root = myFixture.tempFile("stdlib/alloc/src")
        val files = mutableListOf<com.intellij.openapi.vfs.VirtualFile>()
        com.intellij.openapi.vfs.VfsUtilCore.iterateChildrenRecursively(
            root,
            null,
        ) {
            if (it.extension == "rs") files += it
            true
        }
        files.sortBy { it.path }
        val report = CorpusReport("alloc")
        for (f in files) {
            val psi = project.psiOf(f)
            report.file(psi)
            PsiTreeUtil
                .collectElements(psi) { true }
                .flatMap { it.references.toList() }
                .filterIsInstance<PsiPolyVariantReference>()
                .forEach { report.reference(it) }
        }
        LiteCorpus.writeTargets(
            "LITE_RUST_TARGETS",
        ) { files.flatMap { LiteCorpus.targets(
            it.path.substringAfter("stdlib/"),
            project.psiOf(it),
        ) } }
        report.check(minResolved = Percent(50))
    }

    @Test
    fun `format result`() {
        check(
            "fn main() { format!(\"x\").<ref>len(); }",
            "alloc/src/string.rs",
            "len",
        )
    }

    @Test
    fun `HashMap get`() {
        check(
            "use std::collections::HashMap; fn main() { let m: HashMap<String, i32> = HashMap::new(); "
            + "m.<ref>get(\"a\"); }",
            "std/src/collections/hash/map.rs",
            "get",
        )
    }

    @Test
    fun `HashMap import`() {
        check(
            "use std::collections::<ref>HashMap;",
            "std/src/collections/hash/map.rs",
            "HashMap",
        )
    }

    @Test
    fun `iterator adapter`() {
        check(
            "fn main() { let v: Vec<i32> = Vec::new(); v.iter().<ref>map(|x| x); }",
            "core/src/iter/traits/iterator.rs",
            "map",
        )
    }

    @Test
    fun `Option method`() {
        check(
            "fn main() { let o: Option<i32> = None; o.<ref>unwrap_or(0); }",
            "core/src/option.rs",
            "unwrap_or",
        )
    }

    @Test
    fun `println macro`() {
        check(
            "fn main() { <ref>println!(\"hi\"); }",
            "std/src/macros.rs",
            "println",
        )
    }

    override fun setUp() {
        super.setUp()
        val lib = library ?: return
        myFixture.testDataPath = lib.path
        if (myFixture.findFileInTempDir("stdlib/std/src/lib.rs") == null) {
            for (crate in listOf("std", "core", "alloc")) myFixture.copyDirectoryToProject(
                "$crate/src",
                "stdlib/$crate/src",
            )
        }
        val root = myFixture
            .tempDirFixture
            .let { it.getFile("") ?: error("no temporary folder") }
            .let { VfsUrl(it.url) }
        myFixture.addFileToProject("demo/src/main.rs", "")
        val demo = CrateInfo(
            CrateName("demo"),
            root.child("demo/src/main.rs"),
            emptyMap(),
            RustEdition("2021"),
            true,
        )
        CargoProjects
            .getInstance(project)
            .setWorkspaceForTests(CargoWorkspace(
                listOf(demo),
                emptyList(),
                root.child("stdlib"),
            ))
    }

    @Test
    fun `Some from prelude`() {
        check(
            "fn main() { let o = <ref>Some(1); }",
            "core/src/option.rs",
            "Some",
        )
    }

    /** Today's std must parse: lists the files that still contain a syntax error. */
    @Test
    fun `stdlib parses`() {
        if (library == null) return
        val root = myFixture.tempFile("stdlib")
        val files = mutableListOf<com.intellij.openapi.vfs.VirtualFile>()
        com.intellij.openapi.vfs.VfsUtilCore.iterateChildrenRecursively(
            root,
            null,
        ) {
            if (it.extension == "rs") files += it
            true
        }
        val report = CorpusReport("std")
        files.forEach { report.file(project.psiOf(it)) }
        report.check(maxBroken = Percent(2))
    }

    @Test
    fun `String deref to str`() {
        check(
            "fn main() { let s = String::new(); s.<ref>trim(); }",
            "core/src/str/mod.rs",
            "trim",
        )
    }

    @Test
    fun `String len`() {
        check(
            "fn main() { let s = String::new(); s.<ref>len(); }",
            "alloc/src/string.rs",
            "len",
        )
    }

    @Test
    fun `Vec deref to slice`() {
        check(
            "fn main() { let v: Vec<i32> = Vec::new(); v.<ref>iter(); }",
            "core/src/slice/mod.rs",
            "iter",
        )
    }

    @Test
    fun `vec macro then method`() {
        check(
            "fn main() { let v = vec![1, 2]; v.<ref>len(); }",
            "alloc/src/vec/mod.rs",
            "len",
        )
    }

    @Test
    fun `Vec new`() {
        check(
            "fn main() { let v: Vec<i32> = Vec::<ref>new(); }",
            "alloc/src/vec/mod.rs",
            "new",
        )
    }

    @Test
    fun `Vec push`() {
        check(
            "fn main() { let mut v: Vec<i32> = Vec::new(); v.<ref>push(1); }",
            "alloc/src/vec/mod.rs",
            "push",
        )
    }

    /** Typing in a file must not re-resolve the standard library: warm resolution stays fast. */
    @Test
    fun `warm resolution after edits`() {
        if (library == null) return
        val code = (
            "use std::collections::HashMap;\nfn main() {\n    let v: Vec<String> = Vec::new();\n"
            + "    let m: HashMap<String, i32> = HashMap::new();\n    v.iter().map(|s| s.len());\n    "
            + "m.get(\"a\").unwrap_or(&0);\n"
            + "    let s = String::from(\"x\");\n    s.trim().to_uppercase();\n}\n"
        )
        val vf = myFixture.tempFile("demo/src/main.rs")
        com.intellij.openapi.application.WriteAction.run<Throwable> { com.intellij.openapi.vfs.VfsUtil.saveText(
            vf,
            code,
        ) }
        myFixture.configureFromTempProjectFile("demo/src/main.rs")

        fun resolveAll(): Long {
            val t = System.nanoTime()
            PsiTreeUtil.processElements(
                myFixture.file,
            ) { e ->
                e
                    .references
                    .forEach { it.resolve() }
                true
            }
            return (System.nanoTime() - t) / 1_000_000
        }
        val cold = resolveAll()
        val warm = (1..5).map {
            myFixture
                .editor
                .caretModel
                .moveToOffset(myFixture.file.textLength - 2)
            myFixture.type("\n    let x$it = 1;")
            com.intellij.psi.PsiDocumentManager
                .getInstance(project)
                .commitAllDocuments()
            resolveAll()
        }
        println("whole-file resolve: cold=$cold ms, after edits=$warm ms")
        assertTrue(
            "warm resolution too slow: $warm",
            warm.max() < 1000,
        )
    }

    private fun check(
        code: String,
        fileSuffix: String,
        name: String,
    ) {
        if (library == null) return
        val offset = code.indexOf("<ref>")
        val text = code.replace("<ref>", "")
        val vf = myFixture.tempFile("demo/src/main.rs")
        com.intellij.openapi.application.WriteAction.run<Throwable> { com.intellij.openapi.vfs.VfsUtil.saveText(
            vf,
            text,
        ) }
        val file = myFixture.configureFromTempProjectFile("demo/src/main.rs")
        val ref = file.findReferenceAt(offset) ?: error("no reference")
        val start = System.nanoTime()
        val targets = (ref as PsiPolyVariantReference)
            .multiResolve(false)
            .mapNotNull { it.element }
        val ms = (System.nanoTime() - start) / 1_000_000
        val ok = targets.any {
            it.containingFile.virtualFile.path.endsWith(fileSuffix) && (it as? PsiNameIdentifierOwner)?.name == name
        }
        assertTrue(
            "resolved in $ms ms to "
            + "${targets.map { "${it.containingFile.virtualFile.path.substringAfter("stdlib/")}: ${it.text.take(50)}" }}",
            ok,
        )
        println("resolve '$name' took $ms ms")
    }
}
