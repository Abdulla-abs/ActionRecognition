"""Create disposable Maven consumers under build/, without source-project dependencies."""
from pathlib import Path
import shutil
import tomllib
import base64

ROOT = Path(__file__).resolve().parents[1]
target = ROOT / "build/consumer-check"
catalog = tomllib.loads((ROOT / "gradle/libs.versions.toml").read_text(encoding="utf-8"))["versions"]

def write(path, text):
    destination = target / path
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_text(text, encoding="utf-8")

repository = (ROOT / "build/maven").as_uri()
write("settings.gradle.kts", f'''
pluginManagement {{ repositories {{ google(); mavenCentral(); gradlePluginPortal() }} }}
dependencyResolutionManagement {{ repositories {{ maven {{ url = uri("{repository}") }}; google(); mavenCentral() }} }}
rootProject.name = "published-sdk-consumers"
include(":jvm-consumer", ":android-consumer", ":kmp-consumer")
''')
write("gradle.properties", "org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8\nandroid.useAndroidX=true\nkotlin.js.yarn=false\n")
write("build.gradle.kts", f'''
import org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsPlugin
import org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsEnvSpec
plugins {{
    kotlin("jvm") version "{catalog['kotlin']}" apply false
    kotlin("multiplatform") version "{catalog['kotlin']}" apply false
    id("com.android.kotlin.multiplatform.library") version "{catalog['agp']}" apply false
}}
allprojects {{
    plugins.withType<NodeJsPlugin> {{ the<NodeJsEnvSpec>().download = false }}
}}
''')
write("jvm-consumer/build.gradle.kts", '''
plugins { kotlin("jvm"); application }
kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11 } }
java { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
dependencies { implementation("com.wpsky:action-recognition:0.2.1") }
application { mainClass.set("com.wpsky.action.sample.MainKt") }
tasks.named<JavaExec>("run") { workingDir(rootProject.projectDir.resolve("../..")) }
''')
write("android-consumer/build.gradle.kts", f'''
plugins {{ kotlin("multiplatform"); id("com.android.kotlin.multiplatform.library") }}
kotlin {{
    android {{ namespace = "sdk.check.consumer"; compileSdk = {catalog['compileSdk']}; minSdk = {catalog['minSdk']}
        compilerOptions {{ jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11 }}
    }}
    sourceSets.commonMain.dependencies {{ implementation("com.wpsky:action-recognition-android:0.2.1") }}
}}
''')
write("android-consumer/src/commonMain/kotlin/SdkConsumer.kt", '''
import com.wpsky.action.*
fun recognize(bytes: ByteArray, frame: SkeletonFrame): ActionResult {
    val loaded = ActionFileLoader.load(bytes) as ActionFileResult.Loaded
    return loaded.actions.createRecognizer(frame.subjectId, loaded.actions.sceneIds.first()).recognize(frame)
}
''')
write("kmp-consumer/build.gradle.kts", f'''
plugins {{ kotlin("multiplatform"); id("com.android.kotlin.multiplatform.library") }}
kotlin {{
    jvm {{ compilerOptions {{ jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11 }} }}
    js {{ nodejs() }}
    iosArm64()
    iosSimulatorArm64()
    android {{ namespace = "sdk.check.kmp"; compileSdk = {catalog['compileSdk']}; minSdk = {catalog['minSdk']}
        compilerOptions {{ jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11 }}
    }}
    sourceSets {{
        commonMain.dependencies {{ implementation("com.wpsky:action-recognition:0.2.1") }}
        commonTest.dependencies {{ implementation(kotlin("test")) }}
    }}
}}
''')
write("kmp-consumer/src/commonMain/kotlin/SharedRecognition.kt", '''
import com.wpsky.action.*
fun recognizeShared(bytes: ByteArray, frame: SkeletonFrame): ActionResult {
    val loaded = ActionFileLoader.load(bytes) as ActionFileResult.Loaded
    return loaded.actions.createRecognizer(frame.subjectId, loaded.actions.sceneIds.first()).recognize(frame)
}
''')
for test_name in ("ActionSdkTest.kt", "IntegrationContractTest.kt", "PresetValidationTest.kt"):
    public_test = ROOT / "action-recognition/src/commonTest/kotlin/com/wpsky/action" / test_name
    write(f"kmp-consumer/src/commonTest/kotlin/com/wpsky/action/{test_name}", public_test.read_text(encoding="utf-8"))
fixture = base64.b64encode((ROOT / "examples/raise-right-hand.json").read_bytes()).decode("ascii")
classic_fixture = base64.b64encode((ROOT / "examples/classic-fitness.json").read_bytes()).decode("ascii")
write("kmp-consumer/src/commonTest/kotlin/com/wpsky/action/TestActions.kt", f'''
package com.wpsky.action
import kotlin.io.encoding.Base64
internal val raiseRightHandJson: ByteArray get() = Base64.decode("{fixture}")
internal val classicFitnessJson: ByteArray get() = Base64.decode("{classic_fixture}")
''')
destination = target / "jvm-consumer/src/main/kotlin/Main.kt"
destination.parent.mkdir(parents=True, exist_ok=True)
shutil.copy2(ROOT / "sample/src/main/kotlin/com/wpsky/action/sample/Main.kt", destination)
print(target)
