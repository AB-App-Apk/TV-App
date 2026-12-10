plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val buildNo = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "com.example.tvdash"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.tvdash"
        minSdk = 26
        targetSdk = 34
        versionCode = buildNo
        versionName = "build $buildNo"
    }
    sourceSets.getByName("main").java.srcDir("../shared")
    val ks = rootProject.file("release.keystore")
    if (ks.exists()) {
        val storePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull
            ?: throw GradleException("ANDROID_KEYSTORE_PASSWORD must be set when release.keystore is present")
        val keyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").orNull
            ?: throw GradleException("ANDROID_KEY_ALIAS must be set when release.keystore is present")
        val keyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").orNull
            ?: throw GradleException("ANDROID_KEY_PASSWORD must be set when release.keystore is present")
        signingConfigs {
            create("shared") {
                storeFile = ks
                this.storePassword = storePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
            }
        }
        buildTypes {
            getByName("debug") { signingConfig = signingConfigs.getByName("shared") }
            getByName("release") {
                signingConfig = signingConfigs.getByName("shared")
                isDebuggable = false
                isMinifyEnabled = false
            }
        }
    }
    buildFeatures { compose = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Conscrypt's JVM test server may inspect InetAddress.holder() during TLS accept/handshake.
            // Open only this JDK package in the forked unit-test JVM; Android production processes are unaffected.
            it.jvmArgs("--add-opens=java.base/java.net=ALL-UNNAMED")
            it.testLogging {
                events("failed", "passed", "standardOut", "standardError")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    implementation(platform("androidx.compose:compose-bom:2024.09.02"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
}
