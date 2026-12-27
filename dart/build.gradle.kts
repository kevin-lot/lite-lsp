plugins { id("lite.module") }

dependencies {
    implementation(project(":core"))
    // tests only: `.arb` files are read by the formats module, found by file type at run time
    testRuntimeOnly(project(":formats"))
}
