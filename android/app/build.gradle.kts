plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The key and its passwords live in the publisher's own Gradle settings, outside the repo.
val signing = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
    .associateWith { providers.gradleProperty("stem.signing.$it").orNull }

android {
    namespace = "sk.awantech.stem"
    // Compose 1.13 needs the 37.1 minor release of the API 37 platform.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = providers.gradleProperty("stem.applicationId").get()
        minSdk = 33
        targetSdk = 37
        versionCode = 1
        versionName = "0.8.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val releaseSigning = if (signing.values.all { it != null }) {
        signingConfigs.create("release") {
            storeFile = file(signing.getValue("storeFile")!!)
            storePassword = signing.getValue("storePassword")
            keyAlias = signing.getValue("keyAlias")
            keyPassword = signing.getValue("keyPassword")
        }
    } else {
        null
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            signingConfig = releaseSigning
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // For BuildConfig.DEBUG, which decides whether plain HTTP to this phone is allowed.
        buildConfig = true
    }
}

dependencies {
    implementation(project(":core"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.lifecycle.process)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.navigation3.runtime)
    implementation(libs.navigation3.ui)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    implementation(libs.code.scanner)
    implementation(libs.vico.compose.m3)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}

tasks.withType<Test>().configureEach {
    // The desktop palette is the source of truth for the app's colours, so it is read in place.
    val stylesCss = rootDir.resolve("../src/renderer/styles.css").canonicalFile
    val resDir = file("src/main/res").canonicalFile
    val srcDir = file("src/main/kotlin").canonicalFile
    inputs.file(stylesCss)
    inputs.dir(resDir)
    inputs.dir(srcDir)
    systemProperty("stem.stylesCss", stylesCss.path)
    systemProperty("stem.resDir", resDir.path)
    systemProperty("stem.srcDir", srcDir.path)
}
