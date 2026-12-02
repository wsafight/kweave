import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    `maven-publish`
}

kotlin {
    explicitApi()
    applyDefaultHierarchyTemplate()

    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    iosX64()
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":kweave-core"))
            api(project(":kweave-kuikly-core"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

val exportKweaveSchema by tasks.registering(JavaExec::class) {
    group = "kweave"
    description = "Exports the Single-Source-of-Truth Kweave JSON Schema (Draft 2020-12) to build/kweave/kweave.schema.json"
    dependsOn("jvmJar")
    mainClass.set("io.kweave.components.KweaveSchemaCli")
    val jvmCompilation = kotlin.jvm().compilations["main"]
    classpath = files(jvmCompilation.output.allOutputs, jvmCompilation.runtimeDependencyFiles)
    val outputFile = layout.buildDirectory.file("kweave/kweave.schema.json")
    outputs.file(outputFile)
    args(outputFile.get().asFile.absolutePath)
}

val checkKweaveSchemaCompatibility by tasks.registering(JavaExec::class) {
    group = "kweave"
    description = "Checks freshly exported Kweave JSON Schema for breaking changes against site/public/schema/v1/kweave.schema.json"
    dependsOn("jvmJar")
    mainClass.set("io.kweave.components.KweaveSchemaDiffCli")
    val jvmCompilation = kotlin.jvm().compilations["main"]
    classpath = files(jvmCompilation.output.allOutputs, jvmCompilation.runtimeDependencyFiles)
    val baseline = rootProject.file("site/public/schema/v1/kweave.schema.json")
    inputs.file(baseline)
    args(baseline.absolutePath)
}

val validateKweaveTemplate by tasks.registering(JavaExec::class) {
    group = "kweave"
    description = "Dry-run validates a Kweave template JSON (-Ptemplate=<path> [-Pdata=<path>] [-Puser=<path>])"
    dependsOn("jvmJar")
    mainClass.set("io.kweave.components.KweaveValidateCli")
    val jvmCompilation = kotlin.jvm().compilations["main"]
    classpath = files(jvmCompilation.output.allOutputs, jvmCompilation.runtimeDependencyFiles)
    doFirst {
        val cliArgs = mutableListOf<String>()
        (project.findProperty("template") as? String)?.let { cliArgs += listOf("--template", it) }
        (project.findProperty("data") as? String)?.let { cliArgs += listOf("--data", it) }
        (project.findProperty("user") as? String)?.let { cliArgs += listOf("--user", it) }
        args = cliArgs
    }
}
