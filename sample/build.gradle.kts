plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}
kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11 } }
java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}
dependencies { implementation(project(":action-recognition")) }
application { mainClass.set("com.wpsky.action.sample.MainKt") }
tasks.named<JavaExec>("run") { workingDir(rootProject.projectDir) }
