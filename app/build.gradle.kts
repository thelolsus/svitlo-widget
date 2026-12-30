import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Репозиторій з релізами для автооновлення (owner/name). Передається з release.ps1: -PupdateRepo=...
val updateRepo = (findProperty("updateRepo") as String?) ?: ""

// Ім'я пакета — одне для GitHub і Google Play (з 10.4), змінити його в Play Console вже не можна.
// До 10.3 версія з GitHub звалася ua.svitlo.widget; у Play це ім'я має чужий застосунок («Світло | Графіки відключень»).
val playId = "com.srx8.svitlo"
val oldId = "ua.svitlo.widget"

android {
    namespace = "ua.svitlo.widget"
    compileSdk = 36

    defaultConfig {
        applicationId = playId
        // 21 = Android 5.0. java.time на 5–7 дає desugaring (див. compileOptions)
        minSdk = 21
        // Google Play з 31.08.2026 приймає нові застосунки лише під Android 16
        targetSdk = 36
        versionCode = 35
        versionName = "10.5"
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
        buildConfigField("boolean", "PLAY", "false")
        buildConfigField("boolean", "BRIDGE", "false")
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
        // Остання версія під старим ім'ям (SvitloWidget.apk у релізах): переводить людей на новий застосунок, див. Move.kt.
        create("bridge") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("svitlo")
            buildConfigField("boolean", "BRIDGE", "true")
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
    onVariants(selector().withBuildType("bridge")) { it.applicationId.set(oldId) }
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
