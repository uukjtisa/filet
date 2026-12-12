plugins {
    alias(libs.plugins.android.library)
}

/**
 * The adb client Elevated access uses to pair with the phone's own Wireless debugging and start
 * Filet's service. Mostly vendored source, kept as it came with its own licence files:
 * libadb-android (GPL-3.0-or-later OR Apache-2.0) under io/github/muntashirakon/adb and the pure
 * Java SPAKE2 of spake2-java (LGPL-3.0) under io/github/muntashirakon/crypto. Vendored rather
 * than taken from JitPack so the build is reproducible and F-Droid can build it from source;
 * BouncyCastle and Conscrypt are swapped for the platform's own APIs, which every phone with
 * Wireless debugging (Android 11+) has. Filet's own code is under dev/niccc2007/filet/adb.
 */
android {
    namespace = "dev.niccc2007.filet.adb"
    compileSdk {
        version = release(37)
    }
    defaultConfig {
        minSdk = 26
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.annotation)
    testImplementation(libs.junit)
}
