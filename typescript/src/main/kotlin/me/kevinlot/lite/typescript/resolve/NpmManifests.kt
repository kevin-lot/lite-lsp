package me.kevinlot.lite.typescript.resolve

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import me.kevinlot.lite.core.BuildManifests
import me.kevinlot.lite.core.ModuleRoots
import me.kevinlot.lite.core.dirs

/**
 * The roots of a JavaScript/TypeScript package (`package.json`, `tsconfig.json`): `src/` (or the `rootDir` of its
 * tsconfig) its code, test folders; out, its build outputs (or the `outDir`). `node_modules` is TsExcludePolicy's.
 */
class NpmManifests : BuildManifests() {
    override val manifests = setOf("package.json", "tsconfig.json")
    override val lockFiles = setOf(
        "package-lock.json",
        "yarn.lock",
        "pnpm-lock.yaml",
        "bun.lock",
        "bun.lockb",
    )

    override fun environment(project: Project): TsEnvironments {
        return TsEnvironments.getInstance(project)
    }

    override fun rootsOf(manifest: VirtualFile): ModuleRoots {
        val dir = manifest.parent
        val options = TsJsonFiles.obj(
            TsJsonFiles.read(dir.findChild("tsconfig.json") ?: manifest),
            "compilerOptions",
        )
        val rootDir = TsJsonFiles
            .string(options, "rootDir")
            ?.removePrefix("./")
            ?.trimEnd('/')
        val outDir = TsJsonFiles
            .string(options, "outDir")
            ?.removePrefix("./")
            ?.trimEnd('/')
        return ModuleRoots(
            excluded = dir.dirs(
                listOfNotNull(
                    "dist",
                    "build",
                    "coverage",
                    ".angular",
                    ".next",
                    ".nuxt",
                    ".svelte-kit",
                    ".turbo",
                    outDir,
                ).filter { it.isNotEmpty() && it != "." },
            ),
            // a rootDir of `.` is the package itself, not a folder of code
            sources = dir.dirs(listOfNotNull("src", rootDir).filter { it.isNotEmpty() && it != "." }),
            tests = dir.dirs("test", "tests", "__tests__", "e2e"),
        )
    }
}
