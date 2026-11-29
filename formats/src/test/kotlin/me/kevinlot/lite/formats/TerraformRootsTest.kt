package me.kevinlot.lite.formats

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.rootsBelow
import me.kevinlot.lite.formats.infra.TerraformRoots

class TerraformRootsTest : BasePlatformTestCase() {
    fun `test the providers terraform downloads are out`() {
        val manifest = myFixture.addFileToProject("infra/main.tf", "terraform {}\n").virtualFile
        myFixture.addFileToProject("infra/.terraform/providers/x", "")
        assertEquals(listOf("EXCLUDED .terraform"), TerraformRoots().rootsBelow(manifest))
        assertTrue(TerraformRoots().isManifest("variables.tf") && TerraformRoots().isManifest("terragrunt.hcl") && !TerraformRoots().isManifest("a.tfvars"))
    }
}
