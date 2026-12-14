import java.io.File

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.fyre.showcase"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
    api(project(":fyre-bridge"))
    api(project(":fyre-jetpack"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    api(libs.androidx.lifecycle.viewmodel.savedstate)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
