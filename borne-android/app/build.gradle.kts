import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// La clé de signature reste hors du dépôt : signing.properties est ignoré par git.
val signing = Properties().apply {
    val file = rootProject.file("signing.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "fr.borne.launcher"
    compileSdk = 36

    defaultConfig {
        applicationId = "fr.borne.launcher"
        minSdk = 21
        targetSdk = 34
        versionCode = 3
        versionName = "1.1.1"
    }

    signingConfigs {
        if (signing.isNotEmpty()) {
            create("release") {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
                // Les tablettes sous Android 5 et 6 ne lisent que la signature v1.
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            vcsInfo.include = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }

    androidResources {
        localeFilters += "fr"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Captures d'écran à toutes les tailles : ./gradlew testDebugUnitTest --tests '*Screens*' -Pscreens=/dossier
        unitTests.all { test ->
            test.systemProperty("borne.screens", providers.gradleProperty("screens").getOrElse(""))
            test.systemProperty("borne.poke", providers.gradleProperty("poke").getOrElse(""))
            test.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
            test.maxHeapSize = "2g"
            test.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16.1")
}
