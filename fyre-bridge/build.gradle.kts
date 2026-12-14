import java.io.File
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.withType<Test>().configureEach {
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
        systemProperty("java.library.path", combined)
    }
}
