plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.argos.spike"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.argos.spike"
        minSdk = 29
        // The newest level on purpose: the spike asks whether exec through
        // proot still works under the strictest rules the phone applies. The
        // test phone runs API 37, one above what this build compiles against.
        targetSdk = 37
        versionCode = 4
        versionName = "spike-2"
        ndk { abiFilters += "arm64-v8a" }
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
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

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

dependencies {
    implementation("org.apache.commons:commons-compress:1.27.1")
}
