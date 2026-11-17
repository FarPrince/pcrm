plugins {
    id("com.android.application") version "9.5.1" apply false
    // Also raises the Kotlin Gradle plugin that AGP's built-in Kotlin uses (AGP 9.5.1 ships 2.2.10).
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
    id("com.google.devtools.ksp") version "2.3.14" apply false
}
