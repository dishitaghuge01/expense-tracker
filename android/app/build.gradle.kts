import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
// Which family server this build talks to. Without the file, family sharing is left out.
val family = Properties().apply {
    providers.fileContents(rootProject.layout.projectDirectory.file("family.properties")).asText.orNull?.let { load(it.reader()) }
}
fun familySetting(name: String, shape: String): String {
    val value = family.getProperty(name, "")
    require(value.isEmpty() || Regex(shape).matches(value)) { "family.properties: $name does not look right" }
    return "\"$value\""
}
android {
    namespace = "dev.expensetracker.prototype"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "dev.expensetracker.prototype"
        minSdk = 29
        targetSdk = 36
        versionCode = 15
        versionName = "0.11.0-prototype"
        buildConfigField("String", "FAMILY_URL", familySetting("url", "https://[a-z0-9.-]+"))
        buildConfigField("String", "FAMILY_PUBLIC_KEY", familySetting("publicKey", "sb_publishable_[A-Za-z0-9_-]+"))
        buildConfigField("String", "GOOGLE_WEB_CLIENT", familySetting("googleWebClient", "[a-z0-9-]+\\.apps\\.googleusercontent\\.com"))
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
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
    lint {
        warningsAsErrors = true
        // PRD/build plan explicitly require API 36; do not silently raise the baseline.
        disable += "OldTargetApi"
        // Pin the compatible stable toolchain; review upgrades deliberately, not on each CI run.
        // These are update suggestions, not correctness or security checks.
        disable += setOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
    }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":core-model"))
    implementation(project(":core-data"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play)
    implementation(libs.googleid)
    testImplementation(libs.junit)
}
