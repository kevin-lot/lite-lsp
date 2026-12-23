package me.kevinlot.lite.rust

import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.LiteEnvironments
import me.kevinlot.lite.core.Outcome
import me.kevinlot.lite.rust.cargo.CargoProjects
import me.kevinlot.lite.rust.cargo.CargoWorkspace
import me.kevinlot.lite.rust.cargo.CrateInfo
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** External crates: only what `cargo metadata` declares as dependencies of the current crate. */
@RunWith(JUnit4::class)
class RsCargoTest : BasePlatformTestCase() {
    @Test
    fun `a change at the workspace root reloads a workspace loaded from a member`() {
        val cargo = CargoProjects.getInstance(project)
        val stale = CargoProjects::class
            .java
            .getDeclaredMethod("staleKeys", Collection::class.java, Set::class.java)
        stale.isAccessible = true
        val field = CargoProjects::class
            .java
            .getDeclaredField("workspaceRoots")
            .apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val roots = field.get(cargo) as MutableMap<String, String>
        roots["/w/a/Cargo.toml"] = "/w"
        roots["/w/alone/Cargo.toml"] = "/w/alone"
        roots["/w/Cargo.toml"] = "/w"
        roots["/other/Cargo.toml"] = "/other"
        try {
            // `/w/alone` is a crate of its own in a subfolder: the root's lock file is not its lock file
            // `/w/failed` has no root: its load never worked, and the manifest above can be the cause
            val keys = setOf("/w/a/Cargo.toml", "/w/Cargo.toml", "/w/alone/Cargo.toml", "/other/Cargo.toml", "/w/failed/Cargo.toml")
            val found = stale.invoke(cargo, listOf("/w/Cargo.lock"), keys)
            assertEquals(listOf("/w/a/Cargo.toml", "/w/Cargo.toml", "/w/failed/Cargo.toml"), found)
        } finally {
            roots.clear()
        }
    }

    @Test
    fun `a change or a delete of a member reloads the workspace that covers it`() {
        val cargo = CargoProjects.getInstance(project)
        val stale = CargoProjects::class
            .java
            .getDeclaredMethod("staleKeys", Collection::class.java, Set::class.java)
        stale.isAccessible = true
        val covered = CargoProjects::class
            .java
            .getDeclaredField("members")
            .apply { isAccessible = true }
        val rooted = CargoProjects::class
            .java
            .getDeclaredField("workspaceRoots")
            .apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val members = covered.get(cargo) as MutableMap<String, Set<String>>

        @Suppress("UNCHECKED_CAST")
        val roots = rooted.get(cargo) as MutableMap<String, String>
        members["/w/Cargo.toml"] = setOf("/w/Cargo.toml", "/w/m/Cargo.toml")
        roots["/w/Cargo.toml"] = "/w"
        roots["/other/Cargo.toml"] = "/other"
        try {
            val keys = setOf("/w/Cargo.toml", "/other/Cargo.toml")
            assertEquals(listOf("/w/Cargo.toml"), stale.invoke(cargo, listOf("/w/m/Cargo.toml"), keys))
            // a crate that a glob of the workspace takes: no member has it yet
            assertEquals(listOf("/w/Cargo.toml"), stale.invoke(cargo, listOf("/w/crates/new/Cargo.toml"), keys))
        } finally {
            members.clear()
            roots.clear()
        }
    }

    @Test
    fun `a manifest that is gone takes its workspace away`() {
        val cargo = CargoProjects.getInstance(project)
        val fields = LiteEnvironments::class
            .java
            .declaredFields
            .associateBy { it.name }
            .onEach { it.value.isAccessible = true }
        val manifest = "/lite-gone/Cargo.toml"
        val crate = CrateInfo("gone", "file:///lite-gone/src/lib.rs", emptyMap(), "2021", true)

        @Suppress("UNCHECKED_CAST")
        val loaded = fields.getValue("loaded").get(cargo) as MutableMap<String, CargoWorkspace>
        loaded[manifest] = CargoWorkspace(listOf(crate), emptyList(), null)
        val load = LiteEnvironments::class
            .java
            .getDeclaredMethod("load", String::class.java)
        load.isAccessible = true
        load.invoke(cargo, manifest)
        assertEmpty(loaded.keys)
        assertEmpty(cargo.workspace.crates)
    }

    @Test
    fun `dependency is renamed with underscores`() {
        val t = setup("use my_dep::model::<ref>Thing; fn main() {}")
        assertTarget(t, "registry/my-dep/src/model.rs", "Thing")
    }

    @Test
    fun `metadata that is not JSON is a failure`() {
        assertTrue(CargoProjects.parseMetadata("error: no manifest", null) is Outcome.Err)
    }

    /** `cargo metadata --no-deps`, the last try, gives no graph. */
    @Test
    fun `metadata without dependencies keeps the crates`() {
        val graph = metadata("/ROOT").indexOf("\"resolve\"")
        val ws = workspace(metadata("/ROOT").substring(0, graph) + "\"resolve\": null}")
        assertEquals(setOf("app", "my_dep", "other"), ws.crates.map { it.name }.toSet())
        assertEmpty(ws.crates.flatMap { it.dependencies.values })
    }

