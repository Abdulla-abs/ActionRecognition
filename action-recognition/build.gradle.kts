import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework
import java.util.Base64

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.library)
    `maven-publish`
}

val generateTestActions by tasks.registering {
    val example = rootProject.layout.projectDirectory.file("examples/raise-right-hand.json")
    val classicExample = rootProject.layout.projectDirectory.file("examples/classic-fitness.json")
    val generated = layout.buildDirectory.dir("generated/testActions")
    inputs.file(example)
    inputs.file(classicExample)
    outputs.dir(generated)
    doLast {
        val encoded = Base64.getEncoder().encodeToString(example.asFile.readBytes())
        val classicEncoded = Base64.getEncoder().encodeToString(classicExample.asFile.readBytes())
        val target = generated.get().file("com/wpsky/action/TestActions.kt").asFile
        target.parentFile.mkdirs()
        target.writeText("""
            package com.wpsky.action

            import kotlin.io.encoding.Base64

            internal val raiseRightHandJson: ByteArray
                get() = Base64.decode("$encoded")
            internal val classicFitnessJson: ByteArray
                get() = Base64.decode("$classicEncoded")
        """.trimIndent() + "\n", Charsets.UTF_8)
    }
}

kotlin {
    jvm { compilerOptions { jvmTarget = JvmTarget.JVM_11 } }
    js { nodejs() }
    val appleFramework = XCFramework("ActionRecognition")
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "ActionRecognition"
            isStatic = true
            appleFramework.add(this)
        }
    }
    android {
        namespace = "com.wpsky.action"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()
        compilerOptions { jvmTarget = JvmTarget.JVM_11 }
    }
    sourceSets {
        commonMain.dependencies {
            api(libs.serialization.core)
            implementation(libs.serialization.json)
        }
        commonTest {
            kotlin.srcDir(generateTestActions)
            dependencies { implementation(libs.kotlin.test) }
        }
    }
}
publishing {
    repositories {
        maven {
            name = "LocalDistribution"
            url = rootProject.layout.buildDirectory.dir("maven").get().asFile.toURI()
        }
    }
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set("WPSky Action Recognition SDK")
            description.set("Model-independent skeleton action recognition")
            licenses {
                license {
                    name.set("Apache License, Version 2.0")
                    url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    distribution.set("repo")
                }
            }
        }
    }
}
