plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The release workflow tags v<year>.<week>.<build of the week>. A build from any other commit gets the last tag plus the
// commit, such as 2026.52.3-2-g404dad9-dirty, or only the commit if there is no tag.
val appVersion = providers.exec {
    commandLine("git", "describe", "--tags", "--always", "--dirty", "--match", "v[0-9]*")
    isIgnoreExitValue = true
}.standardOutput.asText.get().trim().removePrefix("v").ifEmpty { "dev" }

android {
    namespace = "tomasweiss.ohnisko"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "tomasweiss.ohnisko"
        minSdk = 31
        targetSdk = 37
        // 2026.52.3 becomes 202652003. Android only installs updates whose code is not lower.
        versionCode = Regex("""^(\d{4})\.(\d{1,2})\.(\d{1,3})(-|$)""").find(appVersion)?.destructured
            ?.let { (year, week, build) -> year.toInt() * 100_000 + week.toInt() * 1000 + build.toInt() } ?: 1
        versionName = appVersion
        // ./gradlew installDebug -PidSuffix=.test installs a second copy with its own data.
        (findProperty("idSuffix") as String?)?.let { applicationIdSuffix = it }
    }

    buildTypes.getByName("release") {
        isMinifyEnabled = true
        isShrinkResources = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        // Installs over a debug build and keeps its data. Debug builds are many times slower, because Android compiles nothing in them ahead.
        signingConfig = signingConfigs.getByName("debug")
    }

    // Set by the release workflow.
    System.getenv("KEYSTORE_FILE")?.let { keystore ->
        val password = System.getenv("KEYSTORE_PASSWORD")
        signingConfigs.create("release") {
            storeFile = file(keystore)
            storePassword = password
            keyAlias = "release"
            keyPassword = password
        }
        buildTypes.getByName("release") { signingConfig = signingConfigs.getByName("release") }
    }

    androidResources {
        // Without this, Android would take the libraries' languages for the app's own, and not try the user's next one.
        localeFilters += listOf("en", "cs", "sk")
        // Offers them in Android's settings.
        generateLocaleConfig = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("stability.conf"))
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.webkit:webkit:1.18.0")

    testImplementation("junit:junit:4.13.2")
    // Android's own org.json is only a stub in unit tests.
    testImplementation("org.json:json:20240303")
}
