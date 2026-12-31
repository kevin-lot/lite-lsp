package me.kevinlot.lite.python

import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The encoding that a file declares in its first two lines (PEP 263). */
class PyFileTypeTest {
    @Test
    fun `the declared encoding`() {
        assertEquals(
            Charsets.ISO_8859_1,
            declared("# -*- coding: latin-1 -*-\n"),
        )
        assertEquals(
            Charset.forName("cp1252"),
            declared("#!/usr/bin/python\r\n# vim: set fileencoding=cp1252 :\r\n"),
        )
        assertNull(declared(
            "import a\n\n# coding: latin-1\n",
        ))
        assertNull(declared("x = 1  # no encoding\n"))
        assertNull(declared("# coding: nope\n"))
    }

    /** A `String` would call an old overload of the platform, which knows nothing about Python. */
    private fun declared(text: CharSequence): Charset? {
        return PySourceFileType.extractCharsetFromFileContent(null, null, text)
    }
}
