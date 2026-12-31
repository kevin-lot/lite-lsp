package me.kevinlot.lite.python

import com.intellij.lang.DependentLanguage
import com.intellij.lang.Language
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.CharsetToolkit
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.FileViewProvider
import java.nio.charset.Charset
import me.kevinlot.lite.core.LiteFile
import me.kevinlot.lite.core.LiteFileType

/** [language]: a stub has its own language, but the parser and the PSI of Python. */
open class PyFileType(
    language: Language,
    extension: String,
    name: String,
    description: String,
    displayName: String? = null,
) : LiteFileType(
    language,
    description = description,
    displayName = displayName,
    extension = extension,
    icon = "/icons/python.svg",
    name = name,
) {
    private companion object {
        const val HEADER_LENGTH = 256

        /** PEP 263: `# -*- coding: latin-1 -*-` in one of the first two lines. */
        val ENCODING = Regex("""\A(?:[ \t\f]*(?:#.*)?\R)?[ \t\f]*#.*?coding[:=][ \t]*([-\w.]+)""")

        fun declared(content: CharSequence): Charset? {
            val name = ENCODING
                .find(content.take(HEADER_LENGTH))
                ?.groupValues
                ?.get(1)
                ?: return null
            // the usual name in Python, which Java does not know
            if (name.equals("latin-1", ignoreCase = true)) return Charsets.ISO_8859_1
            return CharsetToolkit.forName(name)
        }
    }

    override fun extractCharsetFromFileContent(
        project: Project?,
        file: VirtualFile?,
        content: CharSequence,
    ): Charset? {
        return declared(content)
    }

    override fun getCharset(
        file: VirtualFile,
        content: ByteArray,
    ): String? {
        if (CharsetToolkit.hasUTF8Bom(content)) return CharsetToolkit.UTF8
        val header = String(
            content,
            0,
            minOf(content.size, HEADER_LENGTH),
            Charsets.ISO_8859_1,
        )
        return declared(header)?.name()
    }
}

/** A `.py` file, or a `.pyi` stub: the view provider requires the language of the stub for it. */
class PyFile(
    viewProvider: FileViewProvider,
) : LiteFile(
    viewProvider,
    viewProvider.baseLanguage.takeIf { it.isKindOf(PyLanguage) } ?: PyLanguage,
    viewProvider.fileType,
    "Python file",
)

object PyLanguage : Language(
    "LitePython",
) {
    override fun getDisplayName(): String {
        return "Python"
    }

    override fun isCaseSensitive(): Boolean {
        return true
    }
}

object PySourceFileType : PyFileType(
    PyLanguage,
    description = "Python",
    displayName = "Python (Lite)",
    extension = "py",
    name = "Python (Lite)",
)

object PyStubFileType : PyFileType(
    PyStubLanguage,
    description = "Python stub",
    extension = "pyi",
    name = "LitePythonStub",
)

object PyStubLanguage : Language(
    PyLanguage,
    "LitePythonStub",
), DependentLanguage
