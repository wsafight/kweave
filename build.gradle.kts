import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.tasks.testing.Test

plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

allprojects {
    group = "io.github.kweave"
    version = "0.1.0-SNAPSHOT"
}

subprojects {
    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
    }

    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            publications.withType<MavenPublication>().configureEach {
                pom {
                    name.set("Kweave (${project.name})")
                    description.set("Pure-Kotlin Multiplatform Server-Driven UI (SDUI) layout DSL engine for Kuikly.")
                    url.set("https://github.com/kweave/kweave")
                    licenses {
                        license {
                            name.set("The Apache License, Version 2.0")
                            url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        }
                    }
                    developers {
                        developer {
                            id.set("kweave")
                            name.set("Kweave Authors")
                        }
                    }
                    scm {
                        connection.set("scm:git:git://github.com/kweave/kweave.git")
                        developerConnection.set("scm:git:ssh://github.com/kweave/kweave.git")
                        url.set("https://github.com/kweave/kweave")
                    }
                }
            }
        }
    }
}
