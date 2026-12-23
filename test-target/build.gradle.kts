plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.firesahc.xposed.godmodepro.testtarget"
    compileSdk = 36
    useLibrary("android.test.base", false)
    useLibrary("android.test.runner", false)
    defaultConfig {
        applicationId = namespace
        testInstrumentationRunner = "android.test.InstrumentationTestRunner"
        minSdk = 30
        targetSdk = 36
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.recyclerview)
}
