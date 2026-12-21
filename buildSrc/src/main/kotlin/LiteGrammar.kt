import javax.inject.Inject
import org.gradle.api.Project
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.kotlin.dsl.getByName
import org.gradle.kotlin.dsl.named
import org.jetbrains.intellij.platform.gradle.tasks.GenerateLexerTask
import org.jetbrains.intellij.platform.gradle.tasks.GenerateParserTask

/**
 * The `liteGrammar { … }` block of a module whose lexer (a JFlex `.flex`) or parser (a Grammar-Kit `.bnf`) is generated: it configures
 * Grammar-Kit's `generateLexer` / `generateParser` and compiles their output with the module.
 */
abstract class LiteGrammar @Inject constructor(
    private val project: Project,
) {
    /** The lexer generated from `src/main/grammars/<flex>`, in package [packageName]. */
    fun lexer(
        flex: String,
        packageName: String,
    ) {
        val dir = project
            .layout
            .buildDirectory
            .dir("generated/lexer")
        val task = project
            .tasks
            .named<GenerateLexerTask>(
                "generateLexer",
            ) {
                sourceFile.set(project.file("src/main/grammars/$flex"))
                targetRootOutputDir.set(dir)
                this
                    .packageName
                    .set(packageName)
                purgeOldFiles.set(true)
            }
        compile(dir, task.name)
    }

    /** The parser generated from `src/main/grammars/<bnf>`: the class [parserClass], its element types in [psiPackage]. */
    fun parser(
        bnf: String,
        parserClass: String,
        psiPackage: String,
    ) {
        val dir = project
            .layout
            .buildDirectory
            .dir("generated/parser")
        val task = project
            .tasks
            .named<GenerateParserTask>(
                "generateParser",
            ) {
                sourceFile.set(project.file("src/main/grammars/$bnf"))
                targetRootOutputDir.set(dir)
                pathToParser.set(parserClass.replace('.', '/') + ".java")
                pathToPsiRoot.set(psiPackage.replace('.', '/'))
                purgeOldFiles.set(true)
                // the element types land beside the parser, outside the declared outputs: a cached run would restore the parser alone
                outputs.cacheIf { false }
            }
        compile(dir, task.name)
    }

    private fun compile(
        dir: Any,
        task: String,
    ) {
        project
            .extensions
            .getByName<SourceSetContainer>("sourceSets")
            .getByName("main")
            .java
            .srcDir(dir)
        project
            .tasks
            .named("compileKotlin") { dependsOn(task) }
        project
            .tasks
            .named("compileJava") { dependsOn(task) }
    }
}
