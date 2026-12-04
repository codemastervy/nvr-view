import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Signing: CI passes env vars; locally, local.properties has nvrview.signing=/path/to/signing.properties
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.reader()?.use { load(it) }
}
val signingProps = Properties().apply {
    val path = System.getenv("NVRVIEW_SIGNING") ?: localProps.getProperty("nvrview.signing")
    if (path != null && file(path).exists()) file(path).reader().use { load(it) }
}
fun signingValue(env: String, key: String): String? = System.getenv(env) ?: signingProps.getProperty(key)

// Optional dev stream for the first on-TV test (never committed; see README).
val devStream = Properties().apply {
    rootProject.file("dev-stream.properties").takeIf { it.exists() }?.reader()?.use { load(it) }
}

android {
    namespace = "io.github.codemastervy.nvrview"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "io.github.codemastervy.nvrview"
        minSdk = 26
        targetSdk = 37
        versionCode = 2
        versionName = "0.2.0"
        buildConfigField("String", "DEFAULT_UPDATE_OWNER", "\"codemastervy\"")
        buildConfigField("String", "DEFAULT_UPDATE_REPO", "\"nvr-view\"")
        buildConfigField("String", "DEV_STREAM_URL", "\"${devStream.getProperty("url", "")}\"")
    }

    signingConfigs {
        create("release") {
            val store = signingValue("NVRVIEW_STORE_FILE", "storeFile")
            if (store != null) {
                storeFile = file(store)
                storePassword = signingValue("NVRVIEW_STORE_PASSWORD", "storePassword")
                keyAlias = signingValue("NVRVIEW_KEY_ALIAS", "keyAlias")
                keyPassword = signingValue("NVRVIEW_KEY_PASSWORD", "keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val cfg = signingConfigs.getByName("release")
            if (cfg.storeFile != null) signingConfig = cfg
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += setOf("META-INF/*.kotlin_module", "META-INF/versions/**")
    }

    testOptions.unitTests.isReturnDefaultValues = true
}

kotlin {
    jvmToolchain(21)
}

// Release APK gets the fixed name the in-app updater looks for.
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.outputs.forEach { output ->
            (output as? com.android.build.api.variant.impl.VariantOutputImpl)?.outputFileName?.set("nvrview-release.apk")
        }
    }
}

dependencies {
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.tv.material)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.rtsp)
    implementation(libs.coil.compose)
    implementation(libs.datastore)
    implementation(libs.work.runtime)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.zxing)
    implementation(libs.nanohttpd)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
