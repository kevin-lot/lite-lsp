package me.kevinlot.lite.core

import com.google.gson.JsonObject
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import java.io.File
import java.io.IOException

/**
 * Reads of the manifests and configs that a project holds (`package.json`, `pyvenv.cfg`, Gradle scripts), with a size
 * limit: a huge file of a repository costs no memory.
 */
object LiteFiles {
    /** 8 MB: far over any real manifest. */
    const val MAX_BYTES = 8L * 1024 * 1024

    /** [file] after its links are followed. */
    fun canonical(file: File): Outcome<File, LiteFailure> {
        return try {
            Outcome.Ok(file.canonicalFile)
        } catch (e: IOException) {
            Outcome.Err(LiteFailure.FollowLinks(
                FilePath(file.path),
                e.toString(),
            ))
        }
    }

    /**
     * Whether [file] stays in [folder] after the links of the two are followed. A link that leads nowhere is not in the
     * folder.
     */
    fun isInside(
        file: File,
        folder: File,
    ): Boolean {
        val target = when (val real = canonical(file)) {
            is Outcome.Err -> return false
            is Outcome.Ok -> real.value
        }
        return when (val home = canonical(folder)) {
            is Outcome.Err -> false
            is Outcome.Ok -> target.startsWith(home.value)
        }
    }

    /** The first [characters] of [file], which can have any size. */
    fun loadHead(
        file: VirtualFile,
        characters: Int,
    ): Outcome<String, LiteFailure> {
        return try {
            Outcome.Ok(VfsUtilCore.loadText(file, characters))
        } catch (e: IOException) {
            Outcome.Err(LiteFailure.Read(
                FilePath(file.path),
                e.toString(),
            ))
        }
    }

    fun loadJson(file: VirtualFile): Outcome<JsonObject, LiteFailure> {
        return when (val text = loadText(file)) {
            is Outcome.Err -> text
            is Outcome.Ok -> LiteText.json(text.value)
        }
    }

    /**
     * The text of [file] through the VFS. `VfsUtilCore.loadText` alone reads a file of any size: a manifest of 1 GB
     * filled the memory of the IDE.
     */
    fun loadText(file: VirtualFile): Outcome<String, LiteFailure> {
        if (file.isDirectory) return Outcome.Err(LiteFailure.NoRegularFile(
            FilePath(file.path),
        ))
        if (file.length > MAX_BYTES) return Outcome.Err(LiteFailure.TooLarge(
            FilePath(file.path),
        ))
        return try {
            Outcome.Ok(VfsUtilCore.loadText(file))
        } catch (e: IOException) {
            Outcome.Err(LiteFailure.Read(
                FilePath(file.path),
                e.toString(),
            ))
        }
    }

    fun readText(file: File): Outcome<String, LiteFailure> {
        if (!file.isFile) return Outcome.Err(LiteFailure.NoRegularFile(
            FilePath(file.path),
        ))
        if (file.length() > MAX_BYTES) return Outcome.Err(LiteFailure.TooLarge(
            FilePath(file.path),
        ))
        return try {
            Outcome.Ok(file.readText())
        } catch (e: IOException) {
            Outcome.Err(LiteFailure.Read(
                FilePath(file.path),
                e.toString(),
            ))
        }
    }
}
