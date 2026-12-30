import groovy.json.JsonSlurper
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.isFile) keystorePropsFile.inputStream().use { load(it) }
}
fun signingValue(propKey: String, envKey: String): String? =
    keystoreProps.getProperty(propKey)?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv(envKey)?.trim()?.takeIf { it.isNotEmpty() }

val releaseStoreFilePath = signingValue("storeFile", "DESKET_KEYSTORE_PATH")
val releaseStorePassword = signingValue("storePassword", "DESKET_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingValue("keyAlias", "DESKET_KEY_ALIAS")
val releaseKeyPassword = signingValue("keyPassword", "DESKET_KEY_PASSWORD")
val requireReleaseSigning = (findProperty("requireReleaseSigning") as String?)?.toBoolean() ?: false
val anySigningInput = listOf(releaseStoreFilePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword).any { it != null }
val hasCompleteReleaseSigning = if (anySigningInput || requireReleaseSigning) {
    val missing = buildList {
        if (releaseStoreFilePath == null) add("storeFile / DESKET_KEYSTORE_PATH")
        if (releaseStorePassword == null) add("storePassword / DESKET_KEYSTORE_PASSWORD")
        if (releaseKeyAlias == null) add("keyAlias / DESKET_KEY_ALIAS")
        if (releaseKeyPassword == null) add("keyPassword / DESKET_KEY_PASSWORD")
    }
    if (missing.isNotEmpty()) {
        throw GradleException("Release signing is incomplete. Missing: ${missing.joinToString(", ")}")
    }
    val resolvedStore = rootProject.file(releaseStoreFilePath!!)
    if (!resolvedStore.isFile) {
        throw GradleException("Release keystore file not found: ${resolvedStore.absolutePath}")
    }
    true
} else {
    false
}

android {
    namespace = "app.desket.pocket"
    compileSdk = 36

    lint {
        lintConfig = file("lint.xml")
    }

    defaultConfig {
        applicationId = namespace
        minSdk = 28
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 7
        versionName = "0.2.0-beta"
        val vendor = JsonSlurper().parseText(file("src/main/assets/vendor.json").readText(Charsets.UTF_8)) as Map<*, *>
        val coreVersion = vendor["coreVersion"] as String
        val coreCommit = vendor["coreCommit"] as String
        require(coreVersion.matches(Regex("[0-9A-Za-z.+-]+")) && coreCommit.matches(Regex("[a-f0-9]{40}")))
        val revision = if (vendor.containsKey("worktreeSnapshot")) "dev-${(vendor["coreSha256"] as String).take(7)}" else coreCommit.take(7)
        buildConfigField("String", "DESKET_CORE", "\"$coreVersion · $revision\"")
    }

    signingConfigs {
        if (hasCompleteReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFilePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasCompleteReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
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
    implementation("org.bouncycastle:bcprov-jdk18on:1.87")
    implementation("com.google.code.gson:gson:2.15.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.foundation:foundation:1.8.3")
    implementation("androidx.compose.material:material-icons-core:1.6.2")
    implementation("androidx.compose.material3:material3:1.3.2")
    implementation("com.airbnb.android:lottie-compose:6.7.1")
    implementation("androidx.javascriptengine:javascriptengine:1.0.0")
    implementation("io.github.dokar3:quickjs-kt:1.0.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.1")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("androidx.work:work-runtime:2.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("org.json:json:20250517")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
