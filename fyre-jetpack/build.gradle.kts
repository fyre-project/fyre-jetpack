import java.io.File
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.fyre.jetpack"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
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
                val tckDirProp = System.getProperty("fyre.tck.dir") ?: System.getenv("FYRE_TCK_DIR")
                if (!tckDirProp.isNullOrBlank()) {
                    test.systemProperty("fyre.tck.dir", tckDirProp)
                }
                test.systemProperty("fyre.repo.root", rootProject.projectDir.absolutePath)
            }
        }
    }
}

dependencies {
    api(project(":fyre-bridge"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.savedstate)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.ui.graphics)
    api(libs.androidx.compose.foundation)
    api(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui.tooling.preview)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        allWarningsAsErrors.set(true)
    }
}
