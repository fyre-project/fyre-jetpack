import java.io.File

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.fyre.starter"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "dev.fyre.starter"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                val osName = System.getProperty("os.name").lowercase()
                val osArch = System.getProperty("os.arch").lowercase()
                val platform = when {
                    osName.contains("mac") || osName.contains("darwin") ->
                        if (osArch.contains("aarch64") || osArch.contains("arm64")) "macos-arm64" else "macos-x86_64"
                    osArch.contains("aarch64") || osArch.contains("arm64") -> "linux-aarch64"
                    else -> "linux-x86_64"
                }
                val nativeDir = rootProject.file("fyre-bridge/src/main/resources/native/$platform")
                if (nativeDir.isDirectory) {
                    val existing = System.getProperty("java.library.path").orEmpty()
                    val combined = if (existing.isNotEmpty()) {
                        "${nativeDir.absolutePath}${File.pathSeparator}$existing"
                    } else {
                        nativeDir.absolutePath
                    }
                    test.systemProperty("java.library.path", combined)
                }
            }
        }
    }
}

kotlin {
    compilerOptions {
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    implementation(project(":fyre-bridge"))
    implementation(project(":fyre-jetpack"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
