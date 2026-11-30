package me.kevinlot.lite.core

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent

/**
 * The libraries a language reads from its manifests (Gradle's jars, Cargo's crates, a venv, `node_modules`): a project
 * service, loaded in the background for the files the editor opens, read again when a manifest changes.
 */
interface LiteEnvironment {
    /** Loads, unless already done, the environment of the project holding [file]. */
    fun ensureLoadedFor(file: VirtualFile)

    /** The manifests or lock files at [changed] (paths) changed: the environments they belong to are read again. */
    fun reload(changed: Collection<String>)
}

/**
 * A build tool's manifests (`Cargo.toml`) and what they give the IDE in place of the official plugin's import: the roots
 * of their folder ([LiteModuleRoots]) and, when the language reads them, its libraries ([environment]). Registered as
 * a `postStartupActivity`: one listener watches the manifests and serves both.
 */
abstract class BuildManifests : ProjectActivity {
    /** File names of the manifests (`Cargo.toml`); `*.tf` stands for every file of that extension. */
    abstract val manifests: Set<String>

    /** Files that change the [environment] but give no roots (`Cargo.lock`). */
    open val lockFiles: Set<String> = emptySet()

    /** The roots [manifest] gives its folder; folders that do not exist are left out (see [dirs]). */
    abstract fun rootsOf(manifest: VirtualFile): ModuleRoots

    /** The libraries these manifests give, when the language reads them. */
    open fun environment(project: Project): LiteEnvironment? = null

    fun isManifest(name: String): Boolean = name in manifests || manifests.any { it.startsWith("*.") && name.endsWith(it.substring(1)) }

    override suspend fun execute(project: Project) = watch(project, project)

    /** Updates the roots and loads the environment now, then on each change, until [parent] is disposed. */
    internal fun watch(
        project: Project,
        parent: Disposable,
    ) {
        // tests call LiteModuleRoots.update: the light project is shared by the tests of a module
        val roots = !ApplicationManager.getApplication().isUnitTestMode
        val environment = environment(project)
        if (roots) LiteModuleRoots.schedule(project, this)
        val connection = project.messageBus.connect(parent)
        connection.subscribe(
            VirtualFileManager.VFS_CHANGES,
            object : BulkFileListener {
                override fun after(events: List<VFileEvent>) = changed(project, events, roots, environment)
            },
        )
        environment ?: return
        connection.subscribe(
            FileEditorManagerListener.FILE_EDITOR_MANAGER,
            object : FileEditorManagerListener {
                override fun fileOpened(
                    source: FileEditorManager,
                    file: VirtualFile,
                ) = environment.ensureLoadedFor(file)
            },
        )
        FileEditorManager.getInstance(project).openFiles.forEach { environment.ensureLoadedFor(it) }
    }

    /** A manifest changed: the environment is read again; a manifest changed or a folder appeared (`target/`): the roots. */
    private fun changed(
        project: Project,
        events: List<VFileEvent>,
        roots: Boolean,
        environment: LiteEnvironment?,
    ) {
        val manifests = events.map { it.path }.filter { isManifest(it.substringAfterLast('/')) }
        val locks = events.map { it.path }.filter { it.substringAfterLast('/') in lockFiles }
        if (environment != null && (manifests.isNotEmpty() || locks.isNotEmpty())) environment.reload(manifests + locks)
        if (roots && (manifests.isNotEmpty() || events.any { it is VFileCreateEvent && it.isDirectory })) {
            LiteModuleRoots.schedule(project, this)
        }
    }
}
