plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.compose)
    `maven-publish`
}

kotlin {
    explicitApi()
    applyDefaultHierarchyTemplate()

    // com.tencent.kuikly-open:compose publishes Apple / Android / HarmonyOS targets (no JVM target)
    iosX64()
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":kweave-core"))
            api(libs.kuikly.compose)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
