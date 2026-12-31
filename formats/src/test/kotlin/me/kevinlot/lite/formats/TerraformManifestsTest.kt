package me.kevinlot.lite.formats

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.rootsBelow
import me.kevinlot.lite.formats.infra.TerraformManifests
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class TerraformManifestsTest : BasePlatformTestCase() {
    @Test
    fun `the providers terraform downloads are out`() {
        val manifest = myFixture
            .addFileToProject("infra/main.tf", "terraform {}\n")
            .virtualFile
        myFixture.addFileToProject("infra/.terraform/providers/x", "")
        assertEquals(
            listOf("EXCLUDED .terraform"),
            TerraformManifests().rootsBelow(manifest),
        )
        assertTrue(
            TerraformManifests().isManifest("variables.tf")
            && TerraformManifests().isManifest("terragrunt.hcl")
            && !TerraformManifests().isManifest("a.tfvars"),
        )
    }
}
