import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application") version "8.9.2"
    id("org.jetbrains.kotlin.android") version "2.2.21"
}

// The key that signs the published APK stays outside of Git. See docs/publicar.md.
val releaseKey = rootProject.file("keystore.properties").takeIf { it.isFile }?.let { file ->
    Properties().apply { file.reader().use(::load) }
}

val pairingTest = providers.gradleProperty("isolatedPairingTest").orNull == "true"

android {
    namespace = "br.com.cineos.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.menzoliver.cineos"
        minSdk = 28
        targetSdk = 35
        // Goes up by one in every published APK. Android refuses an update whose number is lower.
        versionCode = 24
        versionName = "1.3.0-beta.4"
        testInstrumentationRunner = "br.com.cineos.launcher.personal.MarathonCheck"
    }

    signingConfigs {
        if (releaseKey != null) create("published") {
            storeFile = rootProject.file(releaseKey.getProperty("storeFile"))
            storePassword = releaseKey.getProperty("storePassword")
            keyAlias = releaseKey.getProperty("keyAlias")
            keyPassword = releaseKey.getProperty("keyPassword")
        }
    }

    buildTypes {
        // A developer can install the QR test alongside both personal and public CineOS.
        if (pairingTest) configureEach {
            applicationIdSuffix = ".pairingtest"
            versionNameSuffix = "-qr-test"
            resValue("string", "app_name", "CineOS QR Test")
        }
        release {
            // Without the published key, the APK gets the debug key of this computer and does not update a published one.
            signingConfig = signingConfigs.findByName("published")?.takeUnless { pairingTest } ?: signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
}
