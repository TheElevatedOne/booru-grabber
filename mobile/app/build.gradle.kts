import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val sdk = (findProperty("compileSdk") as String?)?.toInt() ?: 37

// One version for the Android app and the desktop program: the VERSION file at the top of the repository
val appVersion = rootProject.file("../VERSION").readText().trim()
val versionParts = appVersion.split(".").map { it.toInt() }
require(versionParts.size == 3) { "../VERSION must hold the version (x.y.z), found \"$appVersion\"" }

android {
    namespace = "io.github.theelevatedone.boorugrabber"
    compileSdk = sdk
    ndkVersion = "28.2.13676358"

    defaultConfig {
        // Not the code's package (namespace above): the id Android and app stores know the app by
        applicationId = "red.elevated.grabber"
        minSdk = 29 // Android 10
        targetSdk = sdk
        versionCode = versionParts[0] * 10000 + versionParts[1] * 100 + versionParts[2]
        versionName = appVersion
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=none")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    // The release key: BOORU_KEYSTORE and its passwords (the GitHub build), else the file
    // ~/.android/booru-grabber/release.properties (storeFile, storePassword, keyAlias, keyPassword) on a developer's
    // machine. Without either the APK is signed with the debug key.
    val keyFile = File(System.getProperty("user.home"), ".android/booru-grabber/release.properties")
    val keyProps = Properties().apply { if (keyFile.isFile) keyFile.inputStream().use { load(it) } }
    fun key(env: String, prop: String): String? =
        System.getenv(env)?.takeIf { it.isNotBlank() } ?: keyProps.getProperty(prop)?.takeIf { it.isNotBlank() }
    val keystore = key("BOORU_KEYSTORE", "storeFile")?.let { file(it) }
    if (keystore != null && keystore.exists()) {
        signingConfigs.create("release") {
            storeFile = keystore
            storePassword = key("BOORU_KEYSTORE_PASSWORD", "storePassword")
            keyAlias = key("BOORU_KEY_ALIAS", "keyAlias")
            keyPassword = key("BOORU_KEY_PASSWORD", "keyPassword") ?: key("BOORU_KEYSTORE_PASSWORD", "storePassword")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sideload-only: signed with the debug key unless a release key is configured (see above)
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }

    androidResources {
        // Site folders contain spaces and parentheses; keep every asset
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:!CVS:!thumbs.db:!picasa.ini:!*~"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.work)
    implementation(libs.androidx.documentfile)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.jsoup)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui.compose)
    implementation(libs.media3.ui)
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    implementation(libs.exifinterface)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.gif)

    testImplementation(libs.junit)
}
