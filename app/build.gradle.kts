import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Репозиторій з релізами для автооновлення (owner/name). Передається з release.ps1: -PupdateRepo=...
val updateRepo = (findProperty("updateRepo") as String?) ?: ""

android {
    namespace = "ua.svitlo.widget"
    compileSdk = 35

    defaultConfig {
        applicationId = "ua.svitlo.widget"
        minSdk = 26
        targetSdk = 35
        versionCode = 18
        versionName = "8.9"
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
        buildConfigField("boolean", "PLAY", "false")
    }

    buildFeatures {
        buildConfig = true
    }

    // Власний ключ релізу (з версії 8.0; раніше був стандартний debug-ключ, на який сварився Play Захист).
    // Лежить поза проєктом, у C:\Android\keys — не губи й не публікуй його: без нього оновлення не встановляться.
    // У форку свій шлях можна задати змінною SVITLO_SIGNING=шлях\до\файлу.properties
    // (storeFile, storePassword, keyAlias, keyPassword). Немає файлу — збирається зі стандартним debug-ключем.
    val signingProps = file(System.getenv("SVITLO_SIGNING") ?: "C:/Android/keys/svitlo-release.properties")
    val hasKey = signingProps.exists()
    signingConfigs {
        create("svitlo") {
            if (hasKey) {
                val props = Properties()
                signingProps.inputStream().use { props.load(it) }
                storeFile = file(props.getProperty("storeFile", "C:/Android/keys/svitlo-release.jks"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias", "svitlo")
                keyPassword = props.getProperty("keyPassword")
            } else {
                initWith(getByName("debug"))
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("svitlo")
        }
        debug {
            signingConfig = signingConfigs.getByName("svitlo")
        }
        // Збірка для Google Play (bundlePlay → .aab): без самооновлення з GitHub і без дозволу
        // REQUEST_INSTALL_PACKAGES — Play забороняє застосункам ставити собі оновлення в обхід Play.
        create("play") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("svitlo")
            buildConfigField("boolean", "PLAY", "true")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation("androidx.work:work-runtime:2.9.1")
    implementation("androidx.core:core:1.13.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
}
