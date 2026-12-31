package me.kevinlot.lite.formats.infra

import com.intellij.openapi.vfs.VirtualFile
import me.kevinlot.lite.core.BuildManifests
import me.kevinlot.lite.core.ModuleRoots
import me.kevinlot.lite.core.dirs

/**
 * Out of a Terraform or Terragrunt folder: the providers and modules they download (`.terraform/`,
 * `.terragrunt-cache/`).
 */
class TerraformManifests : BuildManifests() {
    override val manifests = setOf("*.tf", "terragrunt.hcl")

    override fun rootsOf(manifest: VirtualFile): ModuleRoots {
        return ModuleRoots(excluded = manifest.parent.dirs(".terraform", ".terragrunt-cache"))
    }
}
