import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    applyDefaultHierarchyTemplate()

    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    iosX64()
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(project(":kweave-core"))
            implementation(project(":kweave-kuikly-core"))
            implementation(project(":kweave-components"))
            implementation(project(":kweave-dsl-builder"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

tasks.register<JavaExec>("runSample") {
    group = "kweave"
    description = "Runs the end-to-end Kweave feed & fallback sample on JVM"
    dependsOn("jvmJar")
    mainClass.set("io.kweave.sample.KweaveFeedSampleMain")
    val jvmCompilation = kotlin.jvm().compilations["main"]
    classpath = files(jvmCompilation.output.allOutputs, jvmCompilation.runtimeDependencyFiles)
}
