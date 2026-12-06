import java.util.Properties
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    // AGP 9 compiles Kotlin itself; applying org.jetbrains.kotlin.android too is an error.
    id("com.android.application")
}

// The app's name and permanent id live in release-kit.properties (pattern from
// android-release-kit), so renaming the app is one line, not a hunt through Gradle.
val kit = Properties().apply { rootProject.file("release-kit.properties").reader().use { load(it) } }
fun kit(key: String): String = kit.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
    ?: error("release-kit.properties: $key is missing")

val appId = kit("applicationId")
require(Regex("""^[a-z][a-z0-9_]*([.][a-z][a-z0-9_]*)+$""").matches(appId)) {
    "release-kit.properties: applicationId '$appId' must look like io.github.yourname.myapp"
}
val versionPrefix = kit("versionPrefix")
val versionCodeOffset = kit("versionCodeOffset").toInt()

// GitHub Actions sets this. Every CI build gets a higher versionCode than the last, so each
// one installs as an update. A local build is versionCode 1 and never outranks a release.
val runNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()

// Where the in-app update check looks: this repository's releases, as GitHub Actions names
// it ("owner/name"). Empty on a PC build, which then says there is nowhere to check.
val repository = System.getenv("GITHUB_REPOSITORY").orEmpty()

android {
    // The Kotlin package. What the phone sees is applicationId, which can differ.
    namespace = "jetsim.app"
    // Android 17 (API 37). Compiling against it only makes its APIs available;
    // targetSdk below is what opts the app into its runtime behaviour.
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = appId
        // Android 8.0. OpenGL ES 3.0 and the gravity sensor are both older than this.
        minSdk = 26
        targetSdk = 37
        versionCode = (runNumber ?: 1) + versionCodeOffset
        versionName = if (runNumber != null) "$versionPrefix.$runNumber" else "$versionPrefix-dev"
        resValue("string", "app_name", kit("appName"))
        buildConfigField(
            "String", "RELEASES_API",
            if (repository.isEmpty()) "\"\"" else "\"https://api.github.com/repos/$repository/releases?per_page=30\"",
        )
        // CI names the APK after the repository (build.yml: dist/<name>.apk).
        buildConfigField("String", "APK_NAME", "\"${repository.substringAfter('/')}.apk\"")
    }

    signingConfigs {
        // The release key is never in the repository. CI decodes it from the repository's
        // secrets into a temporary file and passes its location and passwords here. There is
        // deliberately no debug-key fallback: a debug key differs on every machine and every
        // CI run, and Android refuses an update signed with a different key ("App not installed").
        val keystore = System.getenv("SIGNING_KEYSTORE_PATH")
        if (keystore != null) {
            create("release") {
                storeFile = file(keystore)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Left unsigned without the signing variables; CI then refuses to publish it.
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        resValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// The flight-model tests print what they measured (speeds, Mach, altitudes), so a CI log
// shows how the aircraft actually flew, not only pass or fail.
tasks.withType<Test>().configureEach {
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
        exceptionFormat = TestExceptionFormat.FULL
    }
}

dependencies {
    // None at runtime on purpose: the app is plain Android + OpenGL ES, so there is no
    // library version to fall out of step with compileSdk.
    testImplementation("junit:junit:4.13.2")
}
