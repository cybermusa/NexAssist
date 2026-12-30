import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The signing key lives outside the repository. Losing it means no more in-app updates.
val signing = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.nexassist.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nexassist.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 12
        versionName = "1.3.1"
        buildConfigField("String", "REPO", "\"cybermusa/NexAssist\"")
        buildConfigField("String", "SERVER_OVERRIDE", "\"${findProperty("serverOverride") ?: ""}\"")
    }
    // One code base, two apps: "client" is for the person who needs help, "admin" is for the helper.
    flavorDimensions += "role"
    productFlavors {
        create("client") {
            dimension = "role"
            buildConfigField("String", "UPDATE_FILE", "\"update.json\"")
        }
        create("admin") {
            dimension = "role"
            applicationId = "com.nexassist.admin"
            buildConfigField("String", "UPDATE_FILE", "\"update-admin.json\"")
        }
    }
    // The video engine is most of the download, so 64-bit phones get a file with only their version of it.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
        }
    }
    signingConfigs {
        if (signing.isNotEmpty()) create("release") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    packaging { jniLibs.useLegacyPackaging = true } // smaller download for clients
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    lint { disable += "OldTargetApi" }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { it.packaging.jniLibs.excludes.addAll("lib/x86/**", "lib/x86_64/**") }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.01.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.github.webrtc-sdk:android:144.7559.15")

    testImplementation(platform("androidx.compose:compose-bom:2025.01.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
