plugins { alias(libs.plugins.kotlin.jvm) }
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":core:contracts"))
    implementation(project(":core:document"))
    testImplementation(libs.junit)
}
