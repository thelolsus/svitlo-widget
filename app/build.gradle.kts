import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Репозиторій з релізами для автооновлення (owner/name). Передається з release.ps1: -PupdateRepo=...
val updateRepo = (findProperty("updateRepo") as String?) ?: ""

// Ім'я пакета для Google Play. ua.svitlo.widget там уже має чужий застосунок («Світло | Графіки відключень»),
// тому версія для Play — окремий застосунок зі своїм ім'ям. Після першого завантаження в Console змінити його не можна.
// Версія з GitHub лишається ua.svitlo.widget: з іншим ім'ям оновлення не встали б поверх уже встановленої.
val playId = "com.srx8.svitlo"

android {
    namespace = "ua.svitlo.widget"
    compileSdk = 36

    defaultConfig {
        applicationId = "ua.svitlo.widget"
        // 21 = Android 5.0. java.time на 5–7 дає desugaring (див. compileOptions)
        minSdk = 21
        // Google Play з 31.08.2026 приймає нові застосунки лише під Android 16
        targetSdk = 36
        versionCode = 31
        versionName = "10.1"
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
        buildConfigField("boolean", "PLAY", "false")
        buildConfigField("String", "PLAY_ID", "\"$playId\"")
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
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
}

androidComponents {
    // Автоматичний захист Google Play приймає лише збірки від Android 7 (24). GitHub-версія далі ставиться від Android 5.
    beforeVariants(selector().withBuildType("play")) { it.minSdk = 24 }
    onVariants(selector().withBuildType("play")) { it.applicationId.set(playId) }
}

// Версія для Play на Android 5–6 не ставиться, тож там її й не перевіряємо (OldAndroidTest). У GitHub-версії перевіряються всі.
tasks.withType<Test>().matching { it.name == "testPlayUnitTest" }.configureEach {
    systemProperty("robolectric.enabledSdks", "24,34")
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.3")
    implementation("androidx.work:work-runtime:2.9.1")
    implementation("androidx.core:core:1.13.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
}
