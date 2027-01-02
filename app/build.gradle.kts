import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.argos.spike"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "io.github.joaodiasleite.argos"
        minSdk = 29
        // The newest level on purpose: the spikes ask whether exec through
        // proot still works under the strictest rules the phone applies.
        targetSdk = 37
        versionCode = 1400
        versionName = "0.14.0"
        ndk {
            abiFilters += "arm64-v8a"
            // The emulator of the screens workflow. There is no proot for it, so nothing can run there.
            if (providers.gradleProperty("argos.emulator").isPresent) abiFilters += "x86_64"
        }
    }

    signingConfigs {
        // A fixed debug key, committed on purpose: with a key per CI run every new
        // build had to be installed over an uninstall, which wipes the rootfs and
        // the CLI's login. This key signs test builds only and protects nothing.
        getByName("debug") {
            storeFile = rootProject.file("spike-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // The release key never enters the repository: the release workflow
        // hands it over through these variables, from the repository's secrets.
        create("release") {
            System.getenv("ARGOS_KEYSTORE")?.let { path ->
                storeFile = file(path)
                storePassword = System.getenv("ARGOS_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ARGOS_KEY_ALIAS")
                keyPassword = System.getenv("ARGOS_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // Lives next to the released app, with its own data.
            applicationIdSuffix = ".dev"
        }
        release {
            isMinifyEnabled = false
            signingConfig = if (System.getenv("ARGOS_KEYSTORE") != null) signingConfigs.getByName("release") else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }

    packaging {
        jniLibs {
            // proot and its loader are executables named lib*.so. They must be
            // extracted to nativeLibraryDir (legacy packaging) to be exec'd, and
            // must not be stripped again by the build.
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation("org.apache.commons:commons-compress:1.27.1")

    // Terminal emulator (Apache-2.0). The Compose versions are the ones this
    // release of the library was built against.
    implementation("org.connectbot:termlib:0.4.0")
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")

    testImplementation("junit:junit:4.13.2")
    // Android's own is an empty shell outside of a phone.
    testImplementation("org.json:json:20250517")
}
