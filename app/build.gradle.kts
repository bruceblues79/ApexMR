plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "com.apexmr.centripetal"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.apexmr.centripetal"
        minSdk = 35
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters.add("arm64-v8a") }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        compose = true
    }
    androidResources { noCompress += "glb" }
}

abstract class BakeRideTrack @Inject constructor(private val executor: ExecOperations) : DefaultTask() {
    @get:InputFile abstract val config: RegularFileProperty
    @get:InputFile abstract val generator: RegularFileProperty
    @get:OutputDirectory abstract val assets: DirectoryProperty

    @TaskAction fun bake() {
        executor.exec {
            commandLine("python3", generator.get().asFile, config.get().asFile, assets.dir("ride").get().asFile)
        }
    }
}
val bakeRideTrack by tasks.registering(BakeRideTrack::class) {
    config.set(rootProject.layout.projectDirectory.file("documents/concept/tracks/rejoin-loop/config.json"))
    generator.set(rootProject.layout.projectDirectory.file("tools/build_ride_track.py"))
    assets.set(layout.buildDirectory.dir("generated/rideTrack"))
}
androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(bakeRideTrack, BakeRideTrack::assets)
}
tasks.withType<Test>().configureEach {
    dependsOn(bakeRideTrack)
    systemProperty("ride.track", layout.buildDirectory.file("generated/rideTrack/ride/rejoin-p2c.tsv").get().asFile.absolutePath)
    systemProperty("ride.fullTrack", layout.buildDirectory.file("generated/rideTrack/ride/rejoin-loop.tsv").get().asFile.absolutePath)
    systemProperty("ride.evidence", layout.buildDirectory.dir("reports/ride-evidence").get().asFile.absolutePath)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.spatial.bom))
    implementation(libs.spatial.core)
    implementation(libs.spatial.ui.platform)
    implementation(libs.spatial.ui.foundation)
    implementation(libs.spatial.ui.design)
    implementation(libs.spatial.ui.sense)
    implementation(libs.spatial.ui.tracking)
    implementation(libs.androidx.ui.tooling)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.appcompat)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    debugImplementation(libs.androidx.ui.tooling.preview)
}

configurations.all {
    resolutionStrategy {
        exclude("androidx.compose.ui", "ui")
        exclude("androidx.compose.ui", "ui-graphics")
        exclude("androidx.compose.ui", "ui-text")
        exclude("androidx.compose.foundation", "foundation")
    }
}
