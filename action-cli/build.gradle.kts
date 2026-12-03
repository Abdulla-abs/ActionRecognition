plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}
kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11 } }
java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}
dependencies {
    implementation(project(":action-recognition"))
    implementation(libs.serialization.json)
    testImplementation(libs.kotlin.test)
}
application {
    mainClass.set("com.wpsky.action.cli.MainKt")
    applicationName = "wpsky-actions"
}
tasks.test { workingDir(rootProject.projectDir) }
tasks.register<Jar>("standaloneJar") {
    archiveFileName.set("wpsky-actions.jar")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest { attributes["Main-Class"] = application.mainClass.get() }
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({ configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) } })
    exclude("META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA")
}
