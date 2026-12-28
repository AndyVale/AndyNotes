plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.andyvale.notetaking.engine.ink"
    compileSdk = 37
    // Compile the same fixture against release Ink code when collecting performance evidence.
    testBuildType = providers.gradleProperty("inkTestBuildType").getOrElse("debug")

    defaultConfig {
        minSdk = 33
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":engine:image"))
    api(project(":core:document"))
    implementation(project(":engine:text"))
    implementation(project(":engine:pdf"))
    implementation(project(":core:contracts"))
    implementation(libs.androidx.core.ktx)
    api(libs.androidx.ink.authoring)
    implementation(libs.androidx.ink.brush)
    implementation(libs.androidx.ink.geometry)
    implementation(libs.androidx.ink.nativeloader)
    implementation(libs.androidx.ink.rendering)
    implementation(libs.androidx.ink.strokes)
    implementation(libs.androidx.input.motionprediction)

    testImplementation(libs.androidx.test.core)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)

    androidTestImplementation(libs.androidx.activity)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
