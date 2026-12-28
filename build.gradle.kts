plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "2.0.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.20" apply false
    id("com.google.devtools.ksp") version "2.0.20-1.0.25" apply false
}

// Flavor split makes :app:testDebugUnitTest ambiguous; keep a single entry point for both variants.
tasks.register("testDebugUnitTest") {
    group = "verification"
    description = "Runs unit tests for both sideloadOnly and play debug variants."
    dependsOn(":app:testSideloadOnlyDebugUnitTest", ":app:testPlayDebugUnitTest")
}
