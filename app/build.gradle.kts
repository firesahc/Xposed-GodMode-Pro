import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
}

fun git(vararg arguments: String, optional: Boolean = false): String? {
    val output = providers.exec {
        workingDir = rootDir
        commandLine("git", *arguments)
        isIgnoreExitValue = optional
    }
    return if (output.result.get().exitValue == 0) output.standardOutput.asText.get().trim() else null
}

check(git("rev-parse", "--is-shallow-repository") == "false") { "Use a full checkout with tags" }
val commitCount = checkNotNull(git("rev-list", "--count", "HEAD")?.toIntOrNull())
val versionBaseline = "6.13.1"
val tag = git("describe", "--exact-match", "--tags", "--match", "v*", "HEAD", optional = true)
val buildVersion = if (tag != null && git("status", "--porcelain") == "") {
    check(tag == "v$versionBaseline") { "Tag $tag does not match v$versionBaseline" }
    versionBaseline
} else {
    versionBaseline + "-dev-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd.HHmm"))
}

android {
    namespace = "com.firesahc.xposed.godmodepro"
    compileSdk = 36
    defaultConfig {
        applicationId = namespace
        minSdk = 30
        targetSdk = 36
        testInstrumentationRunner = "com.firesahc.xposed.godmodepro.diagnostics.store.DiagnosticSmoke"
        versionCode = commitCount
        versionName = buildVersion
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        buildConfig = true
        compose = true
        aidl = true
        viewBinding = true
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}
base { archivesName.set("GodMode-Pro-v$buildVersion") }
dependencies {
    implementation(libs.activity.compose)
    implementation(libs.compose.material)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.compose.icons)
    compileOnly(files(rootProject.file("libs/xposed-api-89.jar")))
    testImplementation(libs.junit)
    testImplementation(libs.json)
}
