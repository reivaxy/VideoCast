plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "fr.reivaxy.cast"
    compileSdk = 36

    defaultConfig {
        applicationId = "fr.reivaxy.cast"
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        buildConfig = true
    }

    flavorDimensions += "feature"
    productFlavors {
        create("full") {
            dimension = "feature"
            buildConfigField("boolean", "RECORDING_ENABLED", "true")
        }
        create("noRecording") {
            dimension = "feature"
            applicationIdSuffix = ".norec"
            buildConfigField("boolean", "RECORDING_ENABLED", "false")
        }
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

    applicationVariants.all {
        val flavorName = productFlavors[0].name
        outputs.all {
            val apkName = if (flavorName == "full") "castR.apk" else "cast.apk"
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName = apkName
        }
    }
}

dependencies {
    implementation(libs.appcompat)
    implementation(libs.material)
    implementation(libs.activity)
    implementation(libs.constraintlayout)

    // CameraX
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.camera.video)
    implementation(libs.guava)

    // Google Cast
    implementation(libs.play.services.cast.framework)

    // Media3 ExoPlayer
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)

    // NanoHTTPD
    implementation(libs.nanohttpd)

    testImplementation(libs.junit)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
}
