plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    jacoco
}

android {
    namespace = "com.andyvale.notetaking"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.andyvale.notetaking"
        manifestPlaceholders["applicationLabel"]="@string/app_name"
        minSdk = 33
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "com.andyvale.notetaking.HiltTestRunner"
    }

    buildTypes {
        debug {
            // Isolate synthetic UI tests from the user's library and settings.
            if (providers.gradleProperty("isolatedUiTest").orNull == "true") {
                applicationIdSuffix = ".uitest"
                manifestPlaceholders["applicationLabel"] = "NoteTaking UI test"
            } else if (providers.gradleProperty("xoppExportProof").orNull == "true") {
                applicationIdSuffix = ".xoppexportproof"
                manifestPlaceholders["applicationLabel"]="NoteTaking XOPP export proof"
            } else if (providers.gradleProperty("xoppImportProof").orNull == "true") {
                applicationIdSuffix = ".xoppimportproof"
                manifestPlaceholders["applicationLabel"]="NoteTaking XOPP import proof"
            } else if (providers.gradleProperty("xoppProof").orNull == "true") {
                applicationIdSuffix = ".xoppproof"
                manifestPlaceholders["applicationLabel"]="NoteTaking XOPP proof"
            }
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        aidl = false
        buildConfig = false
        shaders = false
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    jvmToolchain(17)
}

jacoco {
    toolVersion = libs.versions.jacoco.get()
}

tasks.register<JacocoReport>("jacocoDebugTestReport") {
    group = "verification"
    description = "Generates coverage for debug JVM tests."
    dependsOn("testDebugUnitTest")

    reports {
        html.required.set(true)
        xml.required.set(true)
    }

    classDirectories.setFrom(
        fileTree(
            layout.buildDirectory.dir(
                "intermediates/classes/debug/transformDebugClassesWithAsm/dirs",
            ),
        ) {
            exclude(
                "**/BuildConfig.*",
                "**/R.class",
                "**/R$*.class",
                "**/*_Factory.*",
                "**/*_HiltModules*.*",
                "**/*_ComponentTreeDeps.*",
                "**/*_HiltComponents*.*",
                "**/Dagger*.*",
                "**/Hilt_*.*",
                "**/dagger/hilt/**",
                "**/hilt_aggregated_deps/**",
            )
        },
    )
    sourceDirectories.setFrom(files("src/main/kotlin", "src/main/java"))
    executionData.setFrom(
        layout.buildDirectory.file("jacoco/testDebugUnitTest.exec"),
    )
}

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)

    implementation(composeBom)
    implementation(project(":data:library"))
    implementation(project(":data:transfer"))
    implementation(project(":engine:pdf"))
    implementation(project(":feature:editor"))
    implementation(project(":feature:library"))
    implementation(project(":feature:settings"))
    implementation(project(":engine:ink"))
    implementation(project(":engine:recognition"))
    implementation(project(":engine:text"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.hilt.android)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    ksp(libs.hilt.compiler)

    testImplementation(composeBom)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.hilt.testing)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    kspTest(libs.hilt.compiler)

    androidTestImplementation(project(":core:contracts"))
    androidTestImplementation(composeBom)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.hilt.testing)
    kspAndroidTest(libs.hilt.compiler)

    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

androidComponents.onVariants { variant ->
    variant.androidTest?.sources?.assets?.addStaticSourceDirectory(rootProject.file("testing/pdf/fixtures").absolutePath)
    variant.androidTest?.sources?.assets?.addStaticSourceDirectory(rootProject.file("testing/xopp/fixtures").absolutePath)
    variant.androidTest?.sources?.assets?.addStaticSourceDirectory(rootProject.file("testing/xopp/export-fixtures").absolutePath)
}