    @Test
    fun `method of a dependency type`() {
        val t = setup("use my_dep::model::Thing; fn main() { let t = Thing; t.<ref>run(); }")
        assertTarget(t, "registry/my-dep/src/model.rs", "run")
    }

    /** `mod handler;` commented out in main.rs: the orphan file still sees the crate's dependencies. */
    @Test
    fun `orphan file uses dependencies of its directory crate`() {
        myFixture.addFileToProject("app/src/handler.rs", "use my_dep::model::Thing;")
        setup("fn main() {}")
        val file = myFixture.configureFromTempProjectFile("app/src/handler.rs")
        val ref = file.findReferenceAt(file.text.indexOf("Thing")) as PsiPolyVariantReference
        assertTarget(ref.multiResolve(false).mapNotNull { it.element }, "registry/my-dep/src/model.rs", "Thing")
    }

    @Test
    fun `reexport from a transitive dependency`() {
        val t = setup("fn main() { let _: my_dep::<ref>Shared; }")
        assertTarget(t, "registry/other/src/lib.rs", "Shared")
    }

    override fun tearDown() {
        try {
            CargoProjects
                .getInstance(project)
                .setWorkspaceForTests(CargoWorkspace.EMPTY)
        } finally {
            super.tearDown()
        }
    }

    @Test
    fun `transitive dependency is not nameable directly`() {
        val t = setup("fn main() { let _: other::<ref>Shared; }")
        assertEmpty(t)
    }

    private fun assertTarget(
        targets: List<com.intellij.psi.PsiElement>,
        file: String,
        name: String,
    ) {
        assertTrue(
            targets.map { it.containingFile.virtualFile.path }.toString(),
            targets.any { it.containingFile.virtualFile.path.endsWith(file) && (it as? PsiNameIdentifierOwner)?.name == name },
        )
    }

    private fun metadata(root: String): String {
        return """
            {"workspace_members": ["app 0.1.0"],
             "packages": [
               {"id": "app 0.1.0", "name": "app", "edition": "2021", "manifest_path": "$root/app/Cargo.toml",
                "targets": [{"kind": ["bin"], "name": "app", "src_path": "$root/app/src/main.rs"}]},
               {"id": "my-dep 1.0.0", "name": "my-dep", "edition": "2021", "manifest_path": "$root/registry/my-dep/Cargo.toml",
                "targets": [{"kind": ["lib"], "name": "my-dep", "src_path": "$root/registry/my-dep/src/lib.rs"}]},
               {"id": "other 1.0.0", "name": "other", "edition": "2021", "manifest_path": "$root/registry/other/Cargo.toml",
                "targets": [{"kind": ["lib"], "name": "other", "src_path": "$root/registry/other/src/lib.rs"}]}
             ],
             "resolve": {"nodes": [
               {"id": "app 0.1.0", "deps": [{"name": "my_dep", "pkg": "my-dep 1.0.0"}]},
               {"id": "my-dep 1.0.0", "deps": [{"name": "other", "pkg": "other 1.0.0"}]},
               {"id": "other 1.0.0", "deps": []}
             ]}}
            """
            .trimIndent()
    }

    @IgnorableReturnValue
    private fun setup(main: String): List<com.intellij.psi.PsiElement> {
        myFixture.addFileToProject("registry/my-dep/src/lib.rs", "pub mod model; pub use other::Shared;")
        myFixture.addFileToProject("registry/my-dep/src/model.rs", "pub struct Thing; impl Thing { pub fn run(&self) {} }")
        myFixture.addFileToProject("registry/other/src/lib.rs", "pub struct Shared;")
        val offset = main.indexOf("<ref>")
        myFixture.addFileToProject("app/src/main.rs", main.replace("<ref>", ""))
        // Real paths are file:// urls; the light test file system is temp://.
        val root = myFixture
            .tempDirFixture
            .getFile("")!!
            .url
        val ws = workspace(metadata("/ROOT"))

        fun fix(u: String) = u.replace("file:///ROOT", root)
        CargoProjects
            .getInstance(project)
            .setWorkspaceForTests(
                CargoWorkspace(
                    ws.crates.map { c -> c.copy(dependencies = c.dependencies.mapValues { fix(it.value) }, rootUrl = fix(c.rootUrl)) },
                    ws.packageDirs.map(::fix),
                    null,
                ),
            )
        val file = myFixture.configureFromTempProjectFile("app/src/main.rs")
        if (offset < 0) return emptyList()
        val ref = file.findReferenceAt(offset) as PsiPolyVariantReference
        return ref
            .multiResolve(false)
            .mapNotNull { it.element }
    }

    private fun workspace(metadata: String): CargoWorkspace {
        return when (val parsed = CargoProjects.parseMetadata(metadata, null)) {
            is Outcome.Err -> error(parsed.failure.message)
            is Outcome.Ok -> parsed.value
        }
    }
}
