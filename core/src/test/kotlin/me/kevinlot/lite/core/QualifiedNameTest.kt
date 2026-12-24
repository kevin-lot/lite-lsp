package me.kevinlot.lite.core

import org.junit.Assert.assertEquals
import org.junit.Test

class QualifiedNameTest {
    @Test
    fun `a name in a package has the package as its owner`() {
        val user = PackageName("com.acme").child("User")
        assertEquals(QualifiedName("com.acme.User"), user)
        assertEquals("User", user.name)
        assertEquals(PackageName("com.acme"), user.owner)
    }

    @Test
    fun `a name in the root package has no dot`() {
        val user = PackageName.ROOT.child("User")
        assertEquals(QualifiedName("User"), user)
        assertEquals("User", user.name)
        assertEquals(PackageName.ROOT, user.owner)
    }
}
