plugins {
    // Same versions NearestPlane builds green with (checked 2026-12-05).
    id("com.android.application") version "9.5.3" apply false
    // Not applied: AGP 9 compiles Kotlin itself, and applying
    // org.jetbrains.kotlin.android as well is an error there. Declared so the
    // Kotlin it compiles with is this version, not whatever AGP bundles.
    id("org.jetbrains.kotlin.android") version "2.4.20" apply false
}
