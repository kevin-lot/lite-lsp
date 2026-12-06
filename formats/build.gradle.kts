plugins { id("lite.module") }

dependencies {
    implementation(project(":core"))
    // tests only: the `run:` scripts of YAML are read by the Shell module, found by language id at run time
    testRuntimeOnly(project(":shell"))
    // XML PSI for HTML `<script>`/`<style>` and plugin descriptors, JSON PSI for `$ref` in JSON files.
    // Both are optional at run time: see lite-html.xml, lite-json.xml and lite-xml.xml.
    intellijPlatform {
        bundledPlugin("com.intellij.xml")
        bundledPlugin("com.intellij.modules.json")
    }
    // tests only: the classes a descriptor names are Java classes there, the Kotlin module being out of these tests
    intellijPlatform { testBundledPlugin("com.intellij.java") }
}
