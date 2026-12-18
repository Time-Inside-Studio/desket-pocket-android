import groovy.json.JsonSlurper

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.time_inside.desket_pocket"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.time_inside.desket_pocket"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-dev"
        val vendor = JsonSlurper().parseText(file("src/main/assets/vendor.json").readText(Charsets.UTF_8)) as Map<*, *>
        val coreVersion = vendor["coreVersion"] as String
        val coreCommit = vendor["coreCommit"] as String
        require(coreVersion.matches(Regex("[0-9A-Za-z.+-]+")) && coreCommit.matches(Regex("[a-f0-9]{40}")))
        val revision = if (vendor.containsKey("worktreeSnapshot")) "dev-${(vendor["coreSha256"] as String).take(7)}" else coreCommit.take(7)
        buildConfigField("String", "DESKET_CORE", "\"$coreVersion · $revision\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.foundation:foundation:1.8.3")
    implementation("androidx.compose.material:material-icons-core:1.6.0")
    implementation("androidx.compose.material3:material3:1.3.2")
    implementation("androidx.javascriptengine:javascriptengine:1.0.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.1")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("androidx.work:work-runtime:2.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
