import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// An optional history file (personal data) is copied into the build's generated assets at build
// time and never checked into the app sources. Point to it with `seed.file=…` in local.properties.
abstract class CopySeedTask : DefaultTask() {
    @get:InputFiles abstract val source: ConfigurableFileCollection
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val out = outputDir.get().asFile.resolve("seed")
        out.deleteRecursively(); out.mkdirs()
        source.files.firstOrNull { it.exists() }?.copyTo(out.resolve("history.json"), overwrite = true)
    }
}
// -Ppublic builds the app as anyone would from this repo: no bundled history and no built-in
// Supabase project (sync stays off until a project is entered in Settings).
val publicBuild = project.hasProperty("public")
val copySeed = tasks.register<CopySeedTask>("copySeed") {
    // -PnoSeed builds a clean app, as a fresh install from this repo would be.
    val seed = localProps.getProperty("seed.file")
    if (seed != null && !project.hasProperty("noSeed") && !publicBuild) source.from(rootProject.file(seed))
}

android {
    namespace = "com.monelog.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.monelog.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = "0.4.0"
        val sbUrl = if (publicBuild) "" else localProps.getProperty("supabase.url", "")
        val sbKey = if (publicBuild) "" else localProps.getProperty("supabase.key", "")
        buildConfigField("String", "SUPABASE_URL", "\"$sbUrl\"")
        buildConfigField("String", "SUPABASE_KEY", "\"$sbKey\"")
    }

    // Release signing comes from local.properties (release.storeFile, release.storePassword,
    // release.keyAlias, release.keyPassword); without them the release build is unsigned.
    val releaseStore = localProps.getProperty("release.storeFile")
    signingConfigs {
        if (releaseStore != null) create("release") {
            storeFile = rootProject.file(releaseStore)
            storePassword = localProps.getProperty("release.storePassword")
            keyAlias = localProps.getProperty("release.keyAlias")
            keyPassword = localProps.getProperty("release.keyPassword")
        }
    }

    // The map library is native code: only for phones, and compressed, as it would otherwise double the
    // size of the app. Debug builds also run on Intel emulators.
    packaging.jniLibs.useLegacyPackaging = true
    buildTypes {
        debug { ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") } }
        release {
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
            optimization { enable = false }
            if (releaseStore != null) signingConfig = signingConfigs.getByName("release")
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
    testOptions.unitTests.isIncludeAndroidResources = true
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copySeed, CopySeedTask::outputDir)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.work.runtime.ktx)
    implementation(libs.okhttp)
    implementation(libs.maplibre)
    implementation(libs.kotlinx.serialization.json)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.work.testing)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
