plugins { id("lite.module") }

dependencies {
    implementation(project(":core"))
    // tests only: the `run:` scripts of YAML are read by the Shell module, found by language id at run time
    testRuntimeOnly(project(":shell"))
    // HTML `<script>`/`<style>`: XML PSI (optional at run time, see lite-html.xml)
    // `$ref` in JSON files (OpenAPI, JSON Schema): JSON PSI (optional at run time, see lite-json.xml)
    // links of IntelliJ plugin descriptors: XML PSI (optional at run time, see lite-xml.xml)
    intellijPlatform {
        bundledPlugin("com.intellij.xml")
        bundledPlugin("com.intellij.modules.json")
    }
    // tests only: the classes a descriptor names are Java classes there, the Kotlin module being out of these tests
    intellijPlatform { testBundledPlugin("com.intellij.java") }
}
