package me.kevinlot.lite.rust

import com.intellij.openapi.vfs.VfsUtil
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import kotlin.io.path.createTempDirectory
import me.kevinlot.lite.core.EnvironmentKey
import me.kevinlot.lite.core.FilePath
import me.kevinlot.lite.core.LiteEnvironments
import me.kevinlot.lite.core.LiteFailure
import me.kevinlot.lite.core.LiteLibrary
import me.kevinlot.lite.core.Outcome
import me.kevinlot.lite.core.ProjectRoot
import me.kevinlot.lite.core.VfsUrl
import me.kevinlot.lite.core.attachedLibraries
import me.kevinlot.lite.core.loadNow
import me.kevinlot.lite.core.methodOf
import me.kevinlot.lite.core.targetsAt
import me.kevinlot.lite.rust.cargo.CargoProjects
import me.kevinlot.lite.rust.cargo.CargoWorkspace
import me.kevinlot.lite.rust.cargo.CrateInfo
import me.kevinlot.lite.rust.cargo.CrateName
import me.kevinlot.lite.rust.cargo.RustEdition
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** External crates: only what `cargo metadata` declares as dependencies of the current crate. */
@RunWith(JUnit4::class)
class RsCargoTest : BasePlatformTestCase() {
    @Test
    fun `a change at the workspace root reloads a workspace loaded from a member`() {
        val cargo = CargoProjects.getInstance(project)
        val stale = methodOf(CargoProjects::class.java, "staleKeys")
        val field = CargoProjects::class
            .java
            .getDeclaredField("workspaceRoots")
            .apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val roots = field.get(cargo) as MutableMap<EnvironmentKey, ProjectRoot>
        roots[EnvironmentKey("/w/a/Cargo.toml")] = ProjectRoot("/w")
        roots[EnvironmentKey("/w/alone/Cargo.toml")] = ProjectRoot("/w/alone")
        roots[EnvironmentKey("/w/Cargo.toml")] = ProjectRoot("/w")
        roots[EnvironmentKey("/other/Cargo.toml")] = ProjectRoot("/other")
        try {
            // `/w/alone` is a crate of its own in a subfolder: the root's lock file is not its lock file
            // `/w/failed` has no root: its load never worked, and the manifest above can be the cause
            val keys = setOf(
                "/w/a/Cargo.toml",
                "/w/Cargo.toml",
                "/w/alone/Cargo.toml",
                "/other/Cargo.toml",
                "/w/failed/Cargo.toml",
            )
                .map(::EnvironmentKey)
                .toSet()
            val found = stale.invoke(
                cargo,
                listOf(FilePath("/w/Cargo.lock")),
                keys,
            )
            val expected = listOf(
                "/w/a/Cargo.toml",
                "/w/Cargo.toml",
                "/w/failed/Cargo.toml",
            ).map(::EnvironmentKey)
            assertEquals(expected, found)
        } finally {
            roots.clear()
        }
    }

