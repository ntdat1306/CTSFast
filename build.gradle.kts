plugins {
    alias(libs.plugins.android.application) apply false
    // Not applied anywhere: only pins the Kotlin version used by AGP 9's built-in Kotlin support.
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
