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
import com.intellij.openapi.vfs.newvfs.events.VFileDeleteEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent

/**
 * The libraries a language reads from its manifests (Gradle's jars, Cargo's crates, a venv, `node_modules`): a project
 * service, loaded in the background for the files the editor opens, read again when a manifest changes.
 */
interface LiteEnvironment {
    /** Loads, unless already done, the environment of the project holding [file]. */
    fun ensureLoadedFor(file: VirtualFile)

    /** The manifests or lock files at [changed] changed: the environments they belong to are read again. */
    fun reload(changed: Collection<FilePath>)

    /** The [folders] are gone: the environments in them are read again, to see what is left. */
    fun removed(folders: Collection<FilePath>) {}
}

/**
 * A build tool's manifests (`Cargo.toml`), and what they give in place of the official import: folder roots and
 * libraries. One listener of a `postStartupActivity` watches them, for [LiteModuleRoots] and [environment].
 */
abstract class BuildManifests : ProjectActivity {
    /** Files that change the [environment] but give no roots (`Cargo.lock`, a version catalog). */
    open val lockFiles: Set<String> = emptySet()

    /** File names of the manifests (`Cargo.toml`); `*.tf` stands for every file of that extension. */
    abstract val manifests: Set<String>

    /** The roots [manifest] gives its folder; folders that do not exist are left out (see [dirs]). */
    abstract fun rootsOf(manifest: VirtualFile): ModuleRoots

    /** The libraries these manifests give, when the language reads them. */
    open fun environment(project: Project): LiteEnvironment? {
        return null
    }

    override suspend fun execute(project: Project) {
        watch(project, project)
    }

    /** Whether a change at [path] changes only the [environment]. */
    open fun isLockFile(path: FilePath): Boolean {
        return path.name in lockFiles
    }

    fun isManifest(name: String): Boolean {
        return name in manifests || manifests.any { it.startsWith("*.") && name.endsWith(it.substring(1)) }
    }

    /** Updates the roots and loads the environment now, then on each change, until [parent] is disposed. */
    internal fun watch(
        project: Project,
        parent: Disposable,
    ) {
        // tests call LiteModuleRoots.update: the light project is shared by the tests of a module
        val roots = !ApplicationManager.getApplication().isUnitTestMode
        val environment = environment(project)
        if (roots) LiteModuleRoots.schedule(project, this)
        val connection = project
            .messageBus
            .connect(parent)
        connection.subscribe(
            VirtualFileManager.VFS_CHANGES,
            object : BulkFileListener {
                override fun after(events: List<VFileEvent>) {
                    changed(project, events, roots, environment)
                }
            },
        )
        environment ?: return
        connection.subscribe(
            FileEditorManagerListener.FILE_EDITOR_MANAGER,
            object : FileEditorManagerListener {
                override fun fileOpened(
                    source: FileEditorManager,
                    file: VirtualFile,
                ) {
                    environment.ensureLoadedFor(file)
                }
            },
        )
        FileEditorManager
            .getInstance(project)
            .openFiles
            .forEach { environment.ensureLoadedFor(it) }
    }

    /**
     * A manifest changed: the environment is read again; a manifest changed or a folder appeared (`target/`): the
     * roots.
     */
    private fun changed(
        project: Project,
        events: List<VFileEvent>,
        roots: Boolean,
        environment: LiteEnvironment?,
    ) {
        val paths = events.map { FilePath(it.path) }
        val manifests = paths.filter { isManifest(it.name) }
        val locks = paths.filter(::isLockFile)
        val changedFiles = manifests + locks
        if (changedFiles.isNotEmpty()) environment?.reload(changedFiles)
        // the delete of a folder is one event: its manifests have no event of their own
        val folders = events
            .filter { it is VFileDeleteEvent && it.file.isDirectory }
            .map { FilePath(it.path) }
        if (folders.isNotEmpty()) environment?.removed(folders)
        if (roots && (manifests.isNotEmpty() || events.any { it is VFileCreateEvent && it.isDirectory })) {
            LiteModuleRoots.schedule(project, this)
        }
    }
}