    @Test
    fun `a change or a delete of a member reloads the workspace that covers it`() {
        val cargo = CargoProjects.getInstance(project)
        val stale = methodOf(CargoProjects::class.java, "staleKeys")
        val covered = CargoProjects::class
            .java
            .getDeclaredField("members")
            .apply { isAccessible = true }
        val rooted = CargoProjects::class
            .java
            .getDeclaredField("workspaceRoots")
            .apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val members = covered.get(cargo) as MutableMap<EnvironmentKey, Set<FilePath>>

        @Suppress("UNCHECKED_CAST")
        val roots = rooted.get(cargo) as MutableMap<EnvironmentKey, ProjectRoot>
        members[EnvironmentKey("/w/Cargo.toml")] = setOf(
            FilePath("/w/Cargo.toml"),
            FilePath("/w/m/Cargo.toml"),
        )
        roots[EnvironmentKey("/w/Cargo.toml")] = ProjectRoot("/w")
        roots[EnvironmentKey("/other/Cargo.toml")] = ProjectRoot("/other")
        try {
            val workspace = EnvironmentKey("/w/Cargo.toml")
            val keys = setOf(
                workspace,
                EnvironmentKey("/other/Cargo.toml"),
            )
            assertEquals(
                listOf(workspace),
                stale.invoke(
                    cargo,
                    listOf(FilePath("/w/m/Cargo.toml")),
                    keys,
                ),
            )
            // a crate that a glob of the workspace takes: no member has it yet
            assertEquals(
                listOf(workspace),
                stale.invoke(
                    cargo,
                    listOf(FilePath("/w/crates/new/Cargo.toml")),
                    keys,
                ),
            )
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
        val manifest = EnvironmentKey("/lite-gone/Cargo.toml")
        val crate = CrateInfo(
            CrateName("gone"),
            VfsUrl("file:///lite-gone/src/lib.rs"),
            emptyMap(),
            RustEdition("2021"),
            true,
        )

        @Suppress("UNCHECKED_CAST")
        val loaded = fields.getValue("loaded").get(cargo) as MutableMap<EnvironmentKey, CargoWorkspace>
        loaded[manifest] = CargoWorkspace(listOf(crate), emptyList(), null)
        loadNow(cargo, manifest)
        assertEmpty(loaded.keys)
        assertEmpty(cargo.workspace.crates)
    }

    @Test
    fun `a member has the key of the workspace that covers it`() {
        val cargo = CargoProjects.getInstance(project)
        val root = createTempDirectory("lite").toFile()
        val member = File(root, "Cargo.toml").apply { writeText("[package]\nname = \"m\"\n") }
        val keyOf = methodOf(CargoProjects::class.java, "keyOf")
        val covered = CargoProjects::class
            .java
            .getDeclaredField("members")
            .apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val members = covered.get(cargo) as MutableMap<EnvironmentKey, Set<FilePath>>
        try {
            PsiTestUtil.addContentRoot(
                module,
                VfsUtil.findFileByIoFile(root, true) ?: error("no folder at $root"),
            )
            val file = VfsUtil.findFileByIoFile(member, true)
            assertEquals(member.path, keyOf.invoke(cargo, file))
            members[EnvironmentKey("/w/Cargo.toml")] = setOf(FilePath(member.path))
            assertEquals(
                "/w/Cargo.toml",
                keyOf.invoke(cargo, file),
            )
        } finally {
            members.clear()
            VfsUtil
                .findFileByIoFile(root, false)
                ?.let { PsiTestUtil.removeContentEntry(module, it) }
            root.deleteRecursively()
        }
    }

    @Test
    fun `a name with a dash is not the name of a crate`() {
        assertNull(CrateName.parseOrNull("my-dep"))
        assertThrows(
            IllegalArgumentException::class.java,
        ) { val _ = CrateName("my-dep") }
        assertEquals(
            "my_dep",
            CrateName.ofPackage("my-dep").value,
        )
    }

    /** The load of the workspace then fails, and the next file starts it again. */
    @Test
    fun `a rustc that does not start is a failure`() {
        val found = CargoProjects
            .getInstance(project)
            .sysrootLibrary(
                FilePath("/lite-gone/rustc"),
                FilePath("/"),
            )
        assertTrue(found is Outcome.Err)
    }

    @Test
    fun `a workspace without dependencies does not hide one that has them`() {
        val cargo = CargoProjects.getInstance(project)
        val field = LiteEnvironments::class
            .java
            .getDeclaredField("loaded")
            .apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val loaded = field.get(cargo) as MutableMap<EnvironmentKey, CargoWorkspace>
        val updated = CargoProjects::class
            .java
            .getDeclaredMethod("updated")
            .apply { isAccessible = true }
        val whole = CrateInfo(
            CrateName("app"),
            VfsUrl("file:///w/src/lib.rs"),
            mapOf(CrateName("dep") to VfsUrl("file:///dep/src/lib.rs")),
            RustEdition("2021"),
            true,
        )
        val graph = CargoWorkspace(listOf(whole), emptyList(), null)
        val bare = CargoWorkspace(
            listOf(whole.copy(dependencies = emptyMap())),
            emptyList(),
            null,
            hasGraph = false,
        )
        try {
            // the two orders of the map
            for ((first, second) in mapOf(graph to bare, bare to graph)) {
                loaded[EnvironmentKey("/a")] = first
                loaded[EnvironmentKey("/b")] = second
                updated.invoke(cargo)
                assertEquals(listOf(whole), cargo.workspace.crates)
            }
        } finally {
            loaded.clear()
        }
    }

    @Test
    fun `dependencies and the standard library are attached`() {
        val dependency = myFixture
            .tempDirFixture
            .findOrCreateDir("dep")
        val stdlib = myFixture
            .tempDirFixture
            .findOrCreateDir("std")
        val cargo = CargoProjects.getInstance(project)
        val packages = listOf(
            VfsUrl(dependency.url),
            VfsUrl("file:///lite-gone"),
        )
        cargo.setWorkspaceForTests(CargoWorkspace(
            emptyList(),
            packages,
            VfsUrl(stdlib.url),
        ))
        try {
            assertEquals(
                listOf(LiteLibrary(
                    "Rust dependencies",
                    listOf(dependency, stdlib),
                )),
                attachedLibraries(project),
            )
        } finally {
            cargo.setWorkspaceForTests(CargoWorkspace.EMPTY)
        }
        assertEmpty(attachedLibraries(project))
    }

    @Test
    fun `dependency is renamed with underscores`() {
        val t = setup("use my_dep::model::<ref>Thing; fn main() {}")
        assertTarget(
            t,
            "registry/my-dep/src/model.rs",
            "Thing",
        )
    }

    @Test
    fun `dependency that the root renames has its new name in a module`() {
        val t = setup("extern crate my_dep as dep; mod a { use dep::model::<ref>Thing; }")
        assertTarget(
            t,
            "registry/my-dep/src/model.rs",
            "Thing",
        )
    }

    @Test
    fun `metadata that is not JSON is a failure`() {
        assertTrue(CargoProjects.parseMetadata("error: no manifest", null) is Outcome.Err)
    }

    @Test
    fun `metadata without dependencies does not replace a workspace that has them`() {
        val cargo = CargoProjects.getInstance(project)
        val manifest = EnvironmentKey("/lite-partial/Cargo.toml")
        val fields = CargoProjects::class
            .java
            .let { it.declaredFields + it.superclass.declaredFields }
            .filter { it.name in setOf("loaded", "members", "workspaceRoots") }
            .onEach { it.isAccessible = true }
            .associateBy { it.name }

        @Suppress("UNCHECKED_CAST")
        val states = fields.mapValues { (_, field) -> field.get(cargo) as MutableMap<EnvironmentKey, Any> }
        val whole = metadata("/ROOT")
        val partial = whole.substring(0, whole.indexOf("\"resolve\"")) + "\"resolve\": null}"
        try {
            val first = cargo.accept(manifest, partial, null)
            assertFalse((first as Outcome.Ok).value.hasGraph)
            states.getValue("loaded")[manifest] = first.value
            val second = cargo.accept(manifest, whole, null)
            assertTrue((second as Outcome.Ok).value.hasGraph)
            states.getValue("loaded")[manifest] = second.value
            assertEquals(
                Outcome.Err(LiteFailure.PartialState(manifest)),
                cargo.accept(manifest, partial, null),
            )
        } finally {
            states
                .values
                .forEach { it -= manifest }
        }
    }

    /** `cargo metadata --no-deps`, the last try, gives no graph. */
    @Test
    fun `metadata without dependencies keeps the crates`() {
        val graph = metadata("/ROOT").indexOf("\"resolve\"")
        val ws = workspace(metadata("/ROOT").substring(0, graph) + "\"resolve\": null}")
        assertEquals(
            setOf("app", "my_dep", "other"),
            ws.crates.map { it.name.value }.toSet(),
        )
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
        myFixture.addFileToProject(
            "app/src/handler.rs",
            "use my_dep::model::Thing;",
        )
        setup("fn main() {}")
        val file = myFixture.configureFromTempProjectFile("app/src/handler.rs")
        assertTarget(
            targetsAt(file, file.text.indexOf("Thing")),
            "registry/my-dep/src/model.rs",
            "Thing",
        )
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
            targets.any {
                it.containingFile.virtualFile.path.endsWith(file) && (it as? PsiNameIdentifierOwner)?.name == name
            },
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
        myFixture.addFileToProject(
            "registry/my-dep/src/lib.rs",
            "pub mod model; pub use other::Shared;",
        )
        myFixture.addFileToProject(
            "registry/my-dep/src/model.rs",
            "pub struct Thing; impl Thing { pub fn run(&self) {} }",
        )
        myFixture.addFileToProject(
            "registry/other/src/lib.rs",
            "pub struct Shared;",
        )
        val offset = main.indexOf("<ref>")
        myFixture.addFileToProject(
            "app/src/main.rs",
            main.replace("<ref>", ""),
        )
        // Real paths are file:// urls; the light test file system is temp://.
        val root = myFixture
            .tempDirFixture
            .let { it.getFile("") ?: error("no temporary folder") }
            .url
        val ws = workspace(metadata("/ROOT"))

        fun fix(u: VfsUrl): VfsUrl {
            return VfsUrl(u.value.replace("file:///ROOT", root))
        }
        CargoProjects
            .getInstance(project)
            .setWorkspaceForTests(CargoWorkspace(
                ws.crates.map { c -> c.copy(
                    dependencies = c.dependencies.mapValues { fix(it.value) },
                    rootUrl = fix(c.rootUrl),
                ) },
                ws.packageDirs.map(::fix),
                null,
            ))
        val file = myFixture.configureFromTempProjectFile("app/src/main.rs")
        if (offset < 0) return emptyList()
        return targetsAt(file, offset)
    }

    private fun workspace(metadata: String): CargoWorkspace {
        return when (val parsed = CargoProjects.parseMetadata(metadata, null)) {
            is Outcome.Err -> error(parsed.failure.message)
            is Outcome.Ok -> parsed.value
        }
    }
}
